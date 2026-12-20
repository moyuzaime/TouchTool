"""合成双通道记录进行故障注入。所有设备命令均由内存替身接收。"""
import argparse
import errno
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import threading
import unittest
from unittest import mock

import engine_soak
import r0
import r23

IDLE = "ACTIVITY MANAGER RUNNING PROCESSES\nInstrumentation #0: ActiveInstrumentation{x FINISHED 1 procs}"
ACK = b"INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n"


def encode(rows):
    return b"".join(json.dumps(row).encode() + b"\n" for row in rows)


def samples(run):
    """固定两段计数，对齐 EngineSoakDeviceTest 的短测协议。"""
    rows = [dict(kind="env", model=r23.MODEL)]
    for i in (0, 5, 10):
        stats = dict.fromkeys(engine_soak.COUNTERS + engine_soak.GAUGES, 0)
        stats.update(nativeRuns=i, jniCalls=i * 10, jniNs=i * 200, steps=i * 2049, handles=1)
        rows.append(dict(kind="soak", phase="math", elapsedMs=i * 1000, targetSec=i, work=min(i, 5),
                         cycles=i, n=1024, terms=16, resources=stats))
    rows.append(dict(kind="finish", phase="math", resources=dict(stats, handles=0)))
    rows.append(dict(kind="r23End", suite="enginesoak", phase="math"))
    for n, row in enumerate(rows):
        row.update(r23Run=run, r23Pid=123, r23Index=n, r23Time=1000 + n * 5000)
    return rows


class CollectorTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.base = Path(temp.name)
        self.args = argparse.Namespace(phase="math", serial=r23.SERIAL, out=self.base / "job", smoke=True,
                                       candidate=self.base)
        self.worker = r23.Collector(self.args, clock=mock.Mock(side_effect=[1, 12]))
        self.rows = samples(self.worker.state["run"])
        self.code = 0
        self.ack = ACK
        self.device = None
        self.digest = {}
        for package, name in zip((r0.PKG, r0.PKG + ".test"), ("app.apk", "test.apk")):
            path = self.base / name
            path.write_bytes(package.encode())
            self.digest[package] = hashlib.sha256(path.read_bytes()).hexdigest()
        self.enterContext(mock.patch.object(Path, "home", return_value=self.base))
        self.shell = self.enterContext(mock.patch.object(subprocess, "check_output", side_effect=self.response))
        self.pull = self.enterContext(mock.patch.object(subprocess, "run", side_effect=self.copy))
        self.spawn = self.enterContext(mock.patch.object(subprocess, "Popen", side_effect=self.instrument))

    def response(self, command, **kwargs):
        self.assertEqual(command[:4], ["adb", "-s", r23.SERIAL, "shell"])
        cmd = " ".join(command[4:])
        if cmd.startswith("pm path "):
            return "package:/data/app/" + command[-1] + "/base.apk"
        if cmd.startswith("sha256sum "):
            return self.digest[command[-1].split("/")[-2]]
        return {"dumpsys activity processes": IDLE, "getprop ro.kernel.qemu": "0",
                "getprop ro.product.model": r23.MODEL, "pm list instrumentation": r0.RUNNER}[cmd]

    def copy(self, command, stdout, **kwargs):
        self.assertEqual(command[3:5], ["exec-out", "cat"])
        self.assertTrue(command[-1].endswith(self.worker.state["run"] + ".jsonl"))
        stdout.write(self.device if self.device is not None else encode(self.rows))

    def instrument(self, command, **kwargs):
        self.assertIn(r23.LISTENER, command)
        self.assertIn(self.worker.state["run"], command)
        proc = mock.MagicMock(pid=321)
        proc.stdout = io.BytesIO(b"".join(r23.PREFIX + encode([row]) for row in self.rows[:-1]) + self.ack)
        proc.wait.return_value = self.code
        proc.__enter__.return_value = proc
        return proc

    def state(self):
        return json.loads((self.args.out / "status.json").read_text("utf8"))

    def run_failure(self):
        with self.assertRaises((ValueError, OSError, RuntimeError)):
            self.worker.run(self.args)
        self.assertEqual(("failed", 1), (self.state()["state"], self.state()["exitCode"]))
        self.assertEqual(1, self.spawn.call_count)
        with self.assertRaises(ValueError):
            r23.check(self.args.out)

    def test_verified_raw_cannot_be_reused_or_modified(self):
        self.worker.run(self.args)
        before = len(self.shell.mock_calls)
        status = r23.check(self.args.out)
        self.assertEqual(("verified", 0, 0, 4, 123, 321),
                         tuple(status[k] for k in ("state", "adbExit", "exitCode", "lastIndex", "devicePid", "adbPid")))
        self.assertEqual(status["apk"], self.digest)
        self.assertTrue(status["heartbeat"])
        with self.assertRaises(FileExistsError):
            r23.Collector(self.args).run(self.args)
        raw = self.args.out / "data/engine/smoke-math.partial"
        raw.write_bytes(raw.read_bytes()[:-1])
        with self.assertRaisesRegex(ValueError, "摘要"):
            r23.check(self.args.out)
        self.assertEqual(before, len(self.shell.mock_calls))
        self.spawn.assert_called_once()

    def test_disconnect_does_not_dispatch_again_on_reconnect(self):
        self.code = 1
        self.run_failure()
        self.pull.assert_not_called()
        self.assertEqual(1, self.state()["adbExit"])
        self.code = 0
        with self.assertRaises(FileExistsError):
            r23.Collector(self.args).run(self.args)
        self.spawn.assert_called_once()

    def test_missing_exit_receipt(self):
        self.ack = ACK.split(b"INSTRUMENTATION_CODE")[0]
        self.run_failure()

    def test_missing_device_trailer(self):
        self.device = encode(self.rows[:-1])
        self.run_failure()

    def test_host_device_difference(self):
        self.device = encode([self.rows[0], *self.rows[2:]])
        self.run_failure()

    def test_gap(self):
        del self.rows[2]
        self.run_failure()

    def test_duplicate(self):
        self.rows.insert(2, self.rows[1])
        self.run_failure()

    def test_restart(self):
        self.rows[3]["r23Pid"] += 1
        self.run_failure()

    def test_mixed_run(self):
        self.rows[2]["r23Run"] = "9" * 32
        self.run_failure()

    def test_reject_short_host_capture(self):
        self.worker.clock = mock.Mock(side_effect=[1, 9])
        self.run_failure()

    def test_reject_work_mismatch_even_when_both_records_match(self):
        self.rows[2]["work"] = 0
        self.run_failure()

    def test_disk_full(self):
        sync = r23.synced

        def full(stream, data):
            if stream.name.endswith(".partial"):
                raise OSError(errno.ENOSPC, "磁盘已满")
            sync(stream, data)

        with mock.patch.object(r23, "synced", side_effect=full):
            self.run_failure()
        self.assertIn("磁盘已满", self.state()["error"])
        self.assertEqual(-1, self.state()["lastIndex"])

    def test_active_or_unreadable_phone_blocks_before_install(self):
        for dump in (IDLE + "\nInstrumentation #2: ActiveInstrumentation{x 1 procs}", "dump timeout", ""):
            with mock.patch.object(subprocess, "check_output", return_value=dump), self.assertRaises(RuntimeError):
                with r0.device_guard(self.args.serial):
                    self.fail("不应允许安装")
        self.spawn.assert_not_called()

    def test_single_owner_shared_across_directories(self):
        errors = []

        def other():
            try:
                with r0.device_guard(self.args.serial):
                    pass
            except RuntimeError as error:
                errors.append(error)

        with r0.device_guard(self.args.serial):
            with r0.device_guard(self.args.serial):
                thread = threading.Thread(target=other)
                thread.start()
                thread.join(3)
                self.assertFalse(thread.is_alive())
        self.assertEqual(1, len(errors))
        self.shell.assert_called_once()
        with r0.device_guard(self.args.serial):
            pass

    def test_heartbeat_and_unfinished_are_not_success(self):
        self.args.out.mkdir()
        self.worker.update(state="collecting")
        with mock.patch.object(self.worker.done, "wait", side_effect=(False, True)):
            self.worker.heartbeat()
        self.assertTrue(self.state()["heartbeat"])
        with self.assertRaises(ValueError):
            r23.check(self.args.out)
        self.shell.assert_not_called()
        self.spawn.assert_not_called()

    def test_series_requires_frozen_order_distinct_runs_and_same_preflight(self):
        order = ["preflight", *r23.PHASES]
        runs = [dict(phase="business" if not i else phase, smoke=i==0, run=phase, apk=self.digest,
                     started=f"2026-12-20T{i:02d}:00:00+0800", finished=f"2026-12-20T{i:02d}:30:00+0800",
                     sha256="f" * 64, smokeRun="preflight", smokeSha256="f" * 64)
                for i, phase in enumerate(order)]

        def audit():
            with mock.patch.object(r23, "check", side_effect=runs):
                r23.series(order[0], order[1:])

        audit()
        for i, bad in [(2, dict(run=runs[1]["run"])), (3, dict(smoke=True)), (4, dict(phase="math")),
                       (5, dict(apk={})), (6, dict(started=runs[4]["started"])), (9, dict(smokeRun="other")),
                       (9, dict(smokeSha256="b" * 64))]:
            with mock.patch.dict(runs[i], bad), self.assertRaises(ValueError):
                audit()
        self.shell.assert_not_called()
        self.spawn.assert_not_called()

    def test_stale_monitor_never_restarts(self):
        self.args.out.mkdir()
        self.worker.update(state="collecting", lastSample="2001-01-01T00:00:00+0800")
        with mock.patch("builtins.print"), self.assertRaisesRegex(ValueError, "样本"):
            r23.monitor(self.args.out)
        status = dict(self.state(), heartbeat="2001-01-01T00:00:00+0800")
        r0.write_json(self.args.out / "status.json", status)
        with mock.patch("builtins.print"), self.assertRaisesRegex(ValueError, "心跳"):
            r23.monitor(self.args.out)
        self.shell.assert_not_called()
        self.spawn.assert_not_called()
