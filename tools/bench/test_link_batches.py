"""合批只读分析的边界与历史样本。"""
import gzip
import json
from pathlib import Path
import tempfile
import unittest

import link_batches as batches
import test_blueprint_phases as fixtures


class LinkBatchTest(unittest.TestCase):
    @staticmethod
    def row(limit=8, index=0):
        """固定两只颜色桶，含 63 条与 1 条同色线。只在每轮首帧准备遮挡。"""
        row = fixtures.PhaseReportTest.row(True, index)
        row.update(coverage="R7j", linkBatch=limit, rounds=3, linkRecordings=[
            [t, 1, 64, 64, 0, 2, 9 if limit else 2, 300, 200, int(i == 0), 40 if not i else 0, 100]
            for i, t in enumerate(row["vsync"][:-1])])
        return row

    @staticmethod
    def pixels(changed=0):
        """两个位置的候选与原版均有稳定复测。"""
        return dict(kind="linkPixels", n=1000, cards=1001, actual=64, lines=64, group="C",
                    canvas=True, rustEnabled=False, comparisons=[
                        dict(width=100, height=100, repeatOriginal=0, repeatSplit=0, changed=i,
                             originalLines=64, splitLines=64, originalCalls=2, splitCalls=9)
                        for i in (0, changed)])

    @staticmethod
    def report(rows, failure=False, cut=False):
        """生成和仪器日志同结构的离线输入。"""
        env = dict(kind="env", model="23113RKC6C", group="C", refreshHz=120, version="test",
                   canvas=True, rustEnabled=False)
        labels = ["INSTRUMENTATION_STATUS: class=top.bogey.touch_tool.ui.blueprint.BlueprintBenchTest",
                  "INSTRUMENTATION_STATUS: test=blueprint"]
        lines = [*labels, "INSTRUMENTATION_STATUS_CODE: 1"]
        for row in [env, *rows]:
            lines.extend((batches.PREFIX + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"))
        lines.extend([*labels, "INSTRUMENTATION_STATUS_CODE: " + ("-2" if failure else "0"),
                      "Tests run: 1,  Failures: 1" if failure else "OK (1 test)", "INSTRUMENTATION_CODE: -1"])
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "test.log.gz"
            if cut:
                del lines[4]
            path.write_bytes(gzip.compress("\n".join(lines).encode()))
            return batches.analyze(path)

    def test_legacy(self):
        for folder, slow in (("blueprint", 8), ("timeline1", 11)):
            path = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16" / folder / "t10-1000.log.gz"
            report = batches.analyze(path)
            self.assertEqual(slow, report["intervals"]["12ms"]["count"])
            self.assertEqual({"deadline": 39}, report["conflicts"])
            self.assertFalse(report["windowComplete"])
            self.assertNotIn("limit", report)

    def test_rejects_incomplete_or_mistimed_recordings(self):
        for field, value in ((0, 1), (1, 0), (2, 1), (3, -1), (4, 1), (5, 1), (6, 7), (6, 10), (9, 0), (11, True)):
            row = self.row()
            row["linkRecordings"][0][field] = value
            with self.assertRaises(ValueError):
                batches.recordings(row)
        for key in ("vsync", "linkRecordings"):
            row = self.row()
            row[key].pop()
            with self.assertRaises(ValueError):
                batches.recordings(row)

    def test_mixed_limit_and_unmodified_baseline(self):
        rows = [self.row(0, i) for i in range(-1, 3)]
        self.assertEqual(2, self.report(rows)["recordedOnce"]["drawPaths"]["p50"])
        rows[-1]["linkRecordings"][0][6] = 9
        with self.assertRaises(ValueError):
            self.report(rows)
        rows[-1] = self.row(8, 2)
        with self.assertRaises(ValueError):
            self.report(rows)

    def test_zero_and_multiple_recordings_are_separate(self):
        rows = [self.row(8, i) for i in range(-1, 3)]
        slots = rows[-1]["linkRecordings"]
        slots[0][1:] = [0] * 11
        slots[1][1:] = [2 * value for value in slots[1][1:]]
        report = self.report(rows)
        self.assertEqual({0: 1, 1: 34, 2: 1}, report["recordingCounts"])
        self.assertFalse(report["recordingsComplete"])
        self.assertEqual(2, report["coverageWhenPrepared"]["count"])
        self.assertEqual(34, report["recordedOnce"]["drawPaths"]["count"])

    def test_rejects_duplicate_or_changed_abba_work(self):
        reports = []
        for j, limit in enumerate((0, 8, 8, 0)):
            rows = [self.row(limit, i) for i in range(-1, 3)]
            rows[1]["ns"] += j
            reports.append(self.report(rows))
        self.assertEqual([2, 9, 9, 2], [r["linkP95"]["drawPaths"] for r in batches.abba(reports)])
        for key, value in (("limit", 8), ("sha256", reports[0]["sha256"]), ("n", 5000),
                           ("workSha256", "other"), ("recordingsComplete", False)):
            with self.assertRaises(ValueError):
                batches.abba([*reports[:3], {**reports[-1], key: value}])

    def test_missing_window_does_not_invent_or_remove_gesture_frames(self):
        reports = []
        for j, limit in enumerate((0, 8, 8, 0)):
            rows = [self.row(limit, i) for i in range(-1, 3)]
            rows[1]["ns"] += j
            if j == 2:
                rows[-1]["frameMetrics"].pop(10)
            reports.append(self.report(rows))
        result = batches.abba(reports)
        self.assertEqual(36, result[2]["intervals"])
        self.assertEqual(35, result[2]["matchedCounts"]["command"])
        self.assertIsNone(result[2]["windowP95Ns"])
        self.assertEqual(7, result[0]["windowP95Ns"]["command"])

    def test_pixel_difference_and_unstable_results_do_not_pass(self):
        self.assertTrue(self.report([self.pixels()])["exact"])
        self.assertFalse(self.report([self.pixels(1)], failure=True)["exact"])
        for field, value in (("repeatSplit", 1), ("repeatOriginal", 1), ("splitCalls", 2), ("splitLines", 63)):
            row = self.pixels()
            row["comparisons"][0][field] = value
            self.assertFalse(self.report([row], failure=True)["exact"])
        for row, failure, cut in ((self.pixels(1), False, False), (self.pixels(), True, False),
                                  (self.pixels(), False, True), (self.pixels(10001), True, False)):
            with self.assertRaises(ValueError):
                self.report([row], failure, cut)


if __name__ == "__main__":
    unittest.main()
