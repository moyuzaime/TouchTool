"""对照 test 的固定提交核账。只检查范围，不把 P0 演示计作业务实现。"""
import csv
import io
import re
import subprocess
import sys
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[2]
BASE = "916b6566d6b96f29a72424024302eabd56261853"
BEAN = "app/src/main/java/top/bogey/touch_tool/bean/"
OUTPUT = Path(__file__).with_name("baseline.csv")


def original(path):
    """读取基线，避免把重构过程中的删除误判为验收范围变化。"""
    return subprocess.check_output(["git", "show", f"{BASE}:{path}"], cwd=ROOT).decode()


def check(group, source, rows, count):
    """检查漏项、额外项和重复项。"""
    keys = [row[0] for row in rows]
    if sorted(source) != sorted(keys) or len(set(keys)) != count or len(keys) != count:
        raise ValueError(f"{group} 数量或标识不符 {len(keys)} / {count} {set(source) ^ set(keys)}")
    print(group, count)
    return [(group, *row) for row in rows]


def collect():
    """将验收文档中的条目映射到基线源码。"""
    features = (ROOT / "docs/Rust重构功能验收表.md").read_text("utf8")
    actions = (ROOT / "docs/重写动作验收表.md").read_text("utf8")
    action_ids = re.findall(r"new ActionInfo\(ActionType\.(\w+),", original(BEAN + "action/ActionInfo.java"))
    rows = re.findall(r"^\| (\w+) \| \[([^]]+)\].*? \| `([^`]+)` \| [BRE] \| (.+) \|$", actions, re.M)
    if len({r[2] for r in rows}) != 242:
        raise ValueError("新版动作标识重复")
    result = check("动作", action_ids, rows, 242)
    settings = re.findall(r"SettingDef<\w+> (\w+) = new", original(BEAN + "save/setting/SettingKeys.java"))
    rows = [(k, use, "", "默认值、修改、重启与重置") for k, use in re.findall(
        r"^\| [^|]+ \| `(\w+)` \| ([^|]+) \|", features.split("## 四、")[1], re.M)]
    result += check("设置", settings, rows, 99)
    pins = [".".join(v) for v in re.findall(r"new PinInfo\(PinType\.(\w+), PinSubType\.(\w+)", original(BEAN + "pin/PinInfo.java"))]
    rows = [(key, widget, "", "连线、编辑与重开，自定义 " + custom) for key, widget, custom in
            re.findall(r"^\| `(\w+\.\w+)` \| `(\w+)` \| (是|否) \|", features, re.M)]
    result += check("针脚", pins, rows, 42)
    manifest = ElementTree.fromstring(original("app/src/main/AndroidManifest.xml"))
    components = [e.get("{http://schemas.android.com/apk/res/android}name") for e in manifest.find("application")
                  if e.tag in ("activity", "receiver", "service", "provider")]
    rows = [(k, kind, "", expected) for kind, k, expected in re.findall(
        r"^\| (\w+) \| `([^`]+)` \| (.+) \|$", features.split("## 二、")[1].split("## 三、")[0], re.M)]
    result += check("系统组件", components, rows, 28)
    rows = [(k, stage, "", expected) for k, stage, expected in re.findall(
        r"^\| (U\d+) \| (.+?) \| (.+) \|$", features, re.M)]
    result += check("产品场景", [f"U{i:02}" for i in range(1, 21)], rows, 20)
    return result


if __name__ == "__main__":
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow("类别 基线ID 用途或阶段 新ID 验收预期".split())
    writer.writerows(collect())
    if sys.argv[1:] == ["--write"]:
        OUTPUT.write_bytes(buf.getvalue().encode("utf-8-sig"))
    elif OUTPUT.read_text("utf-8-sig") != buf.getvalue():
        sys.exit("验收基线漂移，请人工复核后使用 --write")
