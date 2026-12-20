"""R22 日志交付顺序、失败注入、安装清单和窗口可见性离线复核。"""
import gzip
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import detail_soak
import r0
import r22_pressure as bench


def stream(blocks):
    """模拟 instrumentation 真实方法起止与中间状态，允许 JUnit 重排各方法。"""
    lines = []
    for i, (key, rows) in enumerate(reversed(blocks.items()), 1):
        cls, method = key.split("#")
        fields = ["INSTRUMENTATION_STATUS: " + pair for pair in (
            "class=" + cls, "test=" + method, "id=AndroidJUnitRunner", f"current={i}", f"numtests={len(blocks)}")]
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 1"])
        for row in rows:
            lines.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 0"])
    return "\n".join(lines + [f"OK ({len(blocks)} tests)", "INSTRUMENTATION_CODE: -1", ""]).encode()


class PressureTest(unittest.TestCase):
    def setUp(self):
        self.raw = stream(bench.expected())
        self.hashes = {bench.PKG: bench.sha(b"app"), bench.PKG + ".test": bench.sha(b"test")}
        self.install = dict(model="23113RKC6C", serial="dae279cb", system="Android", time="test", sha256=self.hashes)

    def test_regression(self):
        path = r0.ROOT / "docs/reports/performance/R16/detail1/failures.log.gz"
        prior = gzip.decompress(path.read_bytes())
        report = bench.analyze(self.raw, prior)
        self.assertEqual((3, 8, 7), tuple(report[k] for k in ("methods", "rows", "regressionMethods")))
        with self.assertRaises(ValueError):
            bench.analyze(self.raw, prior.replace(b"DetailFailureDeviceTest", b"WrongTest"))

    def test_scalar_cases(self):
        scalar = stream({bench.SCALAR + name: [] for name in bench.SCALAR_CASES})
        report = bench.analyze(self.raw, scalar=scalar)
        self.assertEqual(3, report["scalarMethods"])
        self.assertEqual(bench.sha(scalar), report["scalarSha256"])
        with self.assertRaises(ValueError):
            bench.analyze(self.raw, scalar=scalar.replace(b"originalJsonAndRawOrder", b"other"))

    def test_reject_invalid_counts_and_incomplete_stream(self):
        for field, value in (("events", 3), ("writes", 2), ("pendingBytes", 1), ("pending", 1),
                             ("lost", False), ("errors", 1), ("listenerErrors", 1),
                             ("storageReports", 16), ("openReports", 6)):
            blocks = bench.expected()
            row = next(r for rows in blocks.values() for r in rows if field in r and
                       (type(r[field]) != type(value) or r[field] != value))
            row[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                bench.analyze(stream(blocks))
        for data in (self.raw[:-4], self.raw + self.raw, b"r22-sensitive-value\n" + self.raw,
                     self.raw.replace(b"CODE: 0", b"CODE: -3", 1), self.raw.replace(b"CODE: 2", b"CODE: -2", 1)):
            with self.assertRaises(ValueError):
                bench.analyze(data)

    def test_install_consistency(self):
        with TemporaryDirectory() as tmp:
            folder = Path(tmp)
            log = folder / "pressure.log.gz"
            log.write_bytes(gzip.compress(self.raw))
            (folder / "manifest.json").write_text(json.dumps(self.install), "utf8")
            (folder / "app.apk").write_bytes(b"app")
            (folder / "test.apk").write_bytes(b"test")
            self.assertEqual(bench.sha(self.raw), bench.read(log)["logSha256"])
            (folder / "test.apk").write_bytes(b"changed")
            with self.assertRaises(ValueError):
                bench.read(log)
        good = dict(serial=self.install["serial"], model=self.install["model"], apk=self.hashes)
        bench.verify_install(good, self.install)
        for change in (dict(model="other"), dict(serial="other"), dict(apk={})):
            with self.assertRaises(ValueError):
                bench.verify_install(dict(good, **change), self.install)

    def test_visibility(self):
        root = r0.ROOT / "docs/reports/performance/R14/detail/lvis2"
        old = json.loads((root / "visibility-summary.json").read_text("utf8"))
        self.assertEqual(old, detail_soak.analyze(root, "visibility", 0))
        for key, value in (("ns", False), ("ns", -1), ("ns", 0), ("case", "other"), ("round", 1)):
            env, rows = r0.read_suite(root, "visibility")
            rows[-1][key] = value
            with patch.object(r0, "read_suite", return_value=(env, rows)), self.assertRaises(ValueError):
                detail_soak.analyze(root, "visibility", 0)
