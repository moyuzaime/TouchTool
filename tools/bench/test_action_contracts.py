"""R16 动作清单离线回归。只使用已脱敏的结构，不运行设备或真实业务。"""
import argparse
import copy
import json
import unittest
from pathlib import Path
from unittest.mock import patch

import action_contracts as report


MANIFEST = report.engine_matrix.ROOT / "docs/reports/performance/R16/contracts.jsonl"


class ActionContractsTest(unittest.TestCase):
    # 以清单还原协议输入，原始设备日志另由 --check 与两份 APK 复核。
    @classmethod
    def setUpClass(cls):
        cls.meta, *cls.manifest = [json.loads(line) for line in MANIFEST.read_text(encoding="utf-8").splitlines()]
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
        self.assertEqual(header["review"], self.meta["review"])
        index = {r["type"]: r for r in rows}
        self.assertEqual(index["INNER_START"]["audit"]["path"], "parent")
        self.assertEqual(index["GET_VARIABLE"]["pins"][0]["sub"], "DOUBLE")
        self.assertEqual(index["TOUCH_IMAGE"]["groups"], ["CLICK", "IMAGE"])
        self.assertEqual(index["NUMBER_ADD"]["dynamic"], [0, 1])
        self.assertEqual(index["NUMBER_ADD"]["audit"]["outputs"], [2])
        self.assertTrue(any(len(p.get("add", [])) > 1 for p in index["MAP_MAKE"]["pins"]))
        http = index["HTTP_REQUEST"]["audit"]
        self.assertNotIn("runnable.await", http["pauseAndStopCalls"])
        self.assertIn("runnable.isCurrentInterrupt", http["pauseAndStopCalls"])
        self.assertTrue({"requestWait", "http", "dispatch"} <= set(http["routes"]))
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

    def test_source_evidence_and_unknowns(self):
        """每个入口均有依据，辅助程序和清单声明必须可复核，未决因素可以双向追溯。"""
        review = self.meta["review"]
        profiles = review["profiles"]
        by_issue = {name: [] for name in review["open"]}
        for row in self.manifest:
            key, audit = row["type"], row["audit"]
            for method in ("execute", "calculate"):
                self.assertTrue(audit["entrySites"][method].startswith(row[method] + ":"), key)
            self.assertTrue(audit["effects"] and audit["evaluation"] and audit["stop"], key)
            if key == "SHOW_TEXT":
                self.assertFalse(audit["threads"] or audit["routes"])
            else:
                self.assertTrue({"owner", "session", "pull"} <= set(audit["routes"]), key)
            for tag in audit["routes"]:
                self.assertTrue(profiles[tag]["evidence"], key)
                self.assertTrue(set(profiles[tag]["open"]) <= set(audit["open"]), key)
            for issue in audit["open"]:
                by_issue[issue].append(key)
        self.assertEqual(by_issue, {k: v["actions"] for k, v in review["open"].items()})
        self.assertIn("android.permission.BIND_ACCESSIBILITY_SERVICE",
                      {p["name"] for p in profiles["owner"]["declarations"]})
        self.assertEqual("service", profiles["notification"]["declarations"][0]["kind"])
        self.assertIn("android.permission.RECORD_AUDIO", {p["name"] for p in profiles["speech"]["declarations"]})
        self.assertIn("ACCESS_WIFI_STATE", [p["name"].split(".")[-1] for p in profiles["wifi"]["declarations"]])

    def test_conditional_helper_routes(self):
        """区分传入图片和取屏、变量通知和原子计数器，避免把候选路径当成一律触发。"""
        by_type = {row["type"]: row["audit"] for row in self.manifest}
        self.assertNotIn("capture", by_type["GET_OCR_TEXT"]["routes"])
        self.assertTrue({"model", "node", "capture"} <= set(by_type["READ_SCREEN_TEXT"]["routes"]))
        self.assertTrue({"scope", "varEvent"} <= set(by_type["SET_VARIABLE"]["routes"]))
        self.assertNotIn("varEvent", by_type["ATOMIC_ADD"]["routes"])
        self.assertIn("mutex", by_type["ATOMIC_ADD"]["routes"])
        self.assertIn("privilegedClipboard", by_type["EDITTEXT_INPUT"]["routes"])
        self.assertIn("inflight", by_type["HTTP_REQUEST"]["open"])
        self.assertIn("stopCurrent", by_type["CUSTOM_END"]["stop"])
        self.assertIn("短路", by_type["BOOLEAN_AND"]["evaluation"])
        self.assertIn("动态", by_type["MAP_MAKE"]["evaluation"])
        self.assertEqual({k for k, v in by_type.items() if "trigger" in v["routes"]},
                         {row["type"] for row in self.rows if row["calculate"] == "StartAction"} - {"INNER_START"})
        via = {k for k, v in by_type.items() if "dispatch" in v["routes"]}
        if "beginBusiness" in report.engine_matrix.text("runtime/adapter/BusinessAction.java"):
            self.assertEqual(set(self.adapters), via)
        else:
            self.assertFalse(via)

    def test_system_setting_channels(self):
        """授权、选择通道及取消检查须覆盖独立辅助类，不能只查看入口。"""
        row = next(item for item in self.manifest if item["type"] == "SYSTEM_SETTING")
        audit = row["audit"]
        self.assertTrue({"settings", "elevated"} <= set(audit["routes"]))
        self.assertTrue({"grant", "inflight"} <= set(audit["open"]))
        self.assertIn("未知不重放", audit["evaluation"])
        self.assertIn("命令提交前", audit["stop"])
        self.assertIn("SystemSettingAction.executeSetting", audit["inputAndExitSites"])
        profile = self.meta["review"]["profiles"]["settings"]
        self.assertEqual({"android.permission.WRITE_SETTINGS", "android.permission.WRITE_SECURE_SETTINGS"},
                         {p["name"] for p in profile["declarations"]})
        self.assertTrue(any(s.startswith("SystemSettingWriter:") and s.endswith("backend.put")
                            for s in profile["evidence"]))

    def test_guard_and_callback_evidence(self):
        """校验警告、卡内请求与间接回调必须分别归属正确的方法。"""
        by_type = {r["type"]: r["audit"]["conditions"] for r in self.manifest}
        self.assertEqual(28, sum(bool(rules) for rules in by_type.values()))
        self.assertTrue(by_type["HTTP_REQUEST"])
        methods = {}
        for action, rules in by_type.items():
            methods[action] = {}
            for rule in rules:
                self.assertTrue(rule["rule"] and rule["checks"])
                for check in rule["checks"]:
                    owner, method = check["method"].split(".")
                    self.assertIn(owner, self.meta["review"]["helpers"])
                    lines = [int(site.split()[0]) for site in check["sites"]]
                    self.assertTrue(lines and sorted(lines) == lines)
                    methods[action][check["method"]] = check
        send = methods["SEND_NOTIFICATION"]
        self.assertIn("POST_NOTIFICATIONS", send["SendNotificationAction.execute"]["absent"])
        self.assertIn("ResultType.WARNING", send["SendNotificationAction.check"]["sites"][-1])
        self.assertIn("InnerStartAction", str(send["InstantActivity.doAction"]))
        notice = methods["NOTIFICATION_START"]["TaskInfoSummary.tryStartNotificationActions"]
        self.assertIn("isDebounced(", notice["absent"])
        for trigger in ("BATTERY_START", "NETWORK_START"):
            self.assertIn("TaskInfoSummary.isDebounced", methods[trigger])
        for trigger in ("TIME_START", "COUNTDOWN_START", "SUNRISE_SUNSET_START", "CRON_TRIGGER"):
            self.assertIn("ScheduleManager.schedule", methods[trigger])
        self.assertIn("SpeechRecognizeAction.requestRecordAudio", methods["SPEECH_RECOGNIZE"])
        self.assertIn("SystemSettingAction.canWrite", methods["SYSTEM_SETTING"])
        self.assertIn("ScriptApi.runTask", methods["SCRIPT"])
        self.assertIn("ExecuteTaskAction.calculate", methods["EXECUTE_TASK"])

    def test_rejects_cross_method_and_unclassified_checks(self):
        """校验方法出现权限符号不能证明执行时做过检查，拒绝跨方法、重载、漂移和遗漏。"""
        review = report.action_semantics.Review(self.entries, report.source)
        sample = """class Demo {
    public void check() {
        checkSelfPermission();
    }
    public void execute() {
        // checkSelfPermission();
        post();
        notify();
    }
}"""
        review.sources["Demo"] = report.source(sample)
        review.inspect_method("Demo", (".execute", "post()", "notify()", "-checkSelfPermission"), set())
        for spec in ((".execute", "checkSelfPermission"), (".execute", "notify()", "post()"),
                     (".check", "-checkSelfPermission")):
            with self.assertRaisesRegex(ValueError, "Demo"):
                review.inspect_method("Demo", spec, set())
        with self.assertRaisesRegex(ValueError, "条件依据"):
            review.check_conditions("SHOW_TEXT", "Demo", ["Demo"], review.sources)
        review.sources["Demo"] = review.sources["Demo"].replace("void check()", "void execute(int a)")
        with self.assertRaisesRegex(ValueError, "唯一方法"):
            review.inspect_method("Demo", (".execute", "post()"), set())

    def test_review_rejects_unassigned_actions_and_broken_helpers(self):
        """拒绝未核实的枚举、重复分类，以及只在注释或字符串中出现的辅助调用。"""
        review = report.action_semantics.Review(self.entries, report.source)
        with self.assertRaisesRegex(ValueError, "UNKNOWN_ACTION"):
            report.action_semantics.index_behavior({**self.entries, "UNKNOWN_ACTION": ()})
        rules = report.action_semantics.BEHAVIOR
        with patch.object(report.action_semantics, "BEHAVIOR", [*rules, rules[0]]):
            with self.assertRaisesRegex(ValueError, "重复"):
                report.action_semantics.index_behavior(self.entries)
        review.sources["Helper"] = report.source('class Helper { /* execute(); */ String s = "execute()"; }')
        with self.assertRaisesRegex(ValueError, "Helper"):
            review.locate("Helper:execute()")

    def test_ignore_comments_and_literals(self):
        """注释和字符串里的模拟调用不应算作真实读取。"""
        code = '/*\ngetPinValue(runnable, no)\n*/ "runnable.sleep(5)" // executeNext(runnable, pin)\n'
        masked = report.source(code + "getPinValue(runnable, firstPin)")
        self.assertEqual(len(code), report.SITE.search(masked).start())
        self.assertEqual(report.STOP.findall(masked), [])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(add_help=False)
    parser.add_argument("--manifest", type=Path, default=MANIFEST)
    args, remaining = parser.parse_known_args()
    MANIFEST = args.manifest
    unittest.main(argv=[__file__, *remaining])
