"""R18 离线故障注入。模拟 JUnit 状态流、安装包和归档，不访问设备。"""
import gzip
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import r18_branches as bench


def stream():
    """改变测试方法顺序，保留每个方法内的宽度和路径顺序。"""
    lines = []
    for index, (method, cases) in enumerate(reversed(bench.METHODS.items()), 1):
        fields = ["INSTRUMENTATION_STATUS: " + field for field in
                  ("class=" + bench.TEST[:-1], "test=" + method, "numtests=3", f"current={index}",
                   "id=AndroidJUnitRunner")]
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 1"])
        for case in cases:
            for width in (2, 4, 8):
                for path in ("JAVA", "RUST_FRAMES"):
                    row = bench.expected(case, width, path)
                    row["ms"] = 1701 if case == "TIMEOUT" else 90
                    lines.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 0"])
    return "\n".join(lines + ["OK (3 tests)", "INSTRUMENTATION_CODE: -1", ""]).encode()


class BranchEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.data = stream()
        self.hashes = {bench.PKG: bench.sha(b"app"), bench.PKG + ".test": bench.sha(b"test")}
        self.device = dict(serial="dae279cb", model="23113RKC6C", system="Android", time="2026-12-20",
                           sha256=self.hashes)
        self.meta = json.dumps(self.device).encode()

    def test_graph_totals_and_fault_isolation(self):
        report = bench.analyze(self.data, self.meta)
        self.assertEqual((3, 36), (report["methods"], report["rows"]))
        self.assertEqual(dict(accepted=154, rejected=14, stopped=84, late=56, rootStopped=6, result=12,
                              errors=3), report["totals"])
        self.assertEqual(dict(accepted=28, rejected=0, stopped=6, late=0, rootStopped=0, result=0, errors=3),
                         report["cases"]["FAILURE"])
        self.assertEqual(22, report["cases"]["EARLY"]["stopped"])
        self.assertEqual(28, report["cases"]["TIMEOUT"]["late"])
        self.assertEqual(6, report["cases"]["STOP_PAUSED"]["rootStopped"])

    def test_invalid_junit_session_and_mixed_output(self):
        data = self.data
        for bad in (b"", data[:-6], data + data, data.replace(b"CODE: 0", b"CODE: -3", 1),
                    data.replace(b"CODE: 2", b"CODE: -2", 1), data.replace(b"current=1", b"current=2", 1),
                    data.replace(b"admissionAndPause", b"unknownMethod"),
                    data.replace(b"BranchScheduleDeviceTest", b"OtherDeviceTest"),
                    data.replace(b"r0={", b'r0={"case":"STOP_PAUSED",', 1),
                    data.replace(b"OK (3 tests)", b"INSTRUMENTATION_RESULT: shortMsg=crash\nOK (3 tests)")):
            with self.assertRaises(ValueError):
                bench.analyze(bad, self.meta)

    def test_truncated_repeated_reordered_and_misplaced_samples(self):
        lines = self.data.splitlines()
        rows = [i for i, line in enumerate(lines) if b"r0=" in line]
        first, second = rows[:2]
        bad_streams = [lines[:first] + lines[first + 2:], lines[:second] + lines[first:]]
        for i, j in ((first, second), (first, rows[-1])):
            changed = lines.copy()
            changed[i], changed[j] = changed[j], changed[i]
            bad_streams.append(changed)
        for bad in bad_streams:
            with self.assertRaises(ValueError):
                bench.analyze(b"\n".join(bad), self.meta)

    def test_status_counters_types_and_wait_deadlines(self):
        for key, value in (("late", 8), ("rootStopped", 0), ("rootSteps", 1), ("result", True),
                           ("registry", False), ("active", 1), ("monitor", -1), ("permits", 1),
                           ("handleDelta", -1), ("errors", 1), ("rejected", 1), ("accepted", 1),
                           ("stopped", 0), ("path", "JAVA_FALLBACK"), ("ms", True)):
            with self.assertRaisesRegex(ValueError, "分支行为|等待时间", msg=key):
                lines = self.data.splitlines()
                index = next(i for i, line in enumerate(lines) if b"r0=" in line)
                prefix, payload = lines[index].split(b"r0=", 1)
                row = json.loads(payload)
                row[key] = value
                lines[index] = prefix + b"r0=" + json.dumps(row).encode()
                bench.analyze(b"\n".join(lines), self.meta)
        for before, after in ((b'"ms": 1701', b'"ms": 1499'), (b'"ms": 90', b'"ms": 79'),
                              (b'"registry": 0, ', b''), (b'"errors": 1', b'"errors": 0')):
            with self.assertRaises(ValueError):
                bench.analyze(self.data.replace(before, after), self.meta)

    def test_device_and_apk_identity(self):
        for override in ({"model": "other"}, {"serial": "emulator-1"}, {"system": ""}, {"sha256": {}},
                         {"sha256": dict.fromkeys(self.hashes, "a" * 64)}):
            with self.assertRaises(ValueError):
                bench.analyze(self.data, json.dumps(self.device | override))
        with TemporaryDirectory() as temp:
            root = Path(temp)
            log = root / "branches.log"
            log.write_bytes(self.data)
            (root / "manifest.json").write_bytes(self.meta)
            (root / "app.apk").write_bytes(b"app")
            for invalid in (None, b"other"):
                if invalid:
                    (root / "test.apk").write_bytes(invalid)
                with self.assertRaisesRegex(ValueError, "摘要"):
                    bench.read(log)
            (root / "test.apk").write_bytes(b"test")
            self.assertEqual(self.hashes, bench.read(log)["device"]["sha256"])

    def test_archive_recheck_binds_log_and_manifest_and_never_overwrites(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            log, record, out = root / "branches.log.gz", root / "manifest.json", root / "report.json"
            log.write_bytes(gzip.compress(self.data))
            record.write_bytes(self.meta)
            report = bench.read(log)
            bench.save(report, out, False)
            bench.save(bench.read(log), out, True)
            with self.assertRaises(FileExistsError):
                bench.save(report, out, False)
            log.write_bytes(gzip.compress(self.data.replace(b'"ms": 90', b'"ms": 91', 1)))
            with self.assertRaisesRegex(ValueError, "证据不符"):
                bench.save(bench.read(log), out, True)
            log.write_bytes(gzip.compress(self.data))
            record.write_bytes(self.meta.replace(self.hashes[bench.PKG].encode(), b"1" * 64))
            with self.assertRaisesRegex(ValueError, "证据不符"):
                bench.save(bench.read(log), out, True)


if __name__ == "__main__":
    unittest.main()
