"""R22 APK 与安装回传、冷启动、映射的离线拒绝边界。"""
from copy import deepcopy
import gzip
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

if __package__:
    from . import r22_apk as report
else:
    import r22_apk as report


def fixture():
    """从历史 ZIP 分项构造测试输入，补充模拟桥接表，无真机或发布结论。"""
    packages = report.read(report.ROOT / "docs/reports/performance/R16/apk/size.json")["packages"]
    inputs = {"baseline": packages["baseline"], "candidate": packages["r8Resources"]}
    evidence = dict(digests={}, bridges={})
    for name, row in inputs.items():
        row["contracts"].update(cards=10, entries=259)
        evidence["digests"][name] = {"app.apk": row["sha256"], "test.apk": report.sha(name.encode())}
        evidence["bridges"][name] = dict(host=100, tests=20, missingTypes=[], missingResources=0,
                                         missingRegistrars=[], missingStartup=[])
    evidence["digests"]["candidate"]["mapping.txt"] = "a" * 64
    delta = report.apk_size.comparison(inputs["baseline"], inputs["candidate"])
    return dict(reference="baseline", packages=inputs, deltas={"candidate": delta}), evidence


class ApkTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def test_archive_can_be_passed_back_without_device_claim(self):
        size, evidence = fixture()
        files = self.root / "size.json", self.root / "evidence.json"
        for path, data in zip(files, (size, evidence)):
            path.write_text(json.dumps(data), encoding="utf8")
        summary = report.verify(*files)
        self.assertFalse(summary["apkFilesChecked"])
        self.assertFalse(summary["signatureChecked"])
        self.assertIsNone(summary["cold"])
        self.assertIsNone(summary["compatibility"])
        self.assertEqual(-6596606, summary["delta"]["bytes"])
        files[1].write_text(json.dumps(summary), encoding="utf8")
        self.assertEqual(summary, report.verify(*files))

    def test_rejects_missing_bridge_and_mixed_digest(self):
        for key, val in (("missingTypes", ["X"]), ("missingResources", 1),
                         ("missingRegistrars", ["Y"]), ("missingStartup", ["Z"])):
            size, evidence = fixture()
            evidence["bridges"]["candidate"][key] = val
            with self.assertRaises(ValueError):
                report.comparison(size, evidence)
        for name in ("app.apk", "test.apk", "mapping.txt"):
            size, evidence = fixture()
            evidence["digests"]["candidate"][name] = "123"
            with self.assertRaises(ValueError):
                report.comparison(size, evidence)

    def test_rejects_changed_library_contract_or_size(self):
        original, evidence = fixture()
        for key in ("model", "missing", "native", "package", "size", "delta", "build"):
            size = deepcopy(original)
            row = size["packages"]["candidate"]
            if key == "model":
                row["contracts"]["modelFields"]["sha256"] = "1" * 64
            elif key == "missing":
                row["contracts"]["missing"] = ["constructor"]
            elif key == "native":
                row["members"]["lib/arm64-v8a/libnative.so"]["sha256"] = "0" * 64
            elif key == "package":
                row["package"] = "top.bogey.touch_tool"
            elif key == "size":
                row["groups"]["dex"]["packed"] += 1
            elif key == "build":
                row["buildIds"]["libnative.so"] = "0" * 40
            if key == "delta":
                size["deltas"]["candidate"]["bytes"] = 0
            else:
                size["deltas"]["candidate"] = report.apk_size.comparison(size["packages"]["baseline"], row)
            with self.assertRaises(ValueError):
                report.comparison(size, evidence)

    def test_rejects_wrong_mapping_and_corrupt_body(self):
        body = b"example.Task -> example.Task:\n"
        identity = report.sha(body)
        data = (f"# compiler: R8\n# pg_map_id: {identity}\n"
                f"# pg_map_hash: SHA-256 {identity}\n").encode() + body
        app, mapping = self.root / "app.apk", self.root / "mapping.txt"
        mapping.write_bytes(data)
        with zipfile.ZipFile(app, "w") as apk:
            apk.writestr("classes.dex", b'~~R8{"pg-map-id":"' + identity.encode() + b'"}')
        self.assertEqual(report.sha(data), report.verify_mapping(app, mapping))
        mapping.write_bytes(data + b"x")
        with self.assertRaises(ValueError):
            report.verify_mapping(app, mapping)
        mapping.write_bytes(data)
        with zipfile.ZipFile(app, "w") as apk:
            apk.writestr("classes.dex", b'~~R8{"pg-map-id":"000"}')
        with self.assertRaises(ValueError):
            report.verify_mapping(app, mapping)

    def test_signer_versions_and_duplicate_owner(self):
        with patch.object(report.subprocess, "run") as run:
            for prefix in ("Signer #1", "V2 Signer:", "V3.1 Signer:"):
                run.return_value.stdout = (prefix + " certificate SHA-256 digest: " + "b" * 64 + "\n").encode()
                self.assertEqual("b" * 64, report.signer(self.root, self.root))
            run.return_value.stdout += ("V3 Signer: certificate SHA-256 digest: " + "c" * 64).encode()
            with self.assertRaises(ValueError):
                report.signer(self.root, self.root)

    def test_separate_cold_trials_and_order(self):
        previous = report.history()
        self.assertEqual((20, 23.607, False), tuple(previous["first"][k] for k in
                                                    ("repeats", "deltaPct", "p95Within5Pct")))
        self.assertEqual((40, -6.231, True), tuple(previous["expanded"][k] for k in
                                                  ("repeats", "deltaPct", "p95Within5Pct")))
        origin = report.HISTORICAL / "cold"
        env = report.read(origin / "env.json")
        (self.root / "env.json").write_text(json.dumps(env), encoding="utf8")
        lines = (origin / "cold.jsonl").read_bytes()
        path = self.root / "cold.jsonl.gz"
        path.write_bytes(gzip.compress(lines))
        self.assertEqual(previous["first"], report.cold(self.root, env["builds"], "A", "E"))
        with self.assertRaises(ValueError):
            report.cold(self.root, dict(reversed(env["builds"].items())), "A", "E")
        path.write_bytes(gzip.compress(b"\n".join(lines.splitlines()[1:])))
        with self.assertRaises(ValueError):
            report.cold(self.root, env["builds"], "A", "E")

    def test_no_compatibility_for_mixed_install_or_missing_probe(self):
        raw = gzip.decompress(report.apk_probe.REFERENCE.read_bytes())
        header, _ = report.apk_probe.action_contracts.read_log(raw)
        pair = {"app.apk": header["apk"], "test.apk": header["testApk"]}
        info = dict(model=report.apk_probe.MODEL, serial=report.apk_probe.SERIAL, system="fixture", time="fixture",
                    sha256={report.PKG: pair["app.apk"], report.PKG + ".test": pair["test.apk"]})
        (self.root / "manifest.json").write_text(json.dumps(info), encoding="utf8")
        with self.assertRaisesRegex(ValueError, "安装摘要"):
            report.verify_run(self.root, {**pair, "test.apk": "7" * 64}, True)
        (self.root / "contracts.log.gz").write_bytes(gzip.compress(raw))
        with self.assertRaisesRegex(ValueError, "probe.log"):
            report.verify_run(self.root, pair, True)

    def test_rejects_conflicting_or_interrupted_log(self):
        (self.root / "probe.log").write_bytes(b"probe")
        self.assertEqual(b"probe", report.raw_log(self.root, "probe.log"))
        (self.root / "probe.partial").write_bytes(b"")
        with self.assertRaises(ValueError):
            report.raw_log(self.root, "probe.log")
        (self.root / "probe.partial").unlink()
        (self.root / "probe.log.gz").write_bytes(gzip.compress(b"probe"))
        with self.assertRaises(ValueError):
            report.raw_log(self.root, "probe.log")


if __name__ == "__main__":
    unittest.main()
