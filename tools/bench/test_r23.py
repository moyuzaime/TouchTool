"""合成双通道记录进行故障注入。所有设备命令均由内存替身接收。"""
import argparse
import errno
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from unittest import mock

import engine_soak
import r0
import r23

IDLE = "ACTIVITY MANAGER RUNNING PROCESSES\nInstrumentation #0: ActiveInstrumentation{x FINISHED 1 procs}"
IDENTITY = b"".join(b"INSTRUMENTATION_STATUS: " + item + b"\n" for item in (
    b"class=top.bogey.touch_tool.runtime.engine.EngineSoakDeviceTest", b"test=runLong",
    b"current=1", b"numtests=1", b"id=AndroidJUnitRunner"))
ACK = (IDENTITY + b"INSTRUMENTATION_STATUS_CODE: 1\n" + b"INSTRUMENTATION_STATUS_CODE: 2\n" * 5
       + IDENTITY + b"INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n")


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
        self.round("job")
        self.digest = {}
        for package, name in zip((r0.PKG, r0.PKG + ".test"), ("app.apk", "test.apk")):
            path = self.base / name
            path.write_bytes(package.encode())
            self.digest[package] = hashlib.sha256(path.read_bytes()).hexdigest()
        self.enterContext(mock.patch.object(Path, "home", return_value=self.base))
        self.shell = self.enterContext(mock.patch.object(subprocess, "check_output", side_effect=self.response))
        self.pull = self.enterContext(mock.patch.object(subprocess, "run", side_effect=self.copy))
        self.spawn = self.enterContext(mock.patch.object(subprocess, "Popen", side_effect=self.instrument))

    def round(self, name):
        """每轮使用新的运行编号和目录。设备调用计数跨轮累计。"""
        self.args.out = self.base / name
        self.worker = r23.Collector(self.args, clock=mock.Mock(side_effect=[1, 12]))
        self.rows = samples(self.worker.state["run"])
        self.code = 0
        self.ack = ACK
        self.device = None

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
        before = self.spawn.call_count
        with self.assertRaises((ValueError, OSError, RuntimeError, subprocess.SubprocessError)):
            self.worker.run(self.args)
        self.assertEqual(("failed", 1), (self.state()["state"], self.state()["exitCode"]))
        self.assertEqual(before + 1, self.spawn.call_count)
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

    def test_offline_verification_never_rewrites_archived_summary(self):
        self.worker.run(self.args)
        summary = self.args.out / "data/summary.json"
        self.assertTrue(summary.is_file())
        with mock.patch.object(r0, "write_json", side_effect=AssertionError("离线复核禁止写入")):
            r23.check(self.args.out)
            summary.unlink()
            r23.check(self.args.out)
            self.assertFalse(summary.exists())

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

    def test_three_interrupted_runs_cannot_supply_the_fourth(self):
        """第一轮断线、第二轮回传旧副本、第三轮尾标串轮。新一轮必须独立完成。"""
        failed = {}

        def capture():
            self.run_failure()
            root = self.args.out
            failed[root] = {p: p.read_bytes() for p in root.rglob("*") if p.is_file()}

        previous = encode(self.rows)
        previous_id = self.worker.state["run"]
        self.rows = self.rows[:3]
        self.code, self.ack = 1, b""
        capture()
        self.assertEqual(1, self.state()["lastIndex"])
        self.pull.assert_not_called()

        self.round("again")
        self.device = previous
        capture()
        self.round("wrong-end")
        self.rows[-1]["r23Run"] = previous_id
        capture()
        self.round("fresh")
        self.worker.run(self.args)
        good = r23.check(self.args.out)
        runs = {good["run"]}
        for root, contents in failed.items():
            runs.add(json.loads((root / "status.json").read_bytes())["run"])
            with self.assertRaises(ValueError):
                r23.check(root)
            self.assertEqual(contents, {p: p.read_bytes() for p in root.rglob("*") if p.is_file()})
        self.assertEqual(4, len(runs))
        self.assertEqual(4, self.spawn.call_count)
        self.assertEqual(3, self.pull.call_count)

    def test_contradictory_receipts_never_trigger_device_pull(self):
        for i, ack in enumerate((ACK.replace(b"CODE: 2", b"CODE: -2", 1),
                                 ACK.replace(b"INSTRUMENTATION_STATUS_CODE: 2\n", b"", 1),
                                 ACK.replace(b"CODE: 1", b"CODE: -3", 1),
                                 b"FAILURES!!!\n" + ACK, ACK + b"INSTRUMENTATION_CODE: -1\n",
                                 ACK + b"lost transport\n")):
            self.round(str(i))
            self.ack = ack
            self.run_failure()
        self.pull.assert_not_called()

    def test_all_endurance_targets_and_cadence(self):
        import business_soak
        for name in r23.PHASES:
            for smoke in ([False, True] if name in r23.SMOKE else [False]):
                flags = r23.expected_flags(name, smoke)
                if name == "business":
                    self.assertEqual(business_soak.config(smoke)["flags"], flags)
                elif name in engine_soak.DURATION:
                    owner = "EngineCoexistDeviceTest" if name in ("parallel", "display") else "EngineSoakDeviceTest"
                    self.assertEqual(["-e", "suite", "enginesoak", "-e", "class",
                                      "top.bogey.touch_tool.runtime.engine." + owner + "#runLong",
                                      "-e", "phase", name, "-e", "seconds",
                                      "10" if smoke else str(engine_soak.DURATION[name]),
                                      "-e", "period", "5" if smoke else "60"], flags)
                else:
                    target = r0.SUITES["soak"] if name == "soak" else r23.endurance.TESTS[name]
                    self.assertEqual(["-e", "suite", name, "-e", "class", "top.bogey.touch_tool." + target,
                                      "-e", "rounds", "1", "-e", "seconds",
                                      "28800" if name == "soak" else "1800"], flags)
        with self.assertRaises(ValueError):
            r23.expected_flags("r22", False)
        with self.assertRaises(ValueError):
            r23.expected_flags("logsoak", True)

    def test_wrong_target_aborts_before_transport(self):
        flags = r23.expected_flags("math", True)
        flags[5] = "top.bogey.touch_tool.service.TriggerDeviceTest#queuedEntries"
        with self.assertRaisesRegex(ValueError, "派发参数"):
            self.worker.transport(flags, self.base / "raw", self.base / "log")
        self.shell.assert_not_called()
        self.spawn.assert_not_called()
        self.pull.assert_not_called()

    def test_matching_wrong_flags_in_status_and_metadata_are_rejected(self):
        self.worker.run(self.args)
        path = self.args.out / "data/engine/smoke-math-env.json"
        env = r23.read_record(path.read_bytes())
        status = self.state()
        for index, value in ((2, "r22"), (5, "top.bogey.touch_tool.service.TriggerDeviceTest#queuedEntries"),
                             (8, "vision"), (11, "5"), (14, "10")):
            flags = list(env["flags"])
            flags[index] = value
            r0.write_json(path, dict(env, flags=flags))
            r0.write_json(self.args.out / "status.json", dict(status, flags=flags + status["flags"][-6:]))
            with self.subTest(index=index), self.assertRaisesRegex(ValueError, "派发参数"):
                r23.check(self.args.out)
        self.spawn.assert_called_once()

    def test_wrong_or_missing_junit_identity_never_triggers_device_pull(self):
        for i, bad in enumerate((ACK.replace(b"runLong", b"continuous", 1),
                                 ACK.replace(b"EngineSoakDeviceTest", b"EngineCoexistDeviceTest"),
                                 ACK.replace(b"numtests=1", b"numtests=2"),
                                 ACK.replace(IDENTITY, b"", 1),
                                 ACK.replace(IDENTITY, IDENTITY + IDENTITY, 1))):
            self.round("identity" + str(i))
            self.ack = bad
            self.run_failure()
            self.assertIn("回执", self.state()["error"])
        self.pull.assert_not_called()

    def test_postcheck_uses_complete_receipt_and_device_trailer(self):
        self.worker.run(self.args)
        self.assertEqual(2, self.state()["protocol"])
        receipt = self.args.out / "data/engine/smoke-math.log"
        receipt.write_bytes(b"extra diagnostic\n" + ACK)
        with self.assertRaisesRegex(ValueError, "摘要"):
            r23.check(self.args.out)
        receipt.write_bytes(ACK)
        self.rows[-1]["r23Time"] += 1
        (self.args.out / "device.jsonl").write_bytes(encode(self.rows))
        with self.assertRaisesRegex(ValueError, "摘要"):
            r23.check(self.args.out)
        self.spawn.assert_called_once()

    def test_legacy_receipt_still_requires_full_sequence(self):
        self.worker.run(self.args)
        status = self.state()
        for key in ("protocol", "receiptSha256", "deviceSha256"):
            del status[key]
        r0.write_json(self.args.out / "status.json", status)
        r23.check(self.args.out)
        (self.args.out / "data/engine/smoke-math.log").write_bytes(ACK.replace(b"CODE: 2", b"CODE: -2", 1))
        with self.assertRaisesRegex(ValueError, "回执"):
            r23.check(self.args.out)

    def test_device_pid_reuse_short_clock_and_invalid_types(self):
        for i, mutate in enumerate((dict(r23Time=1), dict(r23Pid=123.0), dict(r23Index=True))):
            self.round(str(i))
            self.rows[1].update(mutate)
            self.run_failure()
        self.round("frozen")
        for row in self.rows:
            row["r23Time"] = 1000
        self.run_failure()
        self.assertIn("单调时钟", self.state()["error"])

    def test_offline_size_limits_include_the_trailer(self):
        path = self.base / "oversized"
        with mock.patch.object(r23, "LIMIT", 100):
            path.write_bytes(b"x" * 100)
            self.assertEqual(100, len(r23.bounded(path)))
            path.write_bytes(b"x" * 101)
            with self.assertRaisesRegex(ValueError, "长度"):
                r23.bounded(path)
        with self.assertRaisesRegex(ValueError, "样本数"):
            r23.receipt(path, r23.MAX_ROWS, "math")

    def test_ambiguous_json_fields_rejected(self):
        for data in (b'{"r23Pid": 1, "r23Pid": 2}', b'{"state": "failed", "state": "verified"}', b'[]',
                     b'{"sample": [NaN]}', b'{"total": Infinity}', b'{"n": -Infinity}', b'{"ms": 1e9999}'):
            with self.assertRaises(ValueError):
                r23.read_record(data)

    def test_interrupted_device_copy_only_preserves_partial(self):
        def timeout(command, stdout, **kwargs):
            stdout.write(encode(self.rows[:2]))
            raise subprocess.TimeoutExpired(command, 45)
        self.pull.side_effect = timeout
        self.run_failure()
        self.assertEqual(encode(self.rows[:2]), (self.args.out / "device.jsonl").read_bytes())
        self.pull.assert_called_once()

    def test_package_changed_before_query_at_end(self):
        def replace(command, stdout, **kwargs):
            self.copy(command, stdout, **kwargs)
            self.digest[r0.PKG] = "e" * 64
        self.pull.side_effect = replace
        self.run_failure()
        self.assertIn("设备或候选包", self.state()["error"])

    def test_failed_heartbeat_invalidates_otherwise_complete_transfer(self):
        fault = OSError(errno.ENOSPC, "心跳落盘失败")
        with mock.patch.object(self.worker.done, "wait", return_value=False), \
                mock.patch.object(self.worker, "update", side_effect=fault):
            self.worker.heartbeat()
        self.assertIs(self.worker.fault, fault)
        self.run_failure()
        self.assertIn("心跳落盘失败", self.state()["error"])
        self.assertTrue((self.args.out / "device.jsonl").exists())

    def test_failed_atomic_replace_keeps_previous_readable_status(self):
        self.args.out.mkdir()
        self.worker.update(state="collecting")
        before = self.state()
        with mock.patch.object(Path, "replace", side_effect=PermissionError()), \
                mock.patch.object(time, "sleep") as sleep, self.assertRaises(PermissionError):
            self.worker.update(lastIndex=1)
        self.assertEqual(before, self.state())
        self.assertEqual(10, sleep.call_count)
        self.spawn.assert_not_called()


