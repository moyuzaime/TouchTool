"""R23 五组离线回放与异常证据验证，全程不访问设备。"""
from contextlib import redirect_stdout
from datetime import datetime, timedelta
import io
import json
from pathlib import Path
import shutil
import tempfile
import unittest

import r23_matrix_check as m
from test_r23_pair import junit


class MatrixTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        data = m.collect(m.HISTORY, m.metadata(m.HISTORY, True), None)
        with redirect_stdout(io.StringIO()):
            m.summarize(data, m.PAIRS)
        cls.legacy = data

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def test_legacy(self):
        """复核原始数据和已公布结果，不用派生汇总作输入。"""
        self.assertEqual(dict(comparable=392, resolved=16, incompatible=12), self.legacy["states"])
        self.assertEqual(m.STEPS, tuple(self.legacy["samples"]))
        for name, sample in self.legacy["samples"].items():
            self.assertEqual(42, len(sample["groups"]))
            self.assertEqual(680 if name[1] == "A" else 720, sum(r["passed"] for r in sample["groups"].values()))
            if name[1] in "CDE":
                self.assertEqual({"java-direct": 10}, sample["paths"]["T03/100000"])
        for item in self.legacy["excluded"]:
            if item["state"] == "incompatible":
                self.assertEqual("0A-E", item["pair"])
                self.assertIn("tempTenthsC", item["mismatch"])
        for item in self.legacy["repeatedOver5Pct"]:
            self.assertTrue(all(v > .05 for v in item["increased"]))
        json.dumps(self.legacy, allow_nan=False)

    def test_actual_requires_receipt_and_boundaries(self):
        """用真实历史 A 和模拟回执检查新五组首组可离线分段验收。"""
        manifest = m.read(m.HISTORY / "manifest.json")
        manifest["apk"]["candidate"] = ["a" * 64, "b" * 64]
        m.r0.write_json(self.root / "manifest.json", manifest)
        path = self.root / "frozen.json"
        m.r0.write_json(path, dict(commit="c" * 40, sha256=dict(zip(m.PACKAGES.values(),
                                                                    manifest["apk"]["candidate"]))))
        info = m.metadata(self.root, False, frozen=path)
        folder = self.root / "0/A"
        shutil.copytree(m.HISTORY / "0/A", folder)
        with self.assertRaises(FileNotFoundError):
            m.collect(self.root, info, self.root, "0A")
        for suite in m.matrix.SUITES:
            count = len(m.r0.read_suite(folder, suite)[1]) + 1
            (folder / (suite + ".log")).write_bytes(junit(suite, count))
        for label, suite, stamp in (("start", "runtime", "started"), ("end", "blueprint", "finished")):
            at = m.read(folder / (suite + "-env.json"))[stamp]
            doc = dict(serial=m.DEVICE[0], time=at, battery=["temperature: 261"],
                       frequency="/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq\nmissing")
            m.r0.write_json(self.root / f"0A-{label}.json", doc)
        data = m.collect(self.root, info, self.root, "0A")
        self.assertIsNone(data["samples"]["0A"]["boundary"]["start"]["kHz"]["policy0"])
        doc["time"] = (datetime.fromisoformat(doc["time"]) - timedelta(seconds=3)).isoformat()
        m.r0.write_json(self.root / "0A-end.json", doc)
        with self.assertRaisesRegex(ValueError, "边界顺序"):
            m.collect(self.root, info, self.root, "0A")

    def test_frequency(self):
        file = self.root / "x.json"
        source = dict(serial=m.DEVICE[0], time="2026-12-20T08:10:00+08:00", battery=["temperature: 270"])
        line = "/sys/devices/system/cpu/cpufreq/policy3/scaling_cur_freq\n900000\n"
        m.r0.write_json(file, dict(source, frequency=line))
        self.assertEqual({"policy3": 900000}, m.boundary(file)["kHz"])
        for malformed in ("", line + line, line.replace("900000", "-1")):
            m.r0.write_json(file, dict(source, frequency=malformed))
            with self.assertRaises(ValueError):
                m.boundary(file)

    def test_repeated(self):
        def comparison(reduction):
            return dict(state="comparable", ns=dict(p50=dict(reduction=reduction)))
        comparisons = {k: {case: comparison(-.06) for case in m.CASES} for k in ("0", "1")}
        excluded, borderline, absent = m.CASES[:3]
        comparisons["0"][excluded]["state"] = "incompatible"
        comparisons["1"][borderline] = comparison(-.05)
        comparisons["0"][absent] = {"state": "resolved"}
        self.assertEqual(list(m.CASES[3:]), [r["case"] for r in m.repeated(comparisons, ("",))])

    def test_cross_experiment(self):
        """同包、同环境也不能复用相同数据或重叠采集。"""
        data = self.legacy
        manifest = dict(apk=dict(candidate=m.matrix.hashes(data["manifest"], "E")))
        fact = data["samples"]["0E"]["env"]["runtime"]
        sample = {"env": {"runtime": fact.copy()}}
        other = dict(manifest=manifest, samples={"0candidate": sample})
        with self.assertRaisesRegex(ValueError, "重复"):
            m.isolate(data, other)
        sample["env"]["runtime"]["sha256"] = "9" * 64
        with self.assertRaisesRegex(ValueError, "重叠"):
            m.isolate(data, other)
        sample["env"]["runtime"].update(started="2026-12-21T08:00:00+0800", finished="2026-12-21T08:00:45+0800")
        m.isolate(data, other)
        sample["env"]["runtime"]["refreshHz"] = 60
        with self.assertRaisesRegex(ValueError, "环境"):
            m.isolate(data, other)


if __name__ == "__main__":
    unittest.main()
