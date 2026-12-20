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
