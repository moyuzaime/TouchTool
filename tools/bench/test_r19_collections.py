"""R19 集合图的 JNI 账目、引用释放和归档状态离线回放。"""
import copy
import json
import unittest

import r19_collections as bench


def stream(rows):
    fields = ["INSTRUMENTATION_STATUS: " + item for item in (
        "class=" + bench.TEST.split("#")[0], "test=compare", "current=1", "numtests=1", "id=AndroidJUnitRunner")]
    lines = fields + ["INSTRUMENTATION_STATUS_CODE: 1"]
    for row in rows:
        lines.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
    return "\n".join(lines + fields + ["INSTRUMENTATION_STATUS_CODE: 0", "OK (1 test)",
                                      "INSTRUMENTATION_CODE: -1"]).encode()


def sample(n, case, index, candidate):
    item = bench.shape(n, case, index, candidate)
    item.update(dict.fromkeys(bench.METRICS, 0))
    item.update(ns=1000 if candidate else 2000, drainedNs=2500, alloc=100, temperature=320 + int(candidate),
                javaBefore=200, javaAfter=220, nativeBefore=80, nativeAfter=120)
    if index == -1:
        item.update(peakSamples=5, javaPeak=240, nativePeak=140, ns=9000, drainedNs=9500)
    if item["path"] == "RUST_FRAMES":
        item.update(rustAllocated=200, rustFreed=200, rustAllocs=10, rustPeak=256, jniNs=500, compileNs=150)
    return item


class CollectionReportTest(unittest.TestCase):
    def setUp(self):
        apk = "a" * 64
        test = "b" * 64
        self.meta = json.dumps(dict(model="23113RKC6C", serial="dae279cb", system="Android", time="2026-12-20",
                                    sha256={bench.PKG: apk, bench.PKG + ".test": test}))
        self.rows = [dict(kind="collectionsStart", schema=1, model="23113RKC6C", sdk=37,
                          package=bench.PKG, rounds=4, apk=apk, testApk=test)]
        for n in (8, 1000, 10000):
            for case in ("QUERY", "MUTATE", "FOREACH"):
                for index in range(-1, 4):
                    for flag in (index % 2 == 1, index % 2 == 0):
                        self.rows.append(sample(n, case, index, flag))
                self.rows.append(dict(kind="collectionsRelease", case=case, size=n, refs=20,
                                      retained=0, active=0, handles=0))
        self.rows.append(dict(kind="collectionsEnd", samples=90, handles=0, active=0))

    def test_frame_table_and_expected_results(self):
        # 条件 5、循环 5、跳出 4、单出口 4。8 轮读和写各有 8 次循环推进和 2 次收尾。
        query = self.rows[1]
        self.assertEqual((408, 10, 20, 23, 1264), tuple(query[k] for k in
                         ("result", "steps", "ops", "jniCalls", "bytes")))
        mutate = self.rows[12]
        self.assertEqual((70, 23, 33, 36, 2184), tuple(mutate[k] for k in
                         ("result", "steps", "ops", "jniCalls", "bytes")))
        self.assertEqual((400030000, 20003, "JAVA_FALLBACK", 0), tuple(self.rows[-4][k] for k in
                         ("result", "steps", "path", "jniCalls")))

    def test_timed_samples_exclude_probes_and_distinguish_fallback(self):
        report = bench.analyze(stream(self.rows), self.meta)
        self.assertEqual((18, 72, 180), tuple(report[k] for k in ("warmups", "measurements", "releasedRefs")))
        self.assertEqual(9, len(report["results"]))
        cell = report["results"]["FOREACH/10000"]
        self.assertEqual("JAVA_FALLBACK", cell["candidate"])
        self.assertEqual(2, cell["javaOverCandidateP50"]["ns"])
        self.assertEqual(1, cell["tempGapMaxTenthsC"])
        lane = cell["paths"]["JAVA_FALLBACK"]
        self.assertEqual(4, lane["ns"]["count"])
        self.assertEqual(1000, lane["ns"]["max"])
        self.assertEqual(240, lane["warmup"]["javaPeak"])

    def test_incomplete_mixed_replayed_and_invalid_status(self):
        data = stream(self.rows)
        for bad in (b"", data[:100], data + data, stream(self.rows[:-2] + self.rows[-1:]),
                    stream(self.rows[:2] + self.rows[1:]), data.replace(b"CODE: 0", b"CODE: -2"),
                    data.replace(b"test=compare", b"test=other"),
                    data.replace(b"r0={", b'r0={"kind":"duplicate",', 1),
                    data.replace(b"OK (1 test)", b"INSTRUMENTATION_RESULT: shortMsg=crash\nOK (1 test)")):
            with self.assertRaises(ValueError):
                bench.analyze(bad, self.meta)
        changed = copy.deepcopy(self.rows)
        changed[5], changed[6] = changed[6], changed[5]
        with self.assertRaises(ValueError):
            bench.analyze(stream(changed), self.meta)

    def test_cross_build_and_leaked_references(self):
        with self.assertRaises(ValueError):
            bench.analyze(stream(self.rows), self.meta.replace("dae279cb", "emulator-1"))
        for index, field, value in ((0, "testApk", "a" * 64), (0, "rounds", 3), (0, "sdk", True),
                                    (11, "size", 1000), (11, "refs", 18), (11, "retained", 1),
                                    (11, "active", False), (-1, "handles", 1), (-1, "samples", 72)):
            rows = self.rows.copy()
            rows[index] = dict(rows[index], **{field: value})
            with self.assertRaises(ValueError):
                bench.analyze(stream(rows), self.meta)

    def test_call_count_bytes_release_and_peak_scope(self):
        for index, field, value in ((-1, "peakSamples", 1), (-1, "javaPeak", 150), (-1, "nativePeak", 0),
                                    (0, "jniCalls", 22), (0, "bytes", 1280), (0, "result", 0), (0, "alloc", 0),
                                    (0, "rustFreed", 0), (0, "rustLiveAfter", 3), (0, "peakSamples", 5),
                                    (0, "steps", 20), (0, "ops", True), (0, "drainedNs", 10), (0, "temperature", 0)):
            key = (8, "QUERY", index, True)
            with self.assertRaises(ValueError, msg=field):
                bench.validate(dict(sample(*key), **{field: value}), key)
        key = (10000, "FOREACH", 1, True)
        for bad in (dict(path="RUST_FRAMES"), dict(fallback=""), dict(jniNs=123)):
            with self.assertRaises(ValueError):
                bench.validate(dict(sample(*key), **bad), key)


if __name__ == "__main__":
    unittest.main()
