"""R20 颜色设备记录的离线失败覆盖。不加载图形库，不访问设备。"""
import gzip
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import r20_colors as bench


def stream(blocks):
    # 方法间的顺序由 JUnit 决定，方法内保留测试代码中约定的顺序。
    lines = []
    for i, (name, block) in enumerate(reversed(blocks.items()), 1):
        fields = ["INSTRUMENTATION_STATUS: " + field for field in (
            "class=" + bench.TEST[:-1], f"test={name}", "id=AndroidJUnitRunner", f"current={i}", "numtests=5")]
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 1"])
        for row in block:
            lines.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 0"])
    return "\n".join(lines + ["OK (5 tests)", "INSTRUMENTATION_CODE: -1", ""]).encode()


class ColorReportTest(unittest.TestCase):
    def setUp(self):
        self.raw = stream(bench.expected())
        self.hashes = {bench.PKG: bench.sha(b"app"), bench.PKG + ".test": bench.sha(b"test")}
        self.meta = json.dumps(dict(model="23113RKC6C", serial="dae279cb", system="Android",
                                    time="2026-12-20", sha256=self.hashes)).encode()

    def test_counts_distinguish_cache_missing_and_borrowed(self):
        result = bench.analyze(self.raw, self.meta)
        self.assertEqual((5, 8, 32, 2, 4, 26, 2, 9), tuple(result[k] for k in (
            "methods", "rows", "captures", "cachedReaders", "missing", "ownedReleased", "linkedCases", "mockPresses")))
        self.assertEqual(bench.sha(self.raw), result["logSha256"])

    def test_rejects_failure_truncation_repeat_and_foreign_methods(self):
        data = self.raw
        for bad in (b"", data[:-6], data + data, data.replace(b"CODE: 0", b"CODE: -3", 1),
                    data.replace(b"CODE: 2", b"CODE: -2", 1), data.replace(b"current=1", b"current=2", 1),
                    data.replace(b"ColorFrameDeviceTest", b"OtherDeviceTest"),
                    data.replace(b"pixelAlphaAndBounds", b"unknownMethod"),
                    data.replace(b"r0={", b'r0={"case":"duplicate",', 1),
                    data.replace(b"OK (5 tests)", b"INSTRUMENTATION_RESULT: shortMsg=crash\nOK (5 tests)")):
            with self.assertRaises(ValueError):
                bench.analyze(bad, self.meta)

    def test_no_leak_stale_gesture_or_unreadable_source(self):
        for case, field, value in (("cached", "recycled", False), ("cached", "captures", 1),
                                   ("pixel", "ownedReleased", 7), ("match", "sourceReadable", False),
                                   ("clip", "mockPresses", 9), ("moveOnCapture", "mockPresses", 1),
                                   ("moveAfterPress", "mockPresses", 2), ("match", "linked", 0)):
            tests = bench.expected()
            changed = next(row for block in tests.values() for row in block if row["case"] == case)
            changed[field] = value
            with self.assertRaisesRegex(ValueError, "释放"):
                bench.analyze(stream(tests), self.meta)

    def test_rejects_wrong_order_or_relocated_rows_even_if_totals_match(self):
        tests = bench.expected()
        tests["matchAndRetry"].reverse()
        with self.assertRaises(ValueError):
            bench.analyze(stream(tests), self.meta)
        tests = bench.expected()
        tests["pixelAlphaAndBounds"].append(tests["matchAndRetry"].pop())
        with self.assertRaises(ValueError):
            bench.analyze(stream(tests), self.meta)

    def test_archived_log_and_installed_pair(self):
        with self.assertRaises(ValueError):
            bench.analyze(self.raw, self.meta.replace(b"dae279cb", b"emulator-1"))
        with TemporaryDirectory() as d:
            root = Path(d)
            log, record, out = root / "colors.log.gz", root / "manifest.json", root / "report.json"
            log.write_bytes(gzip.compress(self.raw))
            record.write_bytes(self.meta)
            bench.save(bench.read(log), out, False)
            bench.save(bench.read(log), out, True)
            log.write_bytes(gzip.compress(self.raw + b"\n"))
            with self.assertRaisesRegex(ValueError, "证据不符"):
                bench.save(bench.read(log), out, True)
            (root / "app.apk").write_bytes(b"app")
            with self.assertRaisesRegex(ValueError, "摘要"):
                bench.read(log)
            (root / "test.apk").write_bytes(b"wrong")
            with self.assertRaisesRegex(ValueError, "摘要"):
                bench.read(log)
            (root / "test.apk").write_bytes(b"test")
            self.assertEqual(self.hashes, bench.read(log)["device"]["sha256"])


if __name__ == "__main__":
    unittest.main()
