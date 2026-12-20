"""R16 固定样本复核，只读已提交证据及临时夹具。"""
from copy import deepcopy
import gzip
import json
from pathlib import Path
import tempfile
import unittest

import r16_freeze as freeze


class FrozenTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        """一次性读取固定版本。"""
        cls.files = freeze.snapshot()
        cls.index = freeze.build(cls.files)

    def test_reviewed_reset_only(self):
        """归属变动要精确匹配，源记录和其他字段不能被替换。"""
        raw = [dict(type="A", implementation="Sample", resetReturnValue="Sample", pins=[1])]
        changes = {"A": ["CalculateAction", "Sample"]}
        old = freeze.compare_resets(raw, changes)
        self.assertEqual([dict(raw[0], resetReturnValue="CalculateAction")], old)
        self.assertEqual("Sample", raw[0]["resetReturnValue"])
        for bad in ({}, {"resetReturnValue": "Other"}, {"implementation": "Other"}):
            with self.assertRaises(ValueError):
                freeze.compare_resets([dict(raw[0], **bad)] if bad else [], changes)

    def test_layout_archive_matches_original_and_rejects_false_hits(self):
        """真实归档增加六项，所有旧项继续精确复核。"""
        path = freeze.ROOT / freeze.REPORT / "layout2"
        result = freeze.verify_run(self.index, path, frame_trace=True, archive=True, files=self.files, layout=True)
        self.assertEqual((11, 113, 6), (result["batches"], result["matchedMethods"], result["extraMethods"]))
        data = gzip.decompress((path / "regression.log.gz").read_bytes())
        for name, field, value in (("Layout", "layoutHits", 99), ("Plan", "layout", True)):
            methods = freeze.parse(data, 90, 44)
            methods[freeze.FRAME_CLASS + "frame" + name + "Reuse"][1][field] = value
            with self.assertRaises(ValueError):
                freeze.check_layout(methods)

    def log(self, name):
        """取出原始 instrumentation 字节。"""
        return gzip.decompress(self.files[freeze.REPORT + self.index["batches"][name]["log"]])

    def test_archive_is_exact(self):
        """不把历史重复方法、失败或只有 JUnit 状态的测试当作新的轨迹。"""
        self.assertEqual(freeze.INDEX.read_text("utf-8"), freeze.encode(self.index))
        tests = [t for batch in self.index["batches"].values() for t in batch["tests"].values()]
        self.assertEqual((113, 37, 345), (len(tests), sum(t["rows"] > 0 for t in tests), sum(t["rows"] for t in tests)))
        self.assertEqual(7, len({freeze.canonical(b["sha256"]) for b in self.index["builds"].values()}))
        history = self.index["history"]
        self.assertEqual(11, len(history["repeats"]))
        self.assertEqual(1, sum(len(row["differentSampling"]) for row in history["repeats"]))
        self.assertEqual([3, 1, 2, 1, 1], [row["failures"] for row in history["historicalFailures"]])
        self.assertEqual(243, self.index["registry"]["internal"] + self.index["registry"]["registered"])
        self.assertTrue({f"A{i}" for i in range(1, 9)} <= set(self.index["scenarios"]))

    def test_constraints_do_not_claim_completion(self):
        """轮次和预算属于冻结要求，不能给候选或长测增加已通过时长。"""
        targets = self.index["comparison"]
        self.assertFalse(targets["candidateFrozen"])
        self.assertEqual(0, targets["formalRuns"])
        self.assertEqual(["ABCDE", "EDCBA"], targets["order"])
        self.assertEqual([50, 95, 99], targets["p"])
        self.assertEqual(22, len(targets["basicGoals"]))
        self.assertEqual(6, len(targets["budgets"]))
        minutes = 0
        for _, _, time, _ in targets["formalLoads"]:
            count, unit = time.split()
            minutes += int(count) * {"分钟": 1, "小时": 60}[unit]
        self.assertEqual(24 * 60, minutes)

    def test_rejects_corrupt_or_repeated_status(self):
        """少一条回执、错误类、跳过或两次拼接均不计成功。"""
        data = self.log("settings")
        for bad in (data[:-60], data + data, data.replace(b"STATUS_CODE: 0", b"STATUS_CODE: -3", 1),
                    data.replace(b"STATUS_CODE: 2", b"STATUS_CODE: 0", 1),
                    data.replace(b"SystemSettingDeviceTest", b"WrongClass", 1),
                    data.replace(b'"events":', b'"events":[], "events":', 1)):
            with self.assertRaises(ValueError):
                freeze.parse(bad, 2, 9)

    def test_repeated_runs_and_clock(self):
        """并发受控时钟读数不同不影响交付语义，重复消费必须产生差异。"""
        self.assertEqual(freeze.semantic([dict(kind="asyncRequest", waitNs=0, applied=1)]),
                         freeze.semantic([dict(kind="asyncRequest", waitNs=16_000_000_000, applied=1)]))
        self.assertNotEqual(freeze.semantic([dict(kind="asyncRequest", waitNs=0, applied=1)]),
                            freeze.semantic([dict(kind="asyncRequest", waitNs=0, applied=2)]))
        with self.assertRaises(ValueError):
            freeze.semantic([dict(kind="asyncRequest", waitNs=-1)])
        # 同一个 ID 可重命名，错误地合并两个不同 ID 不能通过。
        one = "12345678-1234-4234-8234-123456789012"
        two = "12345678-1234-4234-8234-123456789013"
        def rejection(key, actual):
            return freeze.semantic([dict(kind="r16Preflight", cases=[dict(expected=key, reason=actual)])])
        self.assertEqual(rejection(one, one), rejection(two, two))
        self.assertNotEqual(rejection(one, one), rejection(two, one))

    def test_changed_shape_and_unresolved_cards(self):
        """卡片结构与对应证据必须一一相符。"""
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp)
            for name in ("contracts.log.gz", "contracts.jsonl"):
                (report / name).write_bytes(self.files[freeze.REPORT + name])
            self.assertEqual(242, freeze.current(self.index, report)["registered"])
            path = report / "contracts.jsonl"
            raw = path.read_bytes()
            for field in (b'"implementation":"', b'"logSha256":"', b'"actions":["'):
                self.assertIn(field, raw)
                path.write_bytes(raw.replace(field, field + b"wrong", 1))
                with self.assertRaises(ValueError):
                    freeze.current(self.index, report)

    def test_causal_extension_is_narrow(self):
        """仅根分支允许新增生产轨迹，旧字段、事件和父序号必须完整。"""
        tests = freeze.parse(self.log("causal"), 3, 12)
        original = freeze.result_map(tests)
        for rows in tests.values():
            for row in rows:
                if row["lane"] == 0:
                    row["evidence"]["runtime"] = freeze.expected_runtime(row["case"])
        changed = deepcopy(tests)
        first = next(iter(changed.values()))[0]
        first["evidence"]["runtime"][0] = "[ENTER/0/-]"
        with self.assertRaisesRegex(ValueError, "因果"):
            freeze.check_extension("causal", changed)
        freeze.check_extension("causal", tests)
        self.assertEqual(original, freeze.result_map(tests))
        with self.assertRaisesRegex(ValueError, "字段增删"):
            freeze.check_fields([dict(kind="framePlan", runNs=[3])],
                                [dict(kind="framePlan", runNs=[3], unknownNs=42)])

    def test_frame_extension_preserves_original_plan(self):
        """原计划只能附带关闭标志，新对照必须保留四段以及各自的复制数。"""
        prefix = freeze.FRAME_CLASS
        plans = freeze.parse(self.log("engine"), 84, 36)[prefix + "framePlanReuse"]
        copies = []
        for i, plan in enumerate(plans):
            plan.update(compact=False, copies=0)
            compact = i in (1, 2)
            copies.append(dict(plan, kind="frameCopy", cache=True, compact=compact, copies=100 if compact else 0,
                               hits=100, compiles=0, bytes=16800, cachedBytes=3501))
        methods = {prefix + "frameCopyContract": [], prefix + "frameCopyReuse": copies, prefix + "framePlanReuse": plans}
        for case, key, wrong in (("framePlanReuse", "compact", True), ("frameCopyReuse", "copies", 99),
                                 ("frameCopyReuse", "hits", False), ("frameCopyReuse", "runNs", [5])):
            bad = deepcopy(methods)
            bad[prefix + case][1][key] = wrong
            with self.assertRaises(ValueError):
                freeze.check_extension("engine", bad)
        freeze.check_extension("engine", methods)
        self.assertEqual([prefix + "framePlanReuse"], list(methods))
        self.assertNotIn("compact", plans[0])

    def test_standalone_comparator(self):
        """用合成二进制和原有日志验证复测工具，不产生运行记录。"""
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            info = dict(self.index["builds"]["settings1"])
            raw = self.log("contracts")
            hashes = {}
            for pkg, name in ((freeze.PKG, "app.apk"), (freeze.PKG + ".test", "test.apk")):
                payload = ("synthetic-" + name).encode()
                (folder / name).write_bytes(payload)
                hashes[pkg] = freeze.sha(payload)
                raw = raw.replace(info["sha256"][pkg].encode(), hashes[pkg].encode())
            info["sha256"] = hashes
            (folder / "manifest.json").write_text(json.dumps(info), "utf-8")
            for name in self.index["batches"]:
                (folder / (name + ".log")).write_bytes(raw if name == "contracts" else self.log(name))
            freeze.verify_run(self.index, folder, files=self.files)
            path = folder / "settings.log"
            path.write_bytes(self.log("settings").replace(b'"log","next"', b'"next","log"', 1))
            with self.assertRaisesRegex(ValueError, "复测差异"):
                freeze.verify_run(self.index, folder, files=self.files)
            (folder / "app.apk").write_bytes(b"different")
            with self.assertRaisesRegex(ValueError, "APK"):
                freeze.verify_run(self.index, folder, files=self.files)


if __name__ == "__main__":
    unittest.main()
