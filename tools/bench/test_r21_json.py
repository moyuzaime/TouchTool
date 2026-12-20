"""R21 JSON 查询记录的离线故障注入。"""
import json
import unittest

import r21_json as bench


def records():
    groups = bench.contracts()
    samples = list(bench.samples())
    for row in samples:
        factor = {"FRESH": 4, "SHARED": 2, "TREE": 1}[row["mode"]]
        row.update(ns=9000 if row["round"] < 0 else factor * 300, gc=1, gcMs=2,
                   alloc=factor * 1000, heapBefore=2000, heapAfter=2200)
    groups["compareFieldReads"] = samples + [dict(kind="jsonEnd", samples=84, rounds=6, limit=4096)]
    return groups


def transcript(groups):
    lines = []
    for index, (name, block) in enumerate(reversed(groups.items()), 1):
        fields = ["INSTRUMENTATION_STATUS: " + item for item in
                  ("class=" + bench.TEST[:-1], "test=" + name, "id=AndroidJUnitRunner", "numtests=4",
                   f"current={index}")]
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 1"])
        for row in block:
            lines.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
        lines.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 0"])
    return "\n".join(lines + ["OK (4 tests)", "INSTRUMENTATION_CODE: -1", ""]).encode()


class JsonReportTest(unittest.TestCase):
    def setUp(self):
        self.groups = records()
        self.meta = json.dumps(dict(model="23113RKC6C", serial="dae279cb", system="Android",
                                    time="2026-12-20", sha256={bench.PKG: "a" * 64, bench.PKG + ".test": "b" * 64}))

    def test_expected_counts_and_untimed_warmups(self):
        report = bench.analyze(transcript(self.groups), self.meta)
        self.assertEqual((12, 72), (report["warmups"], report["measurements"]))
        for name, cold, hot in (("single", 64, 64), ("four", 128, 32), ("repeated", 512, 8), ("large", 8, 8)):
            cell = report["results"][name]
            self.assertEqual(cold, cell["modes"]["SHARED"]["parses"])
            self.assertEqual(hot, cell["modes"]["TREE"]["parses"])
            self.assertEqual(2, cell["ratiosP50"]["SHARED/TREE"]["ns"])
            self.assertEqual(300, cell["modes"]["TREE"]["ns"]["max"])
            self.assertEqual(6, cell["modes"]["TREE"]["gcTotal"])
        self.assertEqual(65532, report["results"]["large"]["chars"] - report["results"]["single"]["chars"])

    def test_no_wrong_semantics_even_if_timings_match(self):
        for method, key, value in (("precisionDuplicatesAndFailures", "rootRejected", 0),
                                   ("precisionDuplicatesAndFailures", "nestedLast", 1),
                                   ("depthAndSingleConversion", "visits", 4096),
                                   ("depthAndSingleConversion", "largeParses", 1),
                                   ("depthAndSingleConversion", "depth", 256),
                                   ("linkedValuesAndIsolation", "linkedReads", 3),
                                   ("linkedValuesAndIsolation", "freshItems", 0)):
            groups = records()
            groups[method][-1][key] = value
            with self.assertRaisesRegex(ValueError, "语义验收"):
                bench.analyze(transcript(groups), self.meta)

    def test_wrong_counts_alias_or_mixed_orders(self):
        for key, value in (("parses", 1), ("result", 0), ("mode", "OTHER"), ("alloc", 0), ("gc", False),
                           ("ns", -1), ("round", 5), ("chars", -1), ("runs", 2), ("fields", 64)):
            groups = records()
            groups["compareFieldReads"][0][key] = value
            with self.assertRaises(ValueError, msg=key):
                bench.analyze(transcript(groups), self.meta)
        rows = self.groups["compareFieldReads"]
        rows[3], rows[4] = rows[4], rows[3]
        with self.assertRaises(ValueError):
            bench.analyze(transcript(self.groups), self.meta)

    def test_allocation_unavailable_is_never_used_as_zero(self):
        rows = self.groups["compareFieldReads"]
        for index in (73, 74):
            rows[index]["alloc"] = 0
        raw = transcript(self.groups)
        with self.assertRaisesRegex(ValueError, "分配量缺测 73"):
            bench.analyze(raw, self.meta)
        report = bench.analyze(raw, self.meta, allow_missing_allocation=True)
        self.assertFalse(report["allocationValid"])
        self.assertEqual([73, 74], [m["sample"] for m in report["missingAllocation"]])
        for cell in report["results"].values():
            for values in cell["modes"].values():
                self.assertIsNone(values["alloc"])
                self.assertIsNone(values["bytesPerReadP50"])
                self.assertEqual(6, values["ns"]["count"])
            for ratio in cell["ratiosP50"].values():
                self.assertIsNone(ratio["alloc"])
                self.assertGreater(ratio["ns"], 0)
        for key, value in (("alloc", -1), ("ns", 0), ("gc", False), ("result", 0)):
            broken = records()
            broken["compareFieldReads"][73][key] = value
            with self.assertRaises(ValueError):
                bench.analyze(transcript(broken), self.meta, allow_missing_allocation=True)

    def test_no_partial_invalid_or_mixed_device(self):
        raw = transcript(self.groups)
        for bad in (b"", raw[:-3], raw + raw, raw.replace(b"CODE: 0", b"CODE: -2", 1),
                    raw.replace(b"CODE: 2", b"CODE: -3", 1), raw.replace(b"test=compareFieldReads", b"test=other"),
                    raw.replace(b"r0={", b'r0={"kind":"duplicate",', 1),
                    raw.replace(b"OK (4 tests)", b"INSTRUMENTATION_RESULT: shortMsg=crash\nOK (4 tests)")):
            with self.assertRaises(ValueError):
                bench.analyze(bad, self.meta)
        with self.assertRaises(ValueError):
            bench.analyze(raw, self.meta.replace("dae279cb", "emulator-1"))


if __name__ == "__main__":
    unittest.main()
