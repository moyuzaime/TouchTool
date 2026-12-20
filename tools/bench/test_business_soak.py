"""离线构造分钟记录验证 S7 协议，不操作 adb。"""
import argparse
import gzip
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import business_soak as bs


def fixture(root, smoke=True):
    root.mkdir(parents=True, exist_ok=True)
    meta = dict(bs.config(smoke), serial="device", apk=dict(zip(bs.PACKAGES, ("a"*64, "b"*64))),
                model="test", system="build", api=37, started="t0", finished="t1", hostSeconds=30000)
    env = dict(kind="env", model="test", api=37, abi="arm64-v8a", density=560, heapLimit=1024)
    rows = []
    for kind, sec in bs.schedule(meta["duration"], meta["restartSeconds"]):
        gauges = {key:1 for key in bs.GAUGES}
        counters = {key:sec for key in bs.COUNTERS}
        res = dict(gauges, **counters, errors=0, elapsedMs=1000000+sec*1000)
        final = kind == "finish"
        if final:
            res.update(handles=0, activeRuns=0, cacheBytes=0)
        row = dict(kind=kind, targetSec=sec, elapsedMs=sec*1000, pid=100,
                   running=kind not in ("stop","finish"), overlay=not final, displayId=-1 if final else 2,
                   overlayType="applicationPanel", cycles=sec//60, pending=0, lost=0, issues=0, resources=res)
        if kind == "start":
            row.update(fixture=bs.FIXTURE)
        if kind == "minute":
            row.update({k:1 for k in bs.CHECKS})
            row.update(pageChecks=2, logs=2, simulated=0, cycleMs=[sec],
                       paths={"visionPath=java":1,"dataPath=rust":1,"visionFallback=":1,"dataFallback=":1})
        if kind in ("stop","restart"):
            row.update(restartNo=sec//meta["restartSeconds"], verified=True)
        rows.append(row)
    data = b"".join((json.dumps(r)+"\n").encode() for r in [env, *rows])
    (root / "business.jsonl.gz").write_bytes(gzip.compress(data))
    bs.r0.write_json(root / "env.json", dict(meta, sha256=bs.sha(data)))
    return meta, rows


class BusinessTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.meta, self.rows = fixture(self.root)

    def test_offline_formal_eight_hours(self):
        fixture(self.root / "smoke")
        fixture(self.root, False)
        summary, minutes, events = bs.load(self.root, False)
        self.assertEqual((480, 98, 48), (len(minutes), len(events), summary["restarts"]))
        self.assertEqual(8, len(summary["hours"]))
        self.assertEqual(3420, summary["hours"][0]["cycleMs"]["p95"])
        self.assertEqual(60, summary["hours"][0]["paths"]["dataPath=rust"])
        with patch.object(bs.subprocess, "Popen", side_effect=AssertionError()):
            bs.report(self.root, False)
        self.assertEqual(481, len((self.root/"minutes.csv").read_text("utf8").splitlines()))
        env = self.root / "smoke/env.json"
        meta = json.loads(env.read_text("utf8"))
        meta["apk"][bs.r0.PKG] = "c"*64
        bs.r0.write_json(env, meta)
        with self.assertRaisesRegex(ValueError,"构建"):
            bs.load(self.root, False)

    def test_cannot_relabel_smoke_or_modify_data(self):
        with self.assertRaises(ValueError):
            bs.load(self.root, False)
        (self.root/"business.jsonl.gz").write_bytes(gzip.compress(b"{}"))
        with self.assertRaisesRegex(ValueError, "摘要"):
            bs.load(self.root, True)

    def test_no_restart_over_interruption(self):
        with patch.object(bs,"identify",side_effect=AssertionError()):
            with self.assertRaises(ValueError):
                bs.collect(argparse.Namespace(out=self.root))

    def test_full_cycles_and_real_input(self):
        for key in (*bs.CHECKS,"simulated","logs","pending","issues","lost","cycles","elapsedMs",
                    "overlay","running","pid","cycleMs","paths"):
            with self.subTest(key=key), patch.dict(self.rows[1], {key:dict(
                    pending=-1, lost=1, issues=1, simulated=1, cycleMs=[], paths={}).get(key,0)}):
                with self.assertRaises(ValueError):
                    bs.validate(self.meta, self.rows)

    def test_restart_and_release(self):
        for index, change in ((2,dict(verified=False)), (3,dict(restartNo=2)),
                              (-1,dict(overlay=True)), (-1,dict(pending=1)), (-1,dict(elapsedMs=160001))):
            with patch.dict(self.rows[index], change), self.assertRaises(ValueError):
                bs.validate(self.meta, self.rows)
        for k in ("handles","activeRuns","cacheBytes"):
            with patch.dict(self.rows[-1]["resources"], {k:1}), self.assertRaises(ValueError):
                bs.validate(self.meta, self.rows)
        for i in range(len(self.rows)):
            with self.assertRaises(ValueError):
                bs.validate(self.meta, self.rows[:i]+self.rows[i+1:])
