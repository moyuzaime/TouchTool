"""S6 摘要只使用已经校验的矩阵结果。"""
import csv
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import r15_summary as summary


class SummaryTest(unittest.TestCase):
    def test_signed_deltas_zero_and_missing(self):
        row = summary.resources({"pssKiB": {"p50": 150}}, {"pssKiB": {"p50": -5}, "gc": {"p50": 0}})
        self.assertEqual(150, row["pssKiB_p50"])
        self.assertEqual(-5, row["windowDelta_pssKiB_p50"])
        self.assertEqual(0, row["delta_gc_p50"])
        self.assertIsNone(row["delta_alloc_p50"])

    def test_no_speedup_without_compatible_samples(self):
        good = dict(state="comparable", ns={"p50":{"reduction": -.25}}, opsPerSec={"p50":{"multiple": 2}})
        self.assertEqual(-25, summary.comparison(good)["ns_p50_reduction_pct"])
        self.assertEqual(2, summary.comparison(good)["opsPerSec_p50_x"])
        for invalid in (dict(good, state="resolved"), dict(good, mismatch=["tempTenthsC"])):
            self.assertIsNone(summary.comparison(invalid)["ns_p50_reduction_pct"])
            self.assertIsNone(summary.comparison(invalid)["opsPerSec_p50_x"])

    def test_stack_includes_preparation(self):
        metrics = {"startupNs": {"p50": 1000}, "toStackNs": {"p50": 3200000, "p95": 5300000}}
        row = summary.timings(dict(metrics=metrics, passed=100, total=100, warmupErrors=[]))
        self.assertEqual(.001, row["startup_p50_ms"])
        self.assertEqual(3.2, row["p50_toStack_ms"])
        self.assertEqual(5.3, row["p95_toStack_ms"])
        self.assertIsNone(row["p99_toStack_ms"])

    def test_paths_and_diagnostics(self):
        group = dict(passed=1, total=2)
        paths = {"failed":1, "java-direct":1}
        with self.assertRaises(ValueError):
            summary.engine({"rust":2}, {}, group)
        row = summary.engine(paths, {"jniCalls":{"p50":0}}, group)
        self.assertEqual(1, row["failed_samples"])
        self.assertEqual(0, row["jniCalls_p50"])
        self.assertIsNone(row["jniUpperPct_p95"])

    def test_selected_batch_only(self):
        def fixture(path):
            self.assertIn("0", path.parts)
            if path.name == "windows.json":
                motion = dict(count=12, p50=8000000, p95=12000000, p99=16000000, repeatedVsync=0)
                for limit in ("framePeriod", "8.3ms", "12ms", "16.7ms"):
                    motion[limit] = {"ratio": .25}
                return {"T09/100":dict(samples=1, frames={k:motion for k in summary.r15.MOTIONS})}
            if path.name == "comparison.json":
                return {pair:{k:dict(state="resolved") for k in summary.CASES} for pair in summary.PAIRS}
            groups = {k:dict(complete=True, total=1, passed=1, warmupErrors=[], metrics={},
                             suite="runtime" if k.startswith("T01") else "blueprint") for k in summary.CASES}
            return dict(groups=groups, incomplete=[], missing=["T12/28800"], paths={"T01/1000":{"java":1}},
                        diagnostics={"T01/1000":{"jniCalls":{"p50":0}}})

        with tempfile.TemporaryDirectory() as d, patch.object(summary, "read", side_effect=fixture), \
                patch.object(summary, "CASES", ("T01/1000", "T09/100")):
            out = Path(d)
            summary.export(Path("matrix"), out, [0])
            with (out / "frames.csv").open(encoding="utf8", newline="") as fp:
                rows = list(csv.DictReader(fp))
            self.assertEqual(15, len(rows))
            self.assertEqual("", rows[0]["repeatedVsync"])
            self.assertEqual("0", rows[-1]["repeatedVsync"])
            self.assertEqual(25, float(rows[0]["over_12ms_pct"]))
            self.assertEqual(12, float(rows[0]["p95_ms"]))
