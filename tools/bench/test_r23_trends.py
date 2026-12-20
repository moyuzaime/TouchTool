"""R23 趋势复核的只读性、完整性和预算边界。仅使用本地样本与临时目录。"""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import r0
import r23
import r23_trends as trend


def encode(rows):
    return b"".join(json.dumps(row).encode() + b"\n" for row in rows)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def fixture(root):
    """用 R0 冻结记录在临时目录构造协议 2，走实际 r23.check，不连接设备。"""
    _, rows = r0.read_suite(trend.R0, "soak")
    folder = root / "data/soak"
    folder.mkdir(parents=True)
    env = dict(kind="env", api=37, abi="arm64-v8a", density=560, heapLimit=512 << 20, model=r23.MODEL)
    run, pid = "a" * 32, 125
    rows = [env, *rows, dict(kind="r23End", suite="soak", phase="soak")]
    for i, row in enumerate(rows):
        row.update(r23Run=run, r23Pid=pid, r23Index=i, r23Time=100 + row.get("durationMs", 0 if not i else 28801000))
    journal, data = encode(rows), encode(rows[:-1])
    (root / "device.jsonl").write_bytes(journal)
    (folder / "soak.jsonl").write_bytes(data)
    owner = "top.bogey.touch_tool.perf.EnduranceTest"
    identity = "".join("INSTRUMENTATION_STATUS: " + item + "\n" for item in (
        "class=" + owner, "test=continuous", "current=1", "numtests=1", "id=AndroidJUnitRunner"))
    receipt = (identity + "INSTRUMENTATION_STATUS_CODE: 1\n" + "INSTRUMENTATION_STATUS_CODE: 2\n" * (len(rows)-1)
               + identity + "INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n").encode()
    (folder / "soak.log").write_bytes(receipt)
    flags = ["-e", "suite", "soak", "-e", "class", owner, "-e", "rounds", "1", "-e", "seconds", "28800"]
    meta = dict(flags=flags, serial=r23.SERIAL, model=r23.MODEL, sha256=digest(data), finished="2026-12-20T08:00:01Z",
                apk={r0.PKG: "b" * 64, r0.PKG + ".test": "c" * 64})
    r0.write_json(folder / "soak-env.json", meta)
    status = dict(meta, phase="soak", smoke=False, protocol=2, state="verified", exitCode=0, adbExit=0,
                  started="2026-12-20T00:00:00Z", devicePid=pid, run=run, hostSeconds=28801, lastIndex=len(rows)-2,
                  flags=[*flags, "-e", "r23Run", run, "-e", "listener", r23.LISTENER],
                  receiptSha256=digest(receipt), deviceSha256=digest(journal))
    r0.write_json(root / "status.json", status)
    return status, rows


def snapshots(phase):
    """为非 T12 负载构造独立的资源序列，任务正确性另由对应的采集器验收。"""
    end = trend.DURATION[phase]
    if phase == "business":
        order = trend.business_soak.schedule(end, 600)
    else:
        kind = "soak" if phase in trend.ENGINE else phase
        order = [(kind, s) for s in range(60 if phase == "canvas7" else 0, end + 1, 60)]
        if phase in trend.ENGINE:
            order.append(("finish", end))
    data = []
    for kind, sec in order:
        res = dict.fromkeys(trend.engine_soak.COUNTERS + trend.NATIVE, 0)
        res.update(elapsedMs=sec*1000+100, threads=40, cpuMs=sec*2000, gc=sec, pssKiB=204800, javaBytes=7 << 20,
                   nativeBytes=12 << 20, jniNs=sec*100, currentUA=-1300, plugged=1, frequencyKHz=-1)
        row = dict(kind=kind, cycles=sec, runs=sec, targetSec=sec, elapsedMs=sec*1000, activeNs=sec*1000,
                   phase=phase, resources=res, released=sec // 60, live=1, records=sec, drainNs=sec,
                   highCount=1, highBytes=1024, children=0, waitNs=sec, pending=0, lost=0, errors=0)
        if phase == "logsoak":
            row.update(res, elapsedMs=sec*1000)
            del row["resources"]
        if kind == "minute":
            row["cycleMs"] = [1] * 60
        data.append(row)
    return data


class TrendTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.env = dict(kind="env", model=r23.MODEL, heapLimit=512 << 20, api=37, abi="arm64-v8a", density=560)

    def test_verified_t12_is_read_only(self):
        fixture(self.root)
        def files():
            return {p: (p.stat().st_mtime_ns, digest(p.read_bytes())) for p in self.root.rglob("*") if p.is_file()}
        original = files()
        with patch("subprocess.Popen", side_effect=AssertionError("不能访问设备")):
            report = trend.report([self.root], minutes=True)
        self.assertEqual(original, files())
        self.assertEqual(480, report["verifiedMinutes"])
        result = report["phases"][0]
        self.assertEqual([], result["failedBudgets"])
        self.assertEqual(480, len(result["intervals"]))
        self.assertEqual(8, len(result["hours"]))
        self.assertEqual(60, result["intervals"][0]["units"])
        self.assertEqual(185863, result["t12"]["current"]["peakKiB"])
        self.assertEqual(160846, result["t12"]["current"]["hour2TailKiB"])
        self.assertEqual(152819.5, result["t12"]["current"]["hour8TailKiB"])
        self.assertIsNone(result["t12"]["energyPassed"])
        self.assertIsNone(result["t12"]["temperaturePassed"])
        self.assertIsNone(report["powerConclusion"])
        self.assertNotIn("finish", result)
        self.assertIn("finishSnapshot", result["missingEvidence"])

    def test_tamper_and_unverified(self):
        status, _ = fixture(self.root)
        for change in (dict(state="failed"), dict(state="collecting"), dict(exitCode=2),
                       dict(deviceSha256="c" * 64), dict(phase="bad"), dict(lastIndex=1)):
            r0.write_json(self.root / "status.json", dict(status, **change))
            with self.subTest(change=change), self.assertRaises(ValueError):
                trend.report([self.root])
        with self.assertRaises(ValueError):
            trend.report([self.root, self.root])

    def test_t12_windows_and_bounds(self):
        _, rows = r0.read_suite(trend.R0, "soak")
        for r in rows:
            r["pssKiB"] = 150 * 1024
        for r in rows[451:481]:
            r["pssKiB"] += 16 * 1024
        self.assertEqual([], trend.review("soak", self.env, rows)["failedBudgets"])
        for r in rows[451:481]:
            r["pssKiB"] += 1
        rows[9].update(pssKiB=200*1024, javaBytes=500 << 20)
        result = trend.review("soak", self.env, rows)
        self.assertEqual({"pssGrowthKiB", "pssPeakKiB", "javaHeapPct"}, set(result["failedBudgets"]))

    def test_all_minute_shapes_and_hourly_rates(self):
        for phase in trend.DURATION:
            if phase == "soak":
                continue
            with self.subTest(phase=phase):
                rows = snapshots(phase)
                result = trend.review(phase, self.env, rows, minutes=True)
                self.assertEqual(trend.DURATION[phase] // 60, result["minutes"])
                self.assertEqual(60, result["hours"][0]["unitsPerMinute"])
                self.assertEqual(200, result["hours"][0]["cpuPct"]["median"])
                self.assertEqual(-1300, result["resources"]["currentUA"]["median"])
                self.assertIsNone(result["resources"]["frequencyKHz"])
                self.assertEqual([], result["failedBudgets"])
                self.assertEqual(0, result["trend"]["speedDropPct"])
                if phase == "canvas7":
                    self.assertEqual(29, result["hours"][0]["counterMinutes"])
                if phase == "business":
                    self.assertEqual(48, result["restarts"])
                    self.assertEqual(28800, result["businessCycleMs"]["count"])
                if phase in ("parallel", "display"):
                    self.assertEqual(10, result["budgets"]["jniActivePct"]["actual"])

    def test_resource_failures(self):
        rows = snapshots("parallel")
        rows[-1]["resources"]["nativeBytes"] += 8 * trend.MIB + 1
        rows[10]["resources"]["cacheBytes"] = 16 * trend.MIB + 1
        rows[-2]["activeNs"] -= 1
        report = trend.review("parallel", self.env, rows)
        self.assertEqual({"nativeRetainedBytes", "cacheBytes", "jniActivePct"}, set(report["failedBudgets"]))
        for index, key, value in ((-1, "handles", 1), (-1, "cacheBytes", 1), (3, "gc", 0), (6, "cpuMs", False),
                                  (1, "threads", -1), (2, "pssKiB", 0), (3, "rustLive", 8), (1, "errors", 1)):
            rows = snapshots("display")
            rows[index]["resources"][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                trend.review("display", self.env, rows)

    def test_preview_excludes_unpublished_suffix_and_rejects_stale(self):
        status, rows = fixture(self.root)
        stamp = datetime(2026, 12, 20, tzinfo=timezone.utc)
        now = stamp.timestamp()
        status.update(state="collecting", lastIndex=2, heartbeat=stamp.isoformat(), lastSample=stamp.isoformat())
        r0.write_json(self.root / "status.json", status)
        raw = self.root / "data/soak/soak.partial"
        raw.write_bytes(encode(rows[:4]) + b'{"unfinished":')
        report = trend.report([self.root], live=True, now=now)
        self.assertIsNone(report["verifiedMinutes"])
        self.assertEqual(1, report["phases"][0]["minutes"])
        self.assertNotIn("budgets", report["phases"][0])
        with self.assertRaises(ValueError):
            trend.report([self.root], live=True, now=now + 60)
        raw.write_bytes(encode(rows[:2]))
        with self.assertRaises(ValueError):
            trend.report([self.root], live=True, now=now)
        rows[2]["r23Pid"] += 1
        raw.write_bytes(encode(rows[:3]))
        with self.assertRaises(ValueError):
            trend.report([self.root], live=True, now=now)


if __name__ == "__main__":
    unittest.main()
