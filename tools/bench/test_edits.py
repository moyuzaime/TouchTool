"""按 R16.2 归档逐项核验实际运行、缓存失效和离屏回收，拒绝缺项。"""
from pathlib import Path
import unittest

from frame_plan import read_run


ROOT = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16/edits"


class EditEvidenceTest(unittest.TestCase):
    def test_import_and_variable_versions(self):
        count, rows = read_run(ROOT / "before/edits.log.gz")
        self.assertEqual(2, count)
        self.assertEqual(2, len(rows))
        by_kind = {r["kind"]: r for r in rows}
        imported, variables = by_kind["r16Import"], by_kind["r16Variables"]
        cases = [(imported, "RUST_VM", {"import": [0, 0], "display": [0, 0], "overwrite": [0, 4],
                  "duplicate": [0, 4], "original": [0, 4], "unlink": [0], "removeAction": [0], "otherDeleted": [0, 4]}),
                 (variables, "RUST_FRAMES", dict(integer=[0], unchanged=[0], type=[0], value=[0],
                  removeVariable=[0], unchangedAfterRemove=[0]))]
        hits = {"display", "original", "otherDeleted", "unchanged", "unchangedAfterRemove"}
        for row, path, phases in cases:
            self.assertEqual(list(phases), [r["phase"] for r in row["events"]])
            for sample, waits in zip(row["events"], phases.values()):
                self.assertEqual(path, sample["path"])
                self.assertEqual(waits, sample["waits"])
                self.assertEqual(int(sample["phase"] in hits), sample["hits"])
                self.assertEqual(1 - sample["hits"], sample["compiles"])
                self.assertTrue(0 < sample["cachedBytes"] <= 16 * 1024**2)
            self.assertEqual(0, row["cachedAfter"])
            self.assertEqual(0, row["handlesAfter"])
        self.assertEqual(2, imported["fixturesRemoved"])
        events = imported["events"]
        self.assertGreater(events[3]["cachedBytes"], events[2]["cachedBytes"])
        self.assertEqual(events[-1]["cachedBytes"], events[2]["cachedBytes"])

    def trim(self, folder):
        count, rows = read_run(ROOT / folder / "trim.log.gz")
        self.assertEqual(1, count)
        env, record = rows
        self.assertEqual("23113RKC6C", env["model"])
        self.assertEqual("E", env["group"])
        self.assertEqual("r16Trim", record["kind"])
        samples = record["samples"]
        names = ["edit", "fit", "pan", "trim", "idle"]
        if folder == "after":
            names.append("return")
        self.assertEqual(names + ["focus", "detached"], [r["phase"] for r in samples])
        for sample in samples:
            self.assertTrue(0 <= sample["offscreenBytes"] <= sample["bitmapBytes"] <= 32 * 1024**2)
            self.assertTrue(0 <= sample["pool"] <= 12 and 0 <= sample["jobs"] <= 2)
            for key in ("javaBytes", "nativeBytes", "pssKiB"):
                self.assertGreater(sample["resources"][key], 0)
        self.assertFalse(samples[-1]["bound"])
        for key in ("children", "tiles", "jobs", "scenes", "pool", "bitmapBytes"):
            self.assertEqual(0, samples[-1][key])
        self.assertEqual(max(samples[i]["offscreenBytes"] for i in (3, 4)), record["retainedAfterTrim"])
        self.assertGreater(samples[2]["offscreenBytes"], 0)
        return {r["phase"]: r for r in samples}

    def test_trim_defect(self):
        before = self.trim("before")
        self.assertEqual(before["pan"]["offscreenBytes"], before["trim"]["offscreenBytes"])
        self.assertEqual(before["pan"]["offscreenBytes"], before["idle"]["offscreenBytes"])

    def test_trim_releases_and_rebuilds(self):
        after = self.trim("after")
        trim = after["trim"]
        self.assertGreater(trim["removed"], 0)
        self.assertEqual(trim["visibleBefore"], trim["bitmapBytes"])
        self.assertEqual(0, trim["offscreenBytes"])
        self.assertEqual(0, after["idle"]["offscreenBytes"])
        self.assertGreater(after["return"]["tiles"], trim["tiles"])
        self.assertGreaterEqual(after["focus"]["scale"], .2)
        self.assertGreater(after["focus"]["children"], 0)
