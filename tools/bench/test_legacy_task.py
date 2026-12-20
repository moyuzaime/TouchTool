"""核对旧任务包取材和脱敏过程。只读仓库内自带的公开示例。"""
import hashlib
import json
from pathlib import Path
import re
import unittest
import uuid


ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "docs/examples/virtual-screen-examples.tt"
FIXTURE = ROOT / "app/src/androidTest/assets/r16/legacy-open.tt"


def sanitize(data):
    """保留原始字段、针脚次序和双向连线，重映射所有标识及连线键。"""
    package = json.loads(data)
    root = package["tasks"][0]
    package["tasks"] = [root]
    root.update(title="R16", description="", createTime=1700000000000)
    actions = root["actionManager"]["actions"]
    actions[1]["pins"][2]["value"]["packageName"] = "invalid.r16.fixture"
    actions[3]["pins"][2]["value"]["value"] = "R16"
    identifiers = {}

    def alias(match):
        """每个源 ID 只映射一次，动作和针脚引用同步更新。"""
        return identifiers.setdefault(match[0], str(uuid.UUID(int=len(identifiers) + 1, version=4)))

    raw = json.dumps(package, ensure_ascii=False, separators=(",", ":"))
    return re.sub(r"\b[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\b", alias, raw)


class LegacyTaskTest(unittest.TestCase):
    def test_source_and_anonymization(self):
        """验证历史源字节和测试包中的脱敏副本有可复算关系。"""
        data = SOURCE.read_bytes()
        self.assertEqual(hashlib.sha256(data).hexdigest(), "8cbabafccc4d5af837e8f4e88d9a3489e44626ccbf2b1dacae57f0950e9d7133")
        fixture = FIXTURE.read_text(encoding="utf-8").strip()
        self.assertEqual(sanitize(data), fixture)
        self.assertNotIn("com.miui", fixture)
        package = json.loads(fixture)
        self.assertFalse(package["variables"])
        self.assertEqual(1, len(package["tasks"]))
        actions = package["tasks"][0]["actionManager"]["actions"]
        self.assertEqual(["MANUAL_START", "OPEN_APP", "DELAY", "SEND_TOAST"], [a["type"] for a in actions])
        self.assertEqual([13, 9, 3, 4], [len(a["pins"]) for a in actions])
        pins = {p["id"]: (a["id"], p["links"]) for a in actions for p in a["pins"]}
        self.assertEqual(29, len(pins))
        self.assertEqual(6, sum(len(links) for _, links in pins.values()))
        for key, (owner, links) in pins.items():
            for target, other in links.items():
                self.assertEqual(other, pins[target][0])
                self.assertEqual(owner, pins[target][1][key])


if __name__ == "__main__":
    unittest.main()
