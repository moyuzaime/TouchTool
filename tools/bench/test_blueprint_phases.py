"""独立复核分段诊断的缺样、错序、重复、路径和资源差值。"""
import json
from pathlib import Path
import tempfile
import unittest

import blueprint_phases as phases


class PhaseReportTest(unittest.TestCase):
    @staticmethod
    def row(dense, index):
        """构造有可核验间隔的离线样本，不运行应用或连接设备。"""
        row = dict(kind="blueprintPhases", case="T10" if dense else "T09", n=1000,
                   group="C", canvas=True, rustEnabled=False, round=index, rounds=1,
                   cards=1000 + int(dense), actual=64 if dense else 4,
                   expected=64 if dense else 4, lines=64 if dense else 3, ns=100)
        if dense:
            stamps = [10_000_000 + 8_333_333 * i for i in range(13)]
            row.update(coverage="R7i", panStartHz=120, panEndHz=120, panFramesNs=[8_333_333] * 12,
                       vsync=stamps, lostMetrics=0,
                       frameMetrics=[[s, s, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11] for s in stamps])
        else:
            row.update(readNs=10, parseNs=80, sceneNs=5, memory=[
                dict(phase=name, atNs=100 * i, probeNs=3, alloc=10 * i, afterAlloc=10 * i + 2,
                     javaBytes=100 - i, nativeBytes=9, pssKiB=100 - i, graphicsKiB=2,
                     gc=0, gcMs=0, blockingGcMs=0) for i, name in enumerate(phases.POINTS)])
        return row

    def report(self, sample, finished=True):
        """固定保留一次预热和一次正式采样。"""
        env = dict(kind="env", group="C", canvas=True, rustEnabled=False,
                   model="23113RKC6C", refreshHz=120)
        rows = [env, self.row(sample["case"] == "T10", -1), sample]
        if "preferredTimeline" in sample:
            rows[1]["preferredTimeline"] = self.timeline(rows[1])
        with tempfile.TemporaryDirectory() as temp:
            log = Path(temp) / "probe.log"
            lines = ["INSTRUMENTATION_STATUS: r0=" + json.dumps(r) for r in rows]
            if finished:
                lines.extend(["OK (1 test)", "INSTRUMENTATION_CODE: -1"])
            log.write_text("\n".join(lines), encoding="utf-8")
            return phases.analyze(log)

    @staticmethod
    def timeline(row):
        """时间线预算与窗口截止字段使用不同值。"""
        return [[t, i, t + 20, t + 30] for i, t in enumerate(row["vsync"])]

    def test_preferred_does_not_fill_missing_metrics(self):
        row = self.row(True, 0)
        row["preferredTimeline"] = self.timeline(row)
        row["frameMetrics"][0][-1] = -1
        report = self.report(row)
        self.assertFalse(report["complete"])
        self.assertEqual(11, report["metricsNs"]["deadline"]["count"])
        self.assertEqual(12, report["preferredNs"]["budget"]["count"])
        self.assertEqual(20, report["preferredNs"]["budget"]["p50"])

    def test_malformed_preferred_including_tail(self):
        row = self.row(True, 0)
        for k, value in enumerate((1, 11, 0, 1)):
            row["preferredTimeline"] = self.timeline(row)
            row["preferredTimeline"][-1][k] = value
            with self.assertRaises(ValueError):
                self.report(row)
        row["preferredTimeline"].pop()
        with self.assertRaises(ValueError):
            self.report(row)

    def test_signed_memory_excludes_previous_probe_allocations(self):
        sample = self.row(False, 0)
        results = self.report(sample)["phases"]
        self.assertEqual(-1, results["parse"]["pssKiB"]["p50"])
        self.assertEqual(8, results["scene"]["alloc"]["p50"])
        self.assertEqual(97, results["idle"]["spanNs"]["p50"])
        sample["memory"][1]["afterAlloc"] = 1000
        with self.assertRaises(ValueError):
            self.report(sample)

    def test_missing_memory_sample_or_exit(self):
        sample = self.row(False, 0)
        with self.assertRaises(ValueError):
            self.report(sample, finished=False)
        sample["memory"].pop(2)
        with self.assertRaises(ValueError):
            self.report(sample)

    def test_only_timestamp_matches_contribute(self):
        sample = self.row(True, 0)
        sample["frameMetrics"].reverse()
        report = self.report(sample)
        self.assertTrue(report["complete"])
        self.assertEqual(12, report["metricsNs"]["draw"]["count"])
        sample["frameMetrics"].pop(2)
        report = self.report(sample)
        self.assertFalse(report["complete"])
        self.assertEqual(11, report["metricsNs"]["gpu"]["count"])
        self.assertEqual([10], report["alignment"][1]["missing"])

    def test_drop_and_unavailable_counters(self):
        sample = self.row(True, 0)
        sample["lostMetrics"] = 1
        self.assertFalse(self.report(sample)["complete"])
        sample["lostMetrics"] = 0
        sample["frameMetrics"][0][10] = -1
        self.assertFalse(self.report(sample)["complete"])

    def test_same_vsync_conflicting_deadlines_preserve_every_callback(self):
        sample = self.row(True, 0)
        # K70 的每个时间戳都收到两条记录，仅截止时间不同。
        sample["frameMetrics"] = [record for values in sample["frameMetrics"]
                                  for record in (values, values[:-1] + [values[-1] + 8_316_000])]
        report = self.report(sample)
        self.assertFalse(report["complete"])
        summary = report["alignment"][1]
        self.assertEqual(26, summary["received"])
        self.assertEqual(24, summary["matchedCallbacks"])
        self.assertEqual([24, 25], summary["tailRows"])
        self.assertEqual(13, len(summary["repeated"]))
        self.assertEqual({"deadline": [11, 8_316_011]}, summary["repeated"][0]["conflicts"])
        self.assertEqual(12, report["metricsNs"]["draw"]["count"])
        self.assertEqual(0, report["metricsNs"]["deadline"]["count"])
        self.assertEqual(24, report["callbackMetricsNs"]["deadline"]["count"])

    def test_repeated_identical_conflicting_and_extra_records(self):
        sample = self.row(True, 0)
        a, b, c = [values.copy() for values in sample["frameMetrics"][:3]]
        b[6] = 777
        c[0] -= 1
        sample["frameMetrics"].extend([a, b, c])
        report = self.report(sample)
        self.assertFalse(report["complete"])
        summary = report["alignment"][1]
        self.assertEqual([15], summary["extraRows"])
        self.assertEqual({}, summary["repeated"][0]["conflicts"])
        self.assertEqual({"draw": [5, 777]}, summary["repeated"][1]["conflicts"])
        self.assertEqual(11, report["metricsNs"]["draw"]["count"])
        self.assertEqual(14, report["callbackMetricsNs"]["draw"]["count"])
        self.assertEqual(777, report["callbackMetricsNs"]["draw"]["max"])

    def test_reject_malformed_records_or_mixed_group(self):
        sample = self.row(True, 0)
        for edit in (dict(group="E"), dict(panStartHz=60), dict(rounds=2), dict(cards=1000),
                     dict(frameMetrics=sample["frameMetrics"] * 5), dict(panFramesNs=[1] * 12),
                     dict(frameMetrics=[[0] * 13]), dict(frameMetrics=[sample["frameMetrics"][0][:-1]])):
            with self.assertRaises(ValueError):
                self.report(dict(sample, **edit))


if __name__ == "__main__":
    unittest.main()
