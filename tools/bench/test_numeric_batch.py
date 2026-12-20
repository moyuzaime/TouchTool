"""以合成的 Android 状态流离线检查 R17 对照表，不执行任何设备命令。"""
import copy
import hashlib
import json
import math
import unittest

import numeric_batch as batch


def stream(rows):
    """保留开头、结束、逐条 sendStatus 和 JUnit 汇总。"""
    fields = ["INSTRUMENTATION_STATUS: " + item for item in
              ("class=" + batch.TEST, "test=compare", "numtests=1", "current=1", "id=AndroidJUnitRunner")]
    data = fields + ["INSTRUMENTATION_STATUS_CODE: 1"]
    for row in rows:
        data.extend(["INSTRUMENTATION_STATUS: r0=" + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"])
    data.extend(fields + ["INSTRUMENTATION_STATUS_CODE: 0", "OK (1 test)", "INSTRUMENTATION_CODE: -1"])
    return "\n".join(data).encode()


def sample(key):
    """两侧提供相同工作量和不同耗时，预热刻意设成极慢。"""
    row = batch.shape(*key)
    rust = row["path"] == "RUST_COMPUTE"
    batches = (row["steps"] + 511) // 512
    row.update(dict.fromkeys(batch.METRICS, 0))
    elapsed = 900_000 if row["round"] == -1 else (1_000 if rust else 2_000)
    row.update(ns=elapsed, drainedNs=elapsed + 500, gc=1, gcMs=2, alloc=1234, temperature=330 + int(rust))
    if rust:
        row.update(compiles=1, compileNs=150, jniNs=100, jniCalls=5 + 3 * batches, ops=5 * row["steps"],
                   bytes=32 * row["steps"] + 40 * batches + 4096, rustAllocs=10,
                   rustAllocated=1024, rustFreed=1024, rustPeak=700)
    return row


class NumericBatchTest(unittest.TestCase):
    def setUp(self):
        self.meta = dict(model="23113RKC6C", serial="dae279cb",
                         sha256={batch.r0.PKG: "a" * 64, batch.r0.PKG + ".test": "b" * 64})
        self.rows = [dict(kind="numericStart", schema=1, model=self.meta["model"], sdk=37,
                          package=batch.r0.PKG, rounds=4, seed=batch.SEED, apk="a" * 64, testApk="b" * 64)]
        self.rows.extend(batch.edge_row(name) for name in batch.EDGES)
        self.rows.extend(sample(key) for key in batch.order(4))
        self.rows.append(dict(kind="numericEnd", samples=120, handles=0))

    def test_java_math_reference_including_narrowing_and_half_neighbours(self):
        # JBR 直接执行相同种子的 Math.round/ceil/floor 和六项浮点算术，逐行 "名称 下标 十六进制值\n"。
        text = "".join(f"{item['case']} {i} {word}\n" for item in self.rows[1:10] for i, word in enumerate(item["raw"]))
        self.assertEqual("f866c710d4c60253c229c4548ddb2e4fae74ca400a9b1898304833b82393c6f1",
                         hashlib.sha256(text.encode()).hexdigest())
        self.assertEqual(["7fdfffffffffffff"] * 2, batch.edge_row("mul")["raw"][29:31])
        self.assertEqual(0, batch.convert("round", math.nextafter(.5, 0)))
        self.assertEqual(0, batch.convert("round", -.5))
        self.assertEqual(-(2 ** 31), batch.convert("round", 2147483647.5))
        self.assertEqual(2 ** 31 - 1, batch.convert("ceil", 2147483647.5))
        self.assertEqual(-1, batch.convert("round", math.inf))
        self.assertEqual(0, batch.convert("floor", math.nan))

    def test_all_groups_and_counts_without_warmups(self):
        report = batch.analyze(stream(self.rows), self.meta)
        self.assertEqual((873, 9, 24, 96), tuple(report[k] for k in
                         ("edges", "memoryOnlyNonFinite", "warmups", "measurements")))
        self.assertEqual("process-since-load", report["rustPeakScope"])
        self.assertEqual(12, len(report["results"]))
        group = report["results"]["floor/100000"]
        self.assertEqual(2, group["javaOverRustP50"]["ns"])
        self.assertEqual(1, group["maxPairTempGapTenthsC"])
        rust = group["samples"]["RUST_COMPUTE"]
        self.assertEqual(4, rust["gcTotal"])
        self.assertEqual(593, rust["jniCalls"]["p95"])
        self.assertEqual(1_000, rust["ns"]["p95"])
        self.assertEqual(10, rust["jniSharePct"]["p50"])

    def test_truncated_skipped_mixed_or_malformed_stream(self):
        data = stream(self.rows)
        for bad in (b"", data[:-5], data + b"\n" + data, data.replace(b"CODE: 0", b"CODE: -3"),
                    data.replace(b"test=compare", b"test=other", 1), data.replace(b"CODE: 2", b"CODE: -2", 1),
                    data.replace(b"r0={", b"r0=!", 1), data.replace(b"r0={", b'r0={"kind":"wrong",', 1),
                    data.replace(b"OK (1 test)", b"INSTRUMENTATION_RESULT: shortMsg=crash\nOK (1 test)")):
            with self.assertRaises(ValueError):
                batch.analyze(bad, self.meta)

    def test_identity_seed_and_readback_mismatch(self):
        for key, bad in (("serial", "emulator-123"), ("model", "other"), ("sha256", {})):
            with self.assertRaises(ValueError):
                batch.analyze(stream(self.rows), dict(self.meta, **{key: bad}))
        for key, bad in (("seed", 0), ("rounds", 3), ("schema", True),
                         ("testApk", "a" * 64), ("package", batch.r0.PKG + ".debug")):
            with self.assertRaises(ValueError):
                batch.analyze(stream([dict(self.rows[0], **{key: bad}), *self.rows[1:]]), self.meta)
        for index in (1, 7, 8, 9):
            changed = copy.deepcopy(self.rows)
            changed[index]["raw"][-1] = "dead"
            with self.assertRaisesRegex(ValueError, "数值边界"):
                batch.analyze(stream(changed), self.meta)

    def test_order_duplicate_missing_and_late_progress(self):
        changed = list(self.rows)
        changed[12], changed[13] = changed[13], changed[12]
        for rows in (changed, self.rows[:-2] + self.rows[-1:], self.rows[:-1],
                     self.rows[:11] + self.rows[10:], self.rows[:-1] + [dict(self.rows[-1], handles=1)]):
            with self.assertRaises(ValueError):
                batch.analyze(stream(rows), self.meta)

    def test_each_sample_requires_equivalent_work_and_all_counters(self):
        key = (100_000, "round", 2, "RUST_COMPUTE")
        row = sample(key)
        self.assertEqual((100_001, 50_000), (row["steps"], row["iterations"]))
        for metric in batch.METRICS:
            bad = row.copy()
            del bad[metric]
            with self.assertRaisesRegex(ValueError, "计量缺失"):
                batch.check_sample(bad, key)
        for field, value in (("gc", -1), ("gcMs", True), ("handles", 1), ("jniCalls", 100_000),
                             ("steps", 100_000), ("checked", 100_000), ("path", "JAVA_FALLBACK"),
                             ("iterations", 100_000), ("last", 0), ("result", 0), ("temperature", 0),
                             ("rustLiveAfter", 1), ("bytes", 0), ("rustAllocs", 0), ("jniNs", 10_000)):
            with self.assertRaises(ValueError, msg=field):
                batch.check_sample(dict(row, **{field: value}), key)

    def test_java_must_not_include_jni(self):
        key = (10_000, "add", -1, "JAVA")
        for field in ("compiles", "jniCalls", "bytes", "rustAllocs", "jniNs"):
            with self.assertRaisesRegex(ValueError, "Java"):
                batch.check_sample(dict(sample(key), **{field: 1}), key)
