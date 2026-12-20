"""验证帧计划与快照分项的热执行样本、区段次序及资源计数。"""
import gzip
import json
from pathlib import Path
import tempfile
import unittest

import frame_plan


class FramePlanTest(unittest.TestCase):
    @staticmethod
    def rows(kind):
        samples = []
        for i, enabled in enumerate(frame_plan.SWITCHES):
            row = dict(kind=kind, block=i, order=frame_plan.ORDERS[i // 2], alloc=110 if enabled else 100,
                       runNs=[i + 1] * 100)
            if kind == "frameSnapshot":
                row.update(reuse=enabled, payload=48, scratchBytes=128 if enabled else 0)
            else:
                row.update(cache=enabled, hits=100 if enabled else 0, compiles=0 if enabled else 100,
                           coldPrepareNs=12, coldCompileNs=5, prepareNs=60, compileNs=0 if enabled else 1,
                           jniNs=3, jniCalls=5, bytes=20 if enabled else 40, cachedBytes=40 if enabled else 0,
                           before=dict(gc=0, gcMs=0, elapsedMs=1), after=dict(gc=1, gcMs=1, elapsedMs=3))
            samples.append(row)
        return samples

    def test_reverse_order_and_incomplete_run(self):
        rows = self.rows("framePlan") + self.rows("frameSnapshot")
        log = "".join("INSTRUMENTATION_STATUS: r0=" + json.dumps(row) + "\nINSTRUMENTATION_STATUS_CODE: 2\n"
                      for row in rows)
        log += "INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS_CODE: 0\n" * 2
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "frame.log.gz"
            path.write_bytes(gzip.compress(log.encode()))
            with self.assertRaises(ValueError):
                frame_plan.analyze(path)
            path.write_bytes(gzip.compress((log + "OK (2 tests)\nINSTRUMENTATION_CODE: -1\n").encode()))
            result = frame_plan.analyze(path)
            for kind in frame_plan.CASES:
                pairs = result[kind]["onMinusOff"]
                self.assertEqual(1, pairs["off-on"]["p95Ns"])
                self.assertEqual(-1, pairs["on-off"]["p95Ns"])
                self.assertEqual(10, pairs["on-off"]["alloc"])
            self.assertEqual(-20, result["framePlan"]["onMinusOff"]["off-on"]["bytes"])

    def test_fixed_copy_requires_same_hot_work_and_memory(self):
        rows = self.rows("framePlan")
        for i, row in enumerate(rows):
            enabled = frame_plan.SWITCHES[i]
            row.update(kind="frameCopy", compact=enabled, copies=100 if enabled else 0, cache=True,
                       hits=100, compiles=0, compileNs=0, cachedBytes=40, bytes=20)
            row["before"].update(javaBytes=800, nativeBytes=700, pssKiB=500, blockingGcMs=0)
            row["after"].update(javaBytes=700 if enabled else 900, nativeBytes=600, pssKiB=400, blockingGcMs=0)
        result = frame_plan.summarize(rows, "frameCopy")
        self.assertEqual(-200, result["onMinusOff"]["off-on"]["javaBytes"])
        self.assertEqual(-100, result["blocks"][1]["resourceDelta"]["pssKiB"])
        for edit in (dict(copies=0), dict(cache=False), dict(hits=99, compiles=1), dict(bytes=40),
                     dict(cachedBytes=41), dict(jniCalls=4), dict(after=dict(rows[1]["after"], pssKiB=-1)),
                     dict(after=dict(rows[1]["after"], blockingGcMs=-1))):
            with self.assertRaises(ValueError):
                frame_plan.summarize([rows[0], dict(rows[1], **edit), *rows[2:]], "frameCopy")

    def test_layout_requires_exact_hits_and_direct_pair(self):
        rows = self.rows("framePlan")
        for i, row in enumerate(rows):
            row.update(kind="frameLayout", layout=frame_plan.SWITCHES[i],
                       layoutHits=row["hits"], copies=0, compact=False)
            for side in ("before", "after"):
                row[side].update(javaBytes=800, nativeBytes=700, pssKiB=500, blockingGcMs=0)
        result = frame_plan.summarize(rows, "frameLayout")
        self.assertEqual(-20, result["onMinusOff"]["on-off"]["bytes"])
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "layout.log"
            log = "INSTRUMENTATION_STATUS_CODE: 1\n"
            log += "".join("INSTRUMENTATION_STATUS: r0=" + json.dumps(row) + "\nINSTRUMENTATION_STATUS_CODE: 2\n"
                           for row in rows)
            path.write_text(log + "INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n", "utf8")
            self.assertEqual(result, frame_plan.analyze(path, layout_only=True)["frameLayout"])
            with self.assertRaises(ValueError):
                frame_plan.analyze(path, copy_only=True)
        for edit in (dict(layoutHits=99), dict(copies=1), dict(compact=True), dict(cache=False),
                     dict(bytes=41), dict(jniCalls=4), dict(cachedBytes=41)):
            with self.assertRaises(ValueError):
                frame_plan.summarize([rows[0], rows[1], dict(rows[2], **edit), rows[3]], "frameLayout")

    def test_invalid_data(self):
        for case in frame_plan.CASES:
            samples = self.rows(case)
            for rows in [samples[1:], samples * 2, samples[::-1]]:
                with self.assertRaises(ValueError):
                    frame_plan.summarize(rows, case)
            bad = [dict(runNs=[0] * 100), dict(runNs=[1] * 99), dict(alloc=-1), dict(order="on-off")]
            if case == "frameSnapshot":
                bad.extend([dict(reuse=False), dict(scratchBytes=16385), dict(payload=47)])
            else:
                bad.extend([dict(cache=False), dict(hits=99), dict(cachedBytes=0), dict(jniCalls=0)])
            for edit in bad:
                with self.assertRaises(ValueError):
                    frame_plan.summarize([samples[0], dict(samples[1], **edit), *samples[2:]], case)


if __name__ == "__main__":
    unittest.main()
