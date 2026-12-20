"""密集蓝图对照不能混用缺帧、低刷新率或错误策略的轮次。"""
import json
import tempfile
import unittest
from pathlib import Path

import dense_frames


class DenseFramesTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.log = Path(folder.name) / "test.log"
        env = dict(kind="env", group="C", refreshHz=120)
        self.rows = [env]
        for n in (1000, 5000, 10000):
            for i in range(-1, 10):
                item = dict(n=n, case="T10", round=i, group="C", canvas=True, rustEnabled=False,
                            coverage="R7i", actual=64, expected=64, ns=1)
                for motion in ("pan", "drag", "zoom"):
                    item[motion+"StartHz"] = item[motion+"EndHz"] = 120
                    item[motion+"FramesNs"] = [20000000 if i < 0 else 8333333] * 12
                self.rows.append(item)

    def analyze(self):
        text = "".join("INSTRUMENTATION_STATUS: r0="+json.dumps(row)+"\n" for row in self.rows)
        self.log.write_text(text+"OK (1 test)\nINSTRUMENTATION_CODE: -1\n", encoding="utf8")
        return dense_frames.analyze(self.log)

    def test_excludes_warmup(self):
        for metrics in self.analyze()["groups"].values():
            self.assertEqual(120, metrics["pan"]["count"])
            self.assertEqual(8333333, metrics["pan"]["p95"])

    def test_requires_active_layer(self):
        for row in self.rows[1:]:
            row.update(coverage="R7m", focusLayer=True, focusAnimation=True, focusPixels=613872)
        self.assertEqual("R7m", self.analyze()["mode"])
        self.rows[2]["focusLayer"] = False
        with self.assertRaises(ValueError):
            self.analyze()

    def test_validates_occlusion(self):
        for row in self.rows[1:]:
            row.update(coverage="R7n", maskFrames=10, linksTested=25, linksSkipped=0)
        self.assertEqual("R7n", self.analyze()["mode"])
        self.rows[2]["linksSkipped"] = 26
        with self.assertRaises(ValueError):
            self.analyze()

    def test_rejects_invalid_samples(self):
        original = self.rows[-1]
        for change in (dict(panStartHz=60), dict(dragFramesNs=[1]*11), dict(zoomFramesNs=[0]*12),
                       dict(coverage="R7j"), dict(actual=60), dict(round=8), dict(error="failed")):
            self.rows[-1] = dict(original, **change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.analyze()
        self.rows.pop()
        with self.assertRaises(ValueError):
            self.analyze()
