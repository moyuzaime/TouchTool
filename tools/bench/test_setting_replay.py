"""R16.0 系统设置受控后端，离线复核 K70 的通道和事件顺序。"""
from pathlib import Path
import gzip
import hashlib
import json
import re
import unittest

ARCHIVE = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16/settings"
CLASS = "top.bogey.touch_tool.bean.action.system.SystemSettingDeviceTest"
CASES = {
    "explicitChannels": (("api", 1), ("rejected", 1), ("shell", 2), ("unavailable", 2)),
    "automaticAndStopped": (("automatic", 0), ("fallback", 0), ("denied", 0), ("unknown", 0), ("stop", 0)),
}


def expected(name, channel):
    """独立推导各通道的有效事件，提交后异常不得发起第二次写入。"""
    events = ["input"]
    if name != "stop":
        if channel != 2:
            events.append("permission")
            if name != "denied":
                events.append("api")
        if channel == 2 or name in ("fallback", "denied"):
            events.append("service")
            if name != "unavailable":
                events.append("shell")
        events.extend(("log", "next"))
    return dict(kind="settings", case=name, channel=channel, events=events)


def verify(data):
    """按测试方法检查开始、逐条输出、结束和运行器退出状态。允许两项测试交换执行顺序。"""
    text = data.decode("utf-8-sig")
    if text.count("OK (2 tests)") != 1 or text.strip().splitlines()[-1] != "INSTRUMENTATION_CODE: -1":
        raise ValueError("测试未全部完成")
    expected_methods = set(CASES)
    current = None
    prefix = "INSTRUMENTATION_STATUS: "
    fields = {}
    pending = []
    for line in text.splitlines():
        if line.startswith(prefix):
            key, _, value = line[len(prefix):].partition("=")
            if key in fields:
                raise ValueError("状态字段重复")
            fields[key] = value
        if not line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            continue
        code = line.split()[-1]
        if code == "2":
            if not pending or json.loads(fields.get("r0", "null")) != pending.pop(0):
                raise ValueError("事件顺序、通道或样本不符")
        elif fields.get("class") != CLASS or fields.get("numtests") != "2":
            raise ValueError("测试类或数量不符")
        elif code == "1" and current is None and fields.get("test") in expected_methods:
            current = fields["test"]
            expected_methods.remove(current)
            pending = [expected(*case) for case in CASES[current]]
        elif code == "0" and current and fields.get("test") == current and not pending:
            current = None
        else:
            raise ValueError("测试遗漏、重复、跳过或执行失败")
        fields.clear()
    if fields or current or expected_methods:
        raise ValueError("状态记录不完整")


class SettingsTest(unittest.TestCase):
    def test_archive(self):
        """原始日志和隔离包摘要与 K70 留档一致。"""
        manifest = json.loads((ARCHIVE / "manifest.json").read_bytes())
        self.assertEqual("23113RKC6C", manifest["model"])
        self.assertEqual("dae279cb", manifest["serial"])
        self.assertEqual({
            "top.bogey.touch_tool.r0": "cb49ee0c676d08c2ace873223c16d848e826f344b39b3f8dccdae8e70803b845",
            "top.bogey.touch_tool.r0.test": "5e9b283179a620a2e365d7b118ae4c488518572fe8f4774af0c08f6e23bd987d",
        }, manifest["sha256"])
        data = gzip.decompress((ARCHIVE / "settings.log.gz").read_bytes())
        self.assertEqual("acd6676bfd5b44e5b738bb80098d6b3cd1cdf29c178e3229d4a156a1290dbda6", hashlib.sha256(data).hexdigest())
        verify(data)

    def test_rejects_replay_or_incomplete_status(self):
        """显式通道串写、提交后重放、顺序漂移、漏样和跳过均必须失败。"""
        data = gzip.decompress((ARCHIVE / "settings.log.gz").read_bytes())
        for bad in (data.replace(b'"service","shell"', b'"api","service","shell"', 1),
                    data.replace(b'"unknown","channel":0,"events":["input","permission","api"',
                                 b'"unknown","channel":0,"events":["input","permission","api","service","shell"'),
                    data.replace(b'"log","next"', b'"next","log"', 1),
                    re.sub(rb"INSTRUMENTATION_STATUS: r0=.*?\nINSTRUMENTATION_STATUS_CODE: 2", b"", data, count=1),
                    data.replace(b"STATUS_CODE: 0", b"STATUS_CODE: -3", 1), data[:-15], data + data):
            with self.assertRaises(ValueError):
                verify(bad)


if __name__ == "__main__":
    unittest.main()
