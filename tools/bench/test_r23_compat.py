"""R23 短测证据的拒绝路径与冻结语义。只读版本库样本，所有模拟回执都在临时目录。"""
import gzip
import json
from pathlib import Path
import tempfile
import struct
import unittest

import r23_compat as check


def stub(method, status=0):
    def state(code):
        cls, name = method.split("#")
        fields = dict(id="AndroidJUnitRunner", current=1, numtests=1, test=name)
        fields["class"] = cls
        return "".join(f"INSTRUMENTATION_STATUS: {k}={v}\n" for k, v in fields.items()) + (
            f"INSTRUMENTATION_STATUS_CODE: {code}\n")
    return (state(1) + state(status) + "OK (1 test)\nINSTRUMENTATION_CODE: -1\n").encode()


class CompatibilityTest(unittest.TestCase):
    def test_plan_is_only_k70(self):
        commands = [s for s in check.commands() if s.startswith("adb ")]
        self.assertTrue(all(cmd.startswith("adb -s dae279cb shell am instrument -w -r ")
                            and check.freeze.RUNNER in cmd for cmd in commands))
        joined = "\n".join(commands)
        for name in ("continuousCanvas", "visionOverlay", "Soak", "lockscreen", "pm grant"):
            self.assertNotIn(name, joined)
        for name in ("#dynamicEdit500", "#dynamicRowsAndUndo", "EngineFallbackDeviceTest",
                     "LegacyReplayDeviceTest", "-e phase write", "-e phase read", "-e rounds 100"):
            self.assertIn(name, joined)

    def test_short_scope(self):
        cases = check.ui_cases()
        self.assertEqual([29, 13, 12, 2, 5, 5, 6],
                         [len(cases[k]) for k in ("special", "themes", "picker", "pickerExtra",
                                                 "texture", "detailWait", "editor")])
        self.assertIn(check.PREFIX + check.CANVAS + "tenThousandRoundTrip", cases["special"])

    def test_fallback_and_old_task(self):
        for name, (folder, _, _, _) in check.REFERENCE.items():
            data = check.file_bytes(check.REPORT / folder, name + ".log")
            check.compare(name, data)
        source = check.file_bytes(check.REPORT / "R19/coll5", "baseline.log")
        self.assertIn(b"JAVA_FALLBACK", source)
        with self.assertRaises(ValueError):
            check.compare("baseline", source.replace(b"JAVA_FALLBACK", b"RUST_VM"))

    def test_truncated_skipped_and_mixed(self):
        method = check.PREFIX + "ui.EditorUiDeviceTest#formulaInsertionAtCursor"
        raw = stub(method)
        self.assertEqual({method: []}, check.parse(raw, 1))
        for bad in (raw[:-10], raw + raw, stub(method, -4), b"Process crashed.\n" + raw,
                    b"OK (3 tests)\n" + raw, b"INSTRUMENTATION_FAILED\n" + raw):
            with self.assertRaises(ValueError):
                check.parse(bad, 1)
        failure = raw.split(b"INSTRUMENTATION_STATUS_CODE: 1")[0] + (
            b"INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_RESULT: shortMsg=Process crashed.\n"
            b"INSTRUMENTATION_CODE: 0\n")
        with self.assertRaises(ValueError):
            check.parse(failure, 1)

    def test_archive_ambiguity(self):
        with tempfile.TemporaryDirectory() as name:
            folder = Path(name)
            (folder / "a.log.gz").write_bytes(gzip.compress(b"data"))
            self.assertEqual(b"data", check.file_bytes(folder, "a.log"))
            (folder / "a.log").write_bytes(b"data")
            with self.assertRaises(ValueError):
                check.file_bytes(folder, "a.log")
            (folder / "a.log").unlink()
            (folder / "a.partial").write_bytes(b"data")
            with self.assertRaises(ValueError):
                check.file_bytes(folder, "a.log")

    def test_paired_disk_receipts(self):
        logs = {"writeReceipt": b"w", "readReceipt": b"r"}
        calls = []
        for i, phase in enumerate(("write", "read")):
            name = phase + "Receipt"
            calls.append(dict(command=["build/v40/short.py", "reference/candidate", "detailDisk",
                                       check.DETAIL + "acrossProcesses", name, phase],
                              sha256=check.sha(logs[name]), tokenSha256="a" * 64,
                              started=f"2026-12-20T20:00:0{i + 1}+08:00",
                              ended=f"2026-12-20T20:00:0{i + 2}+08:00"))

        def verify(items):
            receipt = b"\n".join(map(check.canonical, items))
            return check.check_disk(receipt, logs, "2026-12-20T20:00:00+08:00")

        self.assertTrue(verify(calls)["paired"])
        for change in (dict(sha256="f" * 64), dict(tokenSha256="b" * 64),
                       dict(command=calls[0]["command"]), dict(started=calls[0]["started"])):
            with self.assertRaises(ValueError):
                verify([calls[0], dict(calls[1], **change)])
        with self.assertRaises(ValueError):
            verify(calls[:1])

    def test_native_identity(self):
        elf = bytearray(156)
        elf[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<H", elf, 18, 183)
        struct.pack_into("<Q", elf, 32, 64)
        struct.pack_into("<HH", elf, 54, 56, 1)
        struct.pack_into("<IIQQQQ", elf, 64, 4, 0, 120, 0, 0, 36)
        struct.pack_into("<III4s20s", elf, 120, 4, 20, 3, b"GNU\0", b"\x42" * 20)
        self.assertEqual(check.build_id(elf), "42" * 20)
        for bad in (elf[:48], elf[:-1], elf.replace(b"GNU", b"XXX")):
            with self.assertRaises(ValueError):
                check.build_id(bad)

    def test_trim_must_rebuild(self):
        data = check.file_bytes(check.REPORT / "R16/edits/after", "trim.log")
        env, rows = next(iter(check.parse(data, 1, 2).values()))
        self.assertEqual(0, check.check_trim(env, rows)["retained"])
        rows["samples"][5]["tiles"] = 0
        with self.assertRaises(ValueError):
            check.check_trim(env, rows)

    def test_substituted_candidate(self):
        with tempfile.TemporaryDirectory() as name:
            folder = Path(name)
            manifest = dict(serial="dae279cb", model="23113RKC6C", system="test", time="test",
                            sha256={check.freeze.PKG: "a" * 64, check.freeze.PKG + ".test": "b" * 64})
            (folder / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
            (folder / "frozen.json").write_text('{"commit":"dd8ec075"}', encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "构建参数"):
                check.install(folder)


if __name__ == "__main__":
    unittest.main()
