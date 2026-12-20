"""复核 K70 R16 归档及错误样本，禁止把缺测当成通过。"""
import copy
from pathlib import Path
import unittest

import preflight


class PreflightTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        log = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16/preflight/regression.log.gz"
        cls.tests, cls.rows = preflight.read_run(log)

    def test_recorded_run(self):
        self.assertEqual(83, self.tests)
        result = preflight.verify(self.rows)
        self.assertEqual(12, result["rejected"])
        self.assertEqual(6093, result["a6"]["oldBytes"])

    def test_ambiguous_or_missing_run(self):
        with self.assertRaises(ValueError):
            preflight.verify(self.rows * 2)
        with self.assertRaises(ValueError):
            preflight.verify([r for r in self.rows if r["kind"] != "r16A6"])

    def test_wrong_version_lease_or_order(self):
        for edit in [lambda a: a["events"].reverse(),
                     lambda a: a["events"][1].update(actual=[1, 2]),
                     lambda a: a["events"][2].update(leasedBytes=0),
                     lambda a: a["events"][4].update(hits=1),
                     lambda a: a.update(oldActual=[1, 5]),
                     lambda a: a.update(leasedAfter=1)]:
            rows = copy.deepcopy(self.rows)
            edit(next(r for r in rows if r["kind"] == "r16A6"))
            with self.assertRaises(ValueError):
                preflight.verify(rows)

    def test_wrong_faults_or_premature_business(self):
        for kind, edit in [("r16Wire", lambda w: w.update(faults=1)),
                           ("r16Wire", lambda w: w.update(handlesAfter=2)),
                           ("r16Preflight", lambda r: r["cases"][0].update(callbacks=1)),
                           ("r16Preflight", lambda r: r["cases"].pop())]:
            rows = copy.deepcopy(self.rows)
            edit(next(r for r in rows if r["kind"] == kind))
            with self.assertRaises(ValueError):
                preflight.verify(rows)


if __name__ == "__main__":
    unittest.main()
