"""用合成短测流和冻结动作结构验证 APK 核对器，全程离线。"""
from contextlib import nullcontext
import copy
import gzip
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import apk_probe as probe


def stream(cases):
    """生成 AndroidJUnitRunner 的独立状态批次。"""
    lines = []
    for i, ((name, method), rows) in enumerate(cases.items(), 1):
        start = [f"INSTRUMENTATION_STATUS: {k}={v}" for k, v in
                 {"class": name, "test": method, "current": i, "numtests": len(cases), "id": "AndroidJUnitRunner"}.items()]
        lines.extend(start + ["INSTRUMENTATION_STATUS_CODE: 1"])
        for row in rows:
            lines.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
        lines.extend(start + ["INSTRUMENTATION_STATUS_CODE: 0"])
    lines.extend([f"OK ({len(cases)} test{'s' if len(cases) > 1 else ''})", "INSTRUMENTATION_CODE: -1"])
    return "\n".join(lines).encode()


class ApkProbeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.info = dict(model=probe.MODEL, serial=probe.SERIAL)

    def test_missing_skipped_duplicate_and_foreign_results(self):
        valid = stream(probe.CASES)
        self.assertEqual(6, probe.verify_stream(valid, probe.CASES))
        for broken in (valid[:-10], valid + b"\n" + valid, valid.replace(b"CODE: 0", b"CODE: -3", 1),
                       valid.replace(b"scriptSurface", b"other"), valid.replace(b'"logs": 4', b'"logs": 3'),
                       valid.replace(b'"color": true', b'"color": 1'), valid.replace(b"current=1", b"current=2", 1)):
            with self.assertRaises(ValueError):
                probe.verify_stream(broken, probe.CASES)
        swapped = copy.deepcopy(probe.CASES)
        swapped[probe.PROBE, "scriptSurface"], swapped[probe.PROBE, "nativeRoundTrip"] = (
            swapped[probe.PROBE, "nativeRoundTrip"], swapped[probe.PROBE, "scriptSurface"])
        with self.assertRaises(ValueError):
            probe.verify_stream(stream(swapped), probe.CASES)

    def test_history_must_include_whole_fallback_and_reopen(self):
        legacy = stream(probe.HISTORY)
        self.assertEqual(1, probe.verify_stream(legacy, probe.HISTORY))
        for broken in (legacy.replace(b"JAVA_FALLBACK", b"JAVA"), legacy.replace(b"reopened", b"original"),
                       legacy.replace(b"wait-20000", b"wait-0")):
            with self.assertRaises(ValueError):
                probe.verify_stream(broken, probe.HISTORY)

    def test_action_log_must_match_both_apks(self):
        raw = gzip.decompress(probe.REFERENCE.read_bytes())
        header, _ = probe.action_contracts.read_log(raw)
        digest = {}
        for suffix, name, key in (("", "app.apk", "apk"), (".test", "test.apk", "testApk")):
            body = name.encode()
            (self.root / name).write_bytes(body)
            sha = hashlib.sha256(body).hexdigest()
            digest[probe.r0.PKG + suffix] = sha
            raw = raw.replace(header[key].encode(), sha.encode())
        manifest = self.root / "manifest.json"
        manifest.write_text(json.dumps(dict(self.info, sha256=digest)))
        (self.root / "contracts.log").write_bytes(raw)
        (self.root / "probe.log").write_bytes(stream(probe.CASES))
        (self.root / "legacy.log").write_bytes(stream(probe.HISTORY))
        result = probe.verify_suite(self.root)
        self.assertEqual((8, 243), (result["tests"], result["actions"]))
        self.assertTrue(result["apkFilesChecked"])
        for name in ("contracts", "probe", "legacy"):
            (self.root / (name + ".log.gz")).write_bytes(gzip.compress((self.root / (name + ".log")).read_bytes()))
        evidence = self.root / "evidence.json"
        pair = {"app.apk": digest[probe.r0.PKG], "test.apk": digest[probe.r0.PKG + ".test"]}
        evidence.write_text(json.dumps(dict(digests={"baseline": pair})))
        self.assertFalse(probe.verify_suite(self.root, evidence=evidence)["apkFilesChecked"])
        pair["test.apk"] = "0" * 64
        evidence.write_text(json.dumps(dict(digests={"baseline": pair})))
        with self.assertRaisesRegex(ValueError, "归档摘要"):
            probe.verify_suite(self.root, evidence=evidence)
        (self.root / "test.apk").write_bytes(b"replacement")
        with self.assertRaisesRegex(ValueError, "归档包"):
            probe.verify_suite(self.root)
        digest[probe.r0.PKG + ".test"] = hashlib.sha256(b"replacement").hexdigest()
        manifest.write_text(json.dumps(dict(self.info, sha256=digest)))
        with self.assertRaisesRegex(ValueError, "安装包摘要"):
            probe.verify_suite(self.root)

    def test_external_runner_is_limited_to_installed_k70_and_three_suites(self):
        app, test = self.root / "app.apk", self.root / "test.apk"
        app.write_bytes(b"fixture")
        test.write_bytes(b"tests")
        raw = gzip.decompress(probe.REFERENCE.read_bytes())
        header, _ = probe.action_contracts.read_log(raw)
        digests = {}
        for path, key, suffix in ((app, "apk", ""), (test, "testApk", ".test")):
            digest = hashlib.sha256(path.read_bytes()).hexdigest()
            raw = raw.replace(header[key].encode(), digest.encode())
            digests[probe.r0.PKG + suffix] = digest
        dest = self.root / "run"
        calls = []

        def record(command, **kwargs):
            self.assertEqual(["adb", "-s", probe.SERIAL, "shell", "am", "instrument"], command[:6])
            self.assertEqual(probe.r0.RUNNER, command[-1])
            suite = command[command.index("suite") + 1]
            calls.append(suite)
            kwargs["stdout"].write({"contracts": raw, "apkProbe": stream(probe.CASES),
                                    "baseline": stream(probe.HISTORY)}[suite])

        with (patch.object(probe.r0, "device_guard", return_value=nullcontext()),
              patch.object(probe.r0, "require_idle"),
              patch.object(probe.r0, "installed_apks", return_value=digests) as installed,
              patch.object(probe.subprocess, "check_output", return_value="other") as prop,
              patch.object(probe.subprocess, "run", side_effect=record)):
            with self.assertRaisesRegex(ValueError, "K70"):
                probe.collect_installed(dest, app, test)
            prop.return_value = probe.MODEL
            installed.return_value = {}
            with self.assertRaisesRegex(ValueError, "已安装包"):
                probe.collect_installed(dest, app, test)
            self.assertFalse(dest.exists())
            installed.return_value = digests
            probe.collect_installed(dest, app, test)
            self.assertEqual(8, probe.verify_suite(dest)["tests"])
            with self.assertRaises(FileExistsError):
                probe.collect_installed(dest, app, test)
            self.assertEqual(["contracts", "apkProbe", "baseline"], calls)
            with self.assertRaisesRegex(ValueError, "不能跳过"):
                probe.verify_suite(dest, history=False)
            sample = self.root / "partial-scope"
            probe.collect_installed(sample, app, test, history=False)
            result = probe.verify_suite(sample, history=False)
            self.assertEqual((7, "not_run"), (result["tests"], result["legacy"]))
            with self.assertRaises(FileNotFoundError):
                probe.verify_suite(sample)
            with patch.object(probe.subprocess, "run", side_effect=TimeoutError()):
                with self.assertRaises(TimeoutError):
                    probe.collect_installed(self.root / "stop", app, test)
            self.assertTrue((self.root / "stop/contracts.partial").exists())

    def test_cold_reject_mixed_apks_skipped_warmup_and_partial(self):
        apks = {}
        for name in ("baseline", "candidate"):
            apk = self.root / (name + ".apk")
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("lib/arm64-v8a/libnative.so", name)
            apks[name] = apk
        builds = {k: probe.cold_start.package(p) for k, p in apks.items()}
        env = self.root / "env.json"
        env.write_text(json.dumps(dict(self.info, repeats=10, builds=builds)))
        rows = [dict(group=name, batch=batch, index=i, temperature=335,
                     TotalTime=999 if i < 0 else 100 + 5 * (name == "candidate"), WaitTime=150)
                for batch, order in enumerate((builds, reversed(builds))) for name in order for i in range(-1, 5)]
        data = self.root / "cold.jsonl"
        text = "\n".join(map(json.dumps, rows))
        data.write_text(text)
        result = probe.compare_cold(self.root, **apks)
        self.assertEqual(10, result["samples"]["candidate"]["TotalTime"]["count"])
        self.assertEqual(5.0, result["totalTimeDeltaPct"]["p95"])
        self.assertTrue(result["p95Within5Pct"])
        data.write_text(text.replace("105", "106"))
        self.assertFalse(probe.compare_cold(self.root, **apks)["p95Within5Pct"])
        with self.assertRaises(ValueError):
            probe.compare_cold(self.root, *reversed(list(apks.values())))
        for wrong in ("\n".join(text.splitlines()[1:]), text.replace("335", "null"), text.replace("150", "-1")):
            data.write_text(wrong)
            with self.assertRaises(ValueError):
                probe.compare_cold(self.root, **apks)
        data.write_text(text)
        (self.root / "cold.partial").touch()
        with self.assertRaises(ValueError):
            probe.compare_cold(self.root, **apks)
