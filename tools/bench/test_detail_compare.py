"""复核 R14 冻结样本，给 R22 时序、读回和同包校验注入定向错误。"""
import contextlib
import gzip
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import detail_compare as compare
import r0


ARCHIVE = r0.ROOT / "docs/reports/performance/R14/detail"


def read(path):
    """只读冻结归档，故障注入一律写在测试临时目录。"""
    return list(map(json.loads, gzip.decompress((path / "detail.jsonl.gz").read_bytes()).splitlines()))


class DetailCompareTest(unittest.TestCase):
    def test_original_reports(self):
        """四组历史报告必须可按原始口径无损复算。"""
        with contextlib.redirect_stdout(io.StringIO()), patch.object(r0, "write_json"):
            for run in ("initial", "repeat"):
                for engine in ("java", "rust"):
                    folder = ARCHIVE / run / engine
                    old = json.loads((folder / "summary.json").read_text("utf8"))
                    actual = compare.analyze(folder, 30, engine == "rust", 180 if run == "repeat" else None)
                    self.assertEqual(old, actual)
                    with self.assertRaises(ValueError):
                        compare.analyze(folder, 30, require_r22=True)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)

    def samples(self, edit=lambda rows, env: None):
        """取一轮正式样本作为布局夹具，额外注入排空和读回时长。"""
        for process in ("0", "1"):
            root = self.folder / process
            root.mkdir(exist_ok=True)
            old = read(ARCHIVE / "initial/java" / process)
            rows = [r for r in old if r.get("probe") or r.get("round", -1) <= 0]
            for r in rows[1:]:
                r.update(pending=0, pendingBytes=0, writeErrors=0, lost=0)
                if r["kind"] == "detail":
                    r.update(timing=2, committedNs=r["returnNs"] + 1000,
                             readableNs=r["returnNs"] + 3000, readCheckNs=1500)
            env = dict(serial="fixture", model=rows[0]["model"],
                       apk={r0.PKG: "0" * 64, r0.PKG + ".test": "1" * 64})
            if process == "1":
                edit(rows, env)
            data = "\n".join(map(json.dumps, rows)).encode()
            env["sha256"] = hashlib.sha256(data).hexdigest()
            (root / "detail.jsonl").write_bytes(data)
            r0.write_json(root / "detail-env.json", env)
        with contextlib.redirect_stdout(io.StringIO()):
            return compare.analyze(self.folder, 1, require_r22=True)

    def test_unknown_allocation_bounds(self):
        def bounds(*values):
            return compare._allocation_bounds([{"alloc": x} for x in values])

        self.assertEqual(dict(unknown=0, lower=2, upper=2), bounds(3, 2, 1, 5))
        self.assertEqual(dict(unknown=1, lower=2, upper=3), bounds(3, 2, 0, 5))
        self.assertEqual(dict(unknown=2, lower=0, upper=4), bounds(3, 4, 0, 0))
        self.assertEqual(dict(unknown=2, lower=0, upper=None), bounds(0, 0, 3))
        # 点估计降幅 40%，若关闭状态的未知量偏大，原附加量最低仅 8000，保守降幅只有 25%。
        rows = dict(oldOn=[11000] * 3, oldOff=[0, 1000, 3000], fastOn=[7000] * 3, fastOff=[1000] * 3)
        stats = {m: dict(allocationP50=bounds(*v)) for m, v in rows.items()}
        interval = compare._allocation_target(stats)
        self.assertEqual(25, interval["minReductionPct"])
        self.assertFalse(interval["target"])
        stats["fastOn"]["allocationP50"] = bounds(6600, 6600, 6600)
        self.assertTrue(compare._allocation_target(stats)["target"])
        stats["fastOn"]["allocationP50"] = bounds(6600, 0, 0)
        self.assertFalse(compare._allocation_target(stats)["target"])

    def test_timed(self):
        for group in self.samples().values():
            self.assertFalse(group["overheadTarget"])
            self.assertEqual(2, group["timing"])
            for stats in group["stats"].values():
                self.assertEqual(1000, stats["afterReturnNs"]["p95"])
                self.assertEqual(1500, stats["readCheckNs"]["p95"])

    def test_timing_and_loss(self):
        for field, value in (("timing", 1), ("pending", 1), ("pendingBytes", 1), ("lost", 1),
                             ("writeErrors", 1), ("committedNs", 1), ("readCheckNs", 2001),
                             ("returnNs", True), ("queuePeak", 65), ("bytesPeak", 262145),
                             ("engine", "RUST_VM"), ("round", 2), ("probe", 0)):
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.samples(lambda rows, env: rows[1].update({field: value}))

    def test_mixed_incomplete_and_fixture(self):
        for edit in (lambda rows, env: rows.pop(1),
                     lambda rows, env: rows[-1].update(pending=1),
                     lambda rows, env: rows[-2].update(total=2),
                     lambda rows, env: rows[-5].update(live=False),
                     lambda rows, env: rows[2].update(pid=1),
                     lambda rows, env: env.update(serial="another"),
                     lambda rows, env: env["apk"].update({r0.PKG: "3" * 64}),
                     lambda rows, env: env.pop("apk")):
            with self.subTest(edit=edit), self.assertRaises(ValueError):
                self.samples(edit)