class HostExitTest(unittest.TestCase):
    def test_real_host_exit_releases_only_host_lock(self):
        """本地 Python 子进程仅写入合成样本，异常退出后验证跨进程锁与设备忙保护。"""
        child_script = r"""
import argparse, os, sys
from pathlib import Path
from unittest import mock
import r0, r23
root = Path(sys.argv[1])
args = argparse.Namespace(out=root / "partial", phase="math", smoke=True, serial=r23.SERIAL)
class Crash(r23.Collector):
    def collect(self, args):
        with r0.device_guard(args.serial):
            with (self.root / "sample.partial").open("xb") as out:
                r23.synced(out, b'{"index":0}\n')
                self.update(state="collecting", lastIndex=0, lastSample=r23.stamp())
                sys.stdin.buffer.read(1)
                os._exit(73)
with mock.patch.object(Path, "home", return_value=root), \
     mock.patch.object(r0, "require_idle"), \
     mock.patch.object(r23.subprocess, "Popen", side_effect=AssertionError("no subprocess")):
    Crash(args).run(args)
"""
        with tempfile.TemporaryDirectory() as temp, mock.patch.object(Path, "home", return_value=Path(temp)), \
                mock.patch.object(subprocess, "check_output", return_value=IDLE) as query:
            root = Path(temp) / "partial"
            proc = subprocess.Popen([sys.executable, "-B", "-X", "utf8", "-c", child_script, temp],
                                    cwd=Path(__file__).resolve().parent, stdin=subprocess.PIPE,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
            try:
                deadline = time.monotonic() + 8
                while proc.poll() is None and time.monotonic() < deadline:
                    path = root / "status.json"
                    if path.exists() and r23.read_record(path.read_bytes())["state"] == "collecting":
                        break
                    time.sleep(.02)
                else:
                    self.fail("本地故障进程未进入采样状态")
                with self.assertRaisesRegex(RuntimeError, "已有采集"):
                    with r0.device_guard(r23.SERIAL):
                        self.fail("在途进程仍持锁")
                query.assert_not_called()
            finally:
                output, _ = proc.communicate(b"x", timeout=8)
            self.assertEqual(73, proc.returncode, output)
            state = r23.read_record((root / "status.json").read_bytes())
            self.assertEqual((proc.pid, 0, None), (state["pid"], state["lastIndex"], state["exitCode"]))
            self.assertEqual(b'{"index":0}\n', (root / "sample.partial").read_bytes())
            with self.assertRaises(ValueError):
                r23.check(root)
            query.return_value = IDLE + "\nInstrumentation #2: ActiveInstrumentation{x 1 procs}"
            with self.assertRaisesRegex(RuntimeError, "未结束"):
                with r0.device_guard(r23.SERIAL):
                    self.fail("主机退出不代表手机空闲")
            query.return_value = IDLE
            with r0.device_guard(r23.SERIAL):
                pass
            self.assertEqual(2, query.call_count)
