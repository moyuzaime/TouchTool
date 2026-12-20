"""合成 K70 回执做离线故障注入，不启动设备或写正式报告。"""
from copy import deepcopy
import gzip
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from uuid import UUID

import r22_network as report


def transcript(name, rows):
    """构造单测试完整输出。测试编号和类名同时写入起点及终点。"""
    owner, method = report.METHOD[name].split("#")
    fields = ["INSTRUMENTATION_STATUS: " + item for item in (
        "class=" + owner, "test=" + method, "current=1", "numtests=1", "id=AndroidJUnitRunner")]
    lines = [*fields, "INSTRUMENTATION_STATUS_CODE: 1"]
    for row in rows:
        lines += ["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"]
    lines += [*fields, "INSTRUMENTATION_STATUS_CODE: 0", "OK (1 test)", "INSTRUMENTATION_CODE: -1"]
    return ("\r\n".join(lines) + "\r\n").encode()


def fixture():
    """逐项硬编码预期结果，避免从被测工具生成正确答案。"""
    env = dict(kind="env", model="23113RKC6C", version="test", apkBytes=3, api=37,
               abi="arm64-v8a", density=560, heapLimit=536870912, refreshHz=120.)
    rows = {name: [env.copy()] for name in ("queued", "network", "ws", "triggers", "waits")}
    for name, groups, routes in (
            ("queued", "1231234", "notice0 broadcast0 http0 notice1 broadcast1 http1 timer"),
            ("triggers", "11234456", "mcp httpRun httpResponse timer notification1 notification2 broadcast battery")):
        for group, route in zip(groups, routes.split()):
            rows[name].append(dict(kind="trigger", task=str(UUID(int=int(group))), route=route, steps=1,
                                   path="RUST_VM" if route in ("mcp", "httpRun") else "JAVA_FALLBACK"))
    rows["queued"].append(dict(kind="queuedFinish", routes=7, mcpCancelled=6, mcpRejected=1,
                               alarmReschedules=1, handles=0))
    rows["triggers"].append(dict(kind="triggerFinish", routes=8, native=2, fallback=6,
                                 fixturesRemoved=6, alarmReschedules=1, handles=0))
    for path in ("JAVA", "RUST_VM"):
        alternate = "JAVA_FALLBACK" if path == "RUST_VM" else path
        for name, steps, calls, unknown, wait in (
                ("invalid", 3, 2, 0, 8), ("linked", 3, 2, 0, 9), ("broadcast", 3, 2, 0, 0),
                ("TIMEOUT", 2, 1, 0, 10**9), ("STOP", 1, 1, 1, 9), ("PAUSED_AUTO", 1, 1, 1, 10),
                ("PAUSED_TARGET", 1, 1, 1, 11)):
            rows["network"].append(dict(kind="networkAdapter", case=name, steps=steps, calls=calls,
                                        path=alternate if name == "linked" else path, stopped=bool(unknown),
                                        unknown=unknown, consumed=calls - unknown, waitNs=wait))
        for name, steps in (("TEXT", 5), ("BINARY", 5), ("TIMEOUT", 5), ("REJECT", 5),
                            ("STOP_CONNECT", 1), ("STOP_RECEIVE", 3)):
            rows["ws"].append(dict(kind="websocket", case=name, path=alternate, steps=steps, calls=int(steps == 5),
                                   stopped=steps < 5, sockets=0, listeners=1))
        rows["waits"].extend([
            dict(kind="wait", requestProtocol="R16", round=0, path=path, wallNs=100, steps=3,
                 sleepNs=50, copyStepNs=30, pixelCopyNs=25, network=True),
            dict(kind="network", requestProtocol="R16", round=0, path=path, wallNs=100, steps=1,
                 awaitNs=70, peerNs=60, requests=1, consumed=1)])
    rows["waits"].append(dict(kind="release", handles=0))
    return rows


class NetworkEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.rows = fixture()
        self.install = dict(model="23113RKC6C", serial="dae279cb", system="test", time="test", sha256={})
        for pkg, name in ((report.PKG, "app"), (report.PKG + ".test", "test")):
            blob = name.encode()
            (self.root / (name + ".apk")).write_bytes(blob)
            self.install["sha256"][pkg] = hashlib.sha256(blob).hexdigest()
        (self.root / "manifest.json").write_text(json.dumps(self.install), encoding="utf8")
        for name, rows in self.rows.items():
            (self.root / (name + ".log")).write_bytes(transcript(name, rows))

    def test_original_and_compressed_logs(self):
        result = report.analyze(self.root)
        self.assertTrue(result["apkFilesVerified"])
        samples = result["samples"]
        self.assertEqual(dict(calls=20, consumed=14, unknown=6, steps=28), samples["network"]["totals"])
        self.assertEqual(dict(JAVA=7, RUST_VM=6, JAVA_FALLBACK=1), samples["network"]["paths"])
        self.assertEqual(dict(JAVA=6, JAVA_FALLBACK=6), samples["ws"]["paths"])
        self.assertEqual((4, 6), (samples["queued"]["tasks"], samples["triggers"]["tasks"]))
        self.assertEqual(1, samples["waits"]["rounds"])
        for path in self.root.glob("*.log"):
            path.with_suffix(".log.gz").write_bytes(gzip.compress(path.read_bytes()))
            path.unlink()
        for path in self.root.glob("*.apk"):
            path.unlink()
        archived = report.analyze(self.root)
        self.assertFalse(archived["apkFilesVerified"])
        self.assertEqual(samples, archived["samples"])

    def test_file_identity_build_and_device(self):
        path = self.root / "ws.log"
        duplicate = self.root / "ws.log.gz"
        duplicate.write_bytes(gzip.compress(path.read_bytes()))
        with self.assertRaisesRegex(ValueError, "唯一"):
            report.analyze(self.root)
        path.unlink()
        duplicate.unlink()
        with self.assertRaisesRegex(ValueError, "唯一"):
            report.analyze(self.root)
        self.rows["ws"][0]["version"] = "foreign"
        path.write_bytes(transcript("ws", self.rows["ws"]))
        with self.assertRaisesRegex(ValueError, "版本"):
            report.analyze(self.root)
        self.rows["ws"][0]["version"] = "test"
        path.write_bytes(transcript("ws", self.rows["ws"]))
        (self.root / "test.apk").write_bytes(b"other")
        with self.assertRaisesRegex(ValueError, "摘要"):
            report.analyze(self.root)
        self.install["serial"] = "emulator-5554"
        (self.root / "manifest.json").write_text(json.dumps(self.install), encoding="utf8")
        with self.assertRaisesRegex(ValueError, "设备"):
            report.analyze(self.root)

    def test_no_partial_reordered_repeated_or_skipped_samples(self):
        for name, rows in self.rows.items():
            raw = transcript(name, rows)
            for broken in (raw[:-8], raw + raw, raw.replace(b"STATUS_CODE: 0", b"STATUS_CODE: -3"),
                           raw.replace(b"OK (1 test)", b"FAILURES!!!\nOK (1 test)"),
                           raw.replace(b"STATUS: test=", b"STATUS: test=wrong"),
                           raw.replace(b'"kind": "env"', b'"kind": "env", "kind": "env"'),
                           transcript(name, rows[:-1]), transcript(name, rows + [rows[-1]]),
                           transcript(name, [rows[0], rows[2], rows[1], *rows[3:]])):
                with self.subTest(name=name), self.assertRaises(ValueError):
                    report.verify(name, broken)

    def test_task_binding_routes_and_counters(self):
        for name, index, key, value in (
                ("queued", 1, "task", str(UUID(int=5))), ("queued", 7, "task", str(UUID(int=1))),
                ("queued", 1, "steps", True), ("queued", -1, "mcpCancelled", 5),
                ("queued", -1, "mcpRejected", 0), ("queued", -1, "alarmReschedules", 2),
                ("triggers", 1, "path", "JAVA_FALLBACK"), ("triggers", -1, "handles", 1),
                ("network", 9, "path", "RUST_VM"), ("network", 8, "path", "JAVA_FALLBACK"),
                ("network", 6, "consumed", 1), ("network", 5, "unknown", False),
                ("network", 5, "stopped", 1), ("network", 10, "waitNs", 1), ("network", 11, "waitNs", 0),
                ("network", 12, "waitNs", -1), ("network", 13, "waitNs", 1.0),
                ("ws", 7, "path", "RUST_VM"), ("ws", 8, "listeners", 2), ("ws", -1, "sockets", 1),
                ("ws", 5, "steps", 3), ("ws", 6, "calls", 1), ("ws", 3, "stopped", True),
                ("waits", 2, "requestProtocol", "old"), ("waits", 4, "path", "JAVA_FALLBACK"),
                ("waits", 2, "consumed", True), ("waits", -1, "handles", 1)):
            rows = deepcopy(self.rows[name])
            rows[index][key] = value
            with self.subTest(case=(name, index, key, value)), self.assertRaises(ValueError):
                report.verify(name, transcript(name, rows))


if __name__ == "__main__":
    unittest.main()
