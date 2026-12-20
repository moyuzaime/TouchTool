"""R18 局部变量与深度的离线核对边界。"""
import gzip
from pathlib import Path
import tempfile
import unittest

if __package__:
    from . import r18_variables as report
    from .test_r17_conditions import instrument
else:
    import r18_variables as report
    from test_r17_conditions import instrument


def local():
    """固定两组路径和两种停止顺序。"""
    values, runs = [], []
    for kind in ("BOOL", "I32", "I64", "F32", "F64", "RANGE", "TEXT"):
        for path, calls in (("JAVA", 0), ("RUST_FRAMES", 9)):
            values.append(dict(kind="localValues", path=path, type=kind, messages=5,
                               events=20, steps=5, jni=calls))
    for stop, outer, inner in ((False, 5, 2), (True, 2, 5)):
        for path, calls in (("JAVA", 0), ("RUST_FRAMES", 14)):
            runs.append(dict(kind="reentrantWrite", path=path, stopOuter=stop,
                             outer=outer, inner=inner, messages=7, jni=calls))
    return {"localTypesAndNotifications": values, "reentrantStop": runs, "mixedConstants": [],
            "fallbackBeforeEffects": []}


def depth():
    """独立记录 65 层的 JUnit 拒绝用例。"""
    return {"rejectBeforeRunning": [], "returnToRoot": [
        dict(kind="frameDepth", depth=d, steps=n, path=p)
        for d, n in ((2, 3), (8, 21), (32, 93), (64, 189)) for p in ("JAVA", "RUST_FRAMES")
    ]}


def encode_depth(data):
    return instrument("FrameDepthDeviceTest", data).replace(b".runtime.engine.", b".runtime.adapter.")


class VariablesTest(unittest.TestCase):
    def test_complete_and_compressed(self):
        a = instrument("LocalVariableDeviceTest", local())
        b = encode_depth(depth())
        summary = report.verify(a, b)
        v, d = summary["local"], summary["depth"]
        self.assertEqual((7, 2, 140, 49, 91), (v["valuePairs"], v["reentrantPairs"], v["valueEvents"],
                                              v["messages"], v["frameJni"]))
        self.assertEqual(306, d["steps"])
        self.assertEqual(["rejectBeforeRunning"], d["junitOnly"])
        with tempfile.TemporaryDirectory() as folder:
            p = Path(folder) / "local.log"
            q = Path(folder) / "depth.log.gz"
            p.write_bytes(a)
            q.write_bytes(gzip.compress(b))
            self.assertEqual(summary, report.verify(str(p), q))
            self.assertEqual(v, report.verify_local(gzip.compress(a)))

    def test_rejects_duplicate_type_and_lost_messages(self):
        for k, value in (("messages", 4), ("path", "JAVA_FALLBACK"), ("steps", 5.0),
                         ("type", "I32"), ("events", 19), ("jni", 10), ("extra", True)):
            data = local()
            data["localTypesAndNotifications"][1][k] = value
            with self.assertRaises(ValueError):
                report.verify_local(instrument("LocalVariableDeviceTest", data))

    def test_rejects_inverted_or_missing_stop(self):
        for k, value in (("stopOuter", 1), ("outer", 5), ("inner", 2), ("messages", 6), ("jni", 15)):
            data = local()
            data["reentrantStop"][-1][k] = value
            with self.assertRaises(ValueError):
                report.verify_local(instrument("LocalVariableDeviceTest", data))

    def test_rejects_depth_count_and_fallback(self):
        for k, value in (("steps", 188), ("depth", 65), ("path", "JAVA_FALLBACK"), ("extra", "1")):
            data = depth()
            data["returnToRoot"][-1][k] = value
            with self.assertRaises(ValueError):
                report.verify_depth(encode_depth(data))

    def test_rejects_wrong_package_or_status_owner(self):
        with self.assertRaises(ValueError):
            report.verify_depth(instrument("FrameDepthDeviceTest", depth()))
        data = depth()
        data["rejectBeforeRunning"].append(data["returnToRoot"].pop())
        with self.assertRaises(ValueError):
            report.verify_depth(encode_depth(data))
        values = local()
        values["mixedConstants"].append(values["reentrantStop"].pop())
        with self.assertRaises(ValueError):
            report.verify_local(instrument("LocalVariableDeviceTest", values))

    def test_rejects_truncated_or_failed_method(self):
        raw = encode_depth(depth())
        for invalid in (raw[:-1], raw + b"\n" + raw, raw.replace(b"CODE: 0", b"CODE: -2", 1)):
            with self.assertRaises(ValueError):
                report.verify_depth(invalid)


if __name__ == "__main__":
    unittest.main()
