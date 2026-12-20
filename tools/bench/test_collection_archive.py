"""对同包 K70 开发短测做只读复算和双端一致的故障注入。"""
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

import r23


class CollectionArchiveTest(unittest.TestCase):
    def setUp(self):
        """只解压本仓库的短测到临时目录，不接触设备和原始运行目录。"""
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.base = Path(temp.name)
        archive = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16/collection/drills.zip"
        with zipfile.ZipFile(archive) as source:
            source.extractall(self.base)
        self.clean = self.base / "transport1/clean"
        self.status = r23.check(self.clean)
        self.assertTrue(self.status["smoke"])
        self.assertEqual("display", self.status["phase"])

    def records(self, name):
        """读取演练器在设备锁外取得的状态和错误。"""
        return [r23.read_record(row) for row in (self.base / name / "drill.jsonl").read_bytes().splitlines()]

    def test_owner_and_device_after_host_exit(self):
        before, active, second, exit_row, host, reuse, after = self.records("fault1")
        self.assertEqual(self.status["apk"], before["start"]["apk"])
        self.assertEqual(before["start"], after["end"])
        self.assertIn("已有采集", active["installDenied"])
        self.assertEqual("second", second["denied"])
        self.assertNotEqual(0, exit_row["hostExit"])
        self.assertIn("instrumentation", exit_row["guardAfterExit"])
        self.assertEqual("host", host["denied"])
        self.assertTrue(reuse["reuseDenied"])
        state = r23.read_record((self.base / "fault1/host/status.json").read_bytes())
        self.assertEqual((active["owner"], active["pid"]), (state["run"], state["pid"]))
        self.assertEqual("collecting", state["state"])

    def test_no_restart_or_partial_credit(self):
        runs = {self.status["run"]}
        for path in ("fault1/host", "fault1/second", "transport1/link", "transport1/disk"):
            folder = self.base / path
            state = r23.read_record((folder / "status.json").read_bytes())
            self.assertNotIn(state["run"], runs)
            runs.add(state["run"])
            with self.assertRaisesRegex(ValueError, "采集未通过"):
                r23.check(folder)
        link = r23.read_record((self.base / "transport1/link/status.json").read_bytes())
        disk = r23.read_record((self.base / "transport1/disk/status.json").read_bytes())
        self.assertIs(type(link["adbExit"]), int)
        self.assertNotEqual(0, link["adbExit"])
        self.assertIn("Errno 28", disk["error"])
        rows = self.records("transport1")
        self.assertEqual([link["adbPid"]], [r["clientClosed"] for r in rows if "clientClosed" in r])
        self.assertEqual([self.status["run"]], [r["verified"] for r in rows if "verified" in r])
        self.assertEqual([self.status["apk"]] * 3,
                         [r["reconnected"]["apk"] for r in rows if "reconnected" in r])

    def test_both_ends_changed_does_not_allow_restart_gap_or_duplicate(self):
        # 两端同时替换，直接走协议检查，避免仅因摘要变化或两端内容不同而被拒绝。
        records = (self.clean / "device.jsonl").read_bytes().splitlines(keepends=True)
        self.assertEqual(6, len(records))
        replacement = r23.read_record(records[2])
        replacement["r23Pid"] += 1
        restarted = json.dumps(replacement).encode() + b"\n"
        for part in ([], [records[2]] * 2, [restarted]):
            rows = records[:2] + part + records[3:]
            with self.assertRaises(ValueError):
                r23.compare(b"".join(rows), b"".join(rows[:-1]), dict(self.status, lastIndex=len(rows) - 2))
