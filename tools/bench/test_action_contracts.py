"""R16 动作清单离线回归。只使用已脱敏的结构，不运行设备或真实业务。"""
import copy
import json
import unittest

import action_contracts as report


class ActionContractsTest(unittest.TestCase):
    # 以清单还原协议输入，原始设备日志另由 --check 与两份 APK 复核。
    @classmethod
    def setUpClass(cls):
        path = report.engine_matrix.ROOT / "docs/reports/performance/R16/contracts.jsonl"
        cls.meta, *cls.manifest = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
        cls.header = {k: cls.meta[k] for k in ("kind", "schema", "model", "sdk", "package", "apk", "testApk")}
        cls.rows = [{k: v for k, v in row.items() if k not in ("title", "audit")} for row in cls.manifest]
        cls.groups, cls.entries, cls.adapters = report.catalog()

    def stream(self, rows=None):
        """模拟 am instrument 的完整单次状态流。"""
        rows = self.rows if rows is None else rows
        lines = ["INSTRUMENTATION_STATUS: class=" + report.TEST, "INSTRUMENTATION_STATUS: test=exportContracts",
                 "INSTRUMENTATION_STATUS_CODE: 1"]
        for row in [self.header, *rows, dict(kind="contractsEnd", count=len(rows))]:
            lines += [report.PREFIX + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"]
        lines += ["INSTRUMENTATION_STATUS_CODE: 0", "OK (1 test)", "INSTRUMENTATION_CODE: -1"]
        return "\n".join(lines).encode()

    def test_catalog_and_real_shapes(self):
        """重算全部字段，覆盖子任务、变量、内部入口、跨组成员和多针脚模板。"""
        data = report.build(self.stream())
        header, *rows = [json.loads(line) for line in data.splitlines()]
        self.assertEqual(header["registered"] + 1, len(self.entries))
        self.assertEqual(rows, self.manifest)
        index = {r["type"]: r for r in rows}
        self.assertEqual(index["INNER_START"]["audit"]["path"], "parent")
        self.assertEqual(index["GET_VARIABLE"]["pins"][0]["sub"], "DOUBLE")
        self.assertEqual(index["TOUCH_IMAGE"]["groups"], ["CLICK", "IMAGE"])
        self.assertEqual(index["NUMBER_ADD"]["dynamic"], [0, 1])
        self.assertEqual(index["NUMBER_ADD"]["audit"]["outputs"], [2])
        self.assertTrue(any(len(p.get("add", [])) > 1 for p in index["MAP_MAKE"]["pins"]))
        self.assertIn("runnable.await", index["HTTP_REQUEST"]["audit"]["pauseAndStopCalls"])
        self.assertIn("ImageMatchPins.resolve", index["FIND_IMAGE"]["audit"]["inputAndExitSites"])

    def test_skip_missing_end_bad_device_and_mixed_packages(self):
        """不接受跳过、截断、拼接、错误包及缺少状态的样本。"""
        data = self.stream()
        for bad in (data[:-20], data + b"\n" + data, data.replace(b"OK (1 test)", b"OK (0 tests)"),
                    data.replace(b"23113RKC6C", b"other"), data.replace(b"contractsEnd", b"incomplete"),
                    data.replace(b"INSTRUMENTATION_STATUS_CODE: 2", b"", 1)):
            with self.assertRaises(ValueError):
                report.read_log(bad)
        for field in ("apk", "testApk"):
            with self.assertRaisesRegex(ValueError, field):
                report.read_log(data, {**self.header, field: "0" * 64})

    def test_missing_duplicate_or_wrong_group(self):
        """枚举集相同但次序或分组不同也不能通过。"""
        first, second, *rest = self.rows
        for bad in (self.rows[1:], [first, first, *rest], [second, first, *rest],
                    [{**first, "groups": ["LOGIC"]}, second, *rest],
                    [{**first, "card": "WrongCard"}, second, *rest]):
            with self.assertRaises(ValueError):
                report.validate(bad, self.groups, self.entries)

    def test_bad_pin_shape_and_private_values(self):
        """禁止针脚正文、未知类型、缺少模板以及无效下标。"""
        rows = copy.deepcopy(self.rows)
        row = next(r for r in rows if r["type"] == "NUMBER_ADD")
        add = next(p for p in row["pins"] if "add" in p)
        for member, key, value in ((add["add"][0], "value", "private"), (add, "type", "UNKNOWN"),
                                   (add, "add", None), (row, "dynamic", [0, 0]), (row, "dynamic", [True]),
                                   (row, "dynamic", [-1]), (row, "dynamic", [len(row["pins"])])):
            old = member.get(key)
            member[key] = value
            with self.assertRaises(ValueError):
                report.validate(rows, self.groups, self.entries)
            if old is not None:
                member[key] = old
            else:
                del member[key]

    def test_changed_entry_or_missing_dynamic_declaration(self):
        """反射入口和接口成员必须能在相同源码中定位。"""
        row = next(r for r in self.rows if r["type"] == "NUMBER_ADD")
        for attr in ("dynamic", "calculate"):
            invalid = dict(row)
            del invalid[attr]
            with self.assertRaisesRegex(ValueError, "NUMBER_ADD"):
                report.build(self.stream([invalid if item is row else item for item in self.rows]))

    def test_ignore_comments_and_literals(self):
        """注释和字符串里的模拟调用不应算作真实读取。"""
        code = '/*\ngetPinValue(runnable, no)\n*/ "runnable.sleep(5)" // executeNext(runnable, pin)\n'
        masked = report.source(code + "getPinValue(runnable, firstPin)")
        self.assertEqual(len(code), report.SITE.search(masked).start())
        self.assertEqual(report.STOP.findall(masked), [])


if __name__ == "__main__":
    unittest.main()
