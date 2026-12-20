"""离线构造精简 AndroidJUnitRunner 记录，核实方法、短路、停止和计数的拒绝边界。"""
import gzip
import json
from pathlib import Path
import tempfile
import unittest

if __package__:
    from . import r17_conditions as report
else:
    import r17_conditions as report


def instrument(name, methods):
    """只保留用于绑定方法和状态行的字段。"""
    lines = []
    for i, (method, rows) in enumerate(methods.items(), 1):
        labels = [f"INSTRUMENTATION_STATUS: {k}={v}" for k, v in (
            ("class", report.ENGINE + name), ("test", method), ("current", i),
            ("numtests", len(methods)), ("id", "AndroidJUnitRunner"))]
        lines.extend([*labels, "INSTRUMENTATION_STATUS_CODE: 1"])
        for row in rows:
            lines.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
        lines.extend([*labels, "INSTRUMENTATION_STATUS_CODE: 0"])
    lines.extend([f"OK ({len(methods)} tests)", "INSTRUMENTATION_CODE: -1"])
    return "\n".join(lines).encode()


def conditions():
    """参考数据固定为该批次的四个独立方法。"""
    cases = [
        ("rangeEndpoints", "endpoints", 26, 52, 53, 0, 156),
        ("reorderedSideEffects", "reorder", 10, 20, 60, 0, 60),
        ("skippedInvalidInput", "invalid", 6, 9, 6, 3, 30),
        ("nestedBranches", "nested", 3, 163, 870, 0, 175),
    ]
    return {method: [dict(kind="conditions", case=case, seed=17031, pairs=pairs, steps=steps,
                          evaluations=reads, expectedErrors=errors, frameJni=jni)]
            for method, case, pairs, steps, reads, errors, jni in cases}


def writes():
    """停止样本只包含已发生的写入，调试模式不增加求值和 JNI。"""
    samples = []
    for stopped, steps, events, calls in ((False, 4, 21, 8), (True, 2, 11, 5)):
        for debug in (False, True):
            for path, jni in (("JAVA", 0), ("RUST_FRAMES", calls)):
                samples.append(dict(kind="conditionWrites", path=path, debug=debug,
                                    stopped=stopped, steps=steps, events=events, jni=jni))
    return {"rejectedBeforeEffects": [], "comparisonAndGate": [], "writesAndStop": samples}


class ConditionsTest(unittest.TestCase):
    def test_seeded_inputs_and_aggregate(self):
        a = instrument("EngineConditionsDeviceTest", conditions())
        b = instrument("ConditionWriteDeviceTest", writes())
        summary = report.verify(a, b)
        c, w = summary["conditions"], summary["writes"]
        self.assertEqual((45, 244, 989, 3, 421), (c["pairs"], c["steps"], c["evaluations"],
                                                   c["expectedErrors"], c["frameJni"]))
        self.assertEqual([5, 36, 69], [layer["reads"] for layer in c["nested"]])
        self.assertEqual((4, 12, 64, 26), (w["tracePairs"], w["steps"], w["events"], w["frameJni"]))
        with tempfile.TemporaryDirectory() as directory:
            p = Path(directory) / "conditions.log.gz"
            q = Path(directory) / "writes.log"
            p.write_bytes(gzip.compress(a))
            q.write_bytes(b)
            self.assertEqual(summary, report.verify(p, str(q)))
            self.assertEqual(w, report.verify_writes(gzip.compress(b)))

    def test_rejects_wrong_counts_and_numeric_types(self):
        for key, value in (("frameJni", 176), ("evaluations", 869), ("seed", 0), ("steps", 163.0),
                           ("pairs", 4), ("expectedErrors", False), ("unreported", 1)):
            data = conditions()
            data["nestedBranches"][0][key] = value
            with self.assertRaises(ValueError):
                report.verify_conditions(instrument("EngineConditionsDeviceTest", data))

    def test_rejects_swapped_methods_and_undocumented_rows(self):
        data = conditions()
        data["rangeEndpoints"], data["reorderedSideEffects"] = data["reorderedSideEffects"], data["rangeEndpoints"]
        with self.assertRaises(ValueError):
            report.verify_conditions(instrument("EngineConditionsDeviceTest", data))
        batch = writes()
        batch["rejectedBeforeEffects"].append(batch["writesAndStop"].pop())
        with self.assertRaises(ValueError):
            report.verify_writes(instrument("ConditionWriteDeviceTest", batch))

    def test_rejects_wrong_route_debug_state_and_stop(self):
        for key, value in (("path", "JAVA_FALLBACK"), ("events", 21), ("jni", 8),
                           ("debug", 1), ("steps", 4), ("stopped", False)):
            data = writes()
            data["writesAndStop"][-1][key] = value
            with self.assertRaises(ValueError):
                report.verify_writes(instrument("ConditionWriteDeviceTest", data))

    def test_rejects_duplicate_pair_or_order(self):
        for repeat in (False, True):
            data = writes()
            rows = data["writesAndStop"]
            rows[1], rows[3] = (rows[3], rows[3]) if repeat else (rows[3], rows[1])
            with self.assertRaises(ValueError):
                report.verify_writes(instrument("ConditionWriteDeviceTest", data))

    def test_rejects_incomplete_status_and_duplicate_keys(self):
        raw = instrument("EngineConditionsDeviceTest", conditions())
        for bad in (raw + b"\n" + raw, raw[:-5], raw.replace(b"CODE: 0", b"CODE: -2", 1),
                    raw.replace(b'"seed":', b'"seed": 0, "seed":', 1),
                    raw.replace(b"rangeEndpoints", b"renamed")):
            with self.assertRaises(ValueError):
                report.verify_conditions(bad)


if __name__ == "__main__":
    unittest.main()
