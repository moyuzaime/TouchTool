# -*- coding: utf-8 -*-
"""补充生成 SettingKeys（键名与字段名一致时直接同名），并校验 SettingSaver 的引用集合。"""
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REL = "app/src/main/java/top/bogey/touch_tool/bean/save/setting/SettingSaver.java"
SAVER = ROOT / REL
KEYS = ROOT / "app/src/main/java/top/bogey/touch_tool/bean/save/setting/SettingKeys.java"

original = subprocess.check_output(["git", "show", f"HEAD:{REL}"], cwd=ROOT).decode("utf-8")

entries = []
pending = None
for line in original.split("\n"):
    comment = re.match(r'^\s*///\s*(.*)$', line)
    if comment:
        pending = comment.group(1).strip()
        continue
    match = re.match(r'^\s*public final static ([\w.]+(?:<[^;=]*>)?) (\w+) = new ([\w.]+)(?:<>)?\(\s*"([^"]*)"', line)
    if match:
        entries.append((match.group(2), match.group(4), pending or ""))
        pending = None
    elif line.strip():
        pending = None

current = SAVER.read_text(encoding="utf-8")
used = set(re.findall(r"SettingKeys\.(\w+)", current))
declared_names = {name for name, _, _ in entries}
missing = used - declared_names
extra = declared_names - used
if missing:
    raise SystemExit(f"SettingSaver 引用了未解析的键：{sorted(missing)}")
if extra:
    raise SystemExit(f"解析出的键未被引用：{sorted(extra)}")

header = """package top.bogey.touch_tool.bean.save.setting;

// 设置键的单一事实源：SettingSaver 里每个键都引用这里的常量，
// 新增设置项必须在这里登记，键名与使用方不一致由 SettingGuardTest 拦下
public class SettingKeys {
    private SettingKeys() {
    }

"""
body = []
for name, key, comment in entries:
    if comment:
        body.append(f"    /// {comment}")
    body.append(f'    public final static String {name} = "{key}";')
    body.append("")

KEYS.write_text(header + "\n".join(body).rstrip() + "\n}\n", encoding="utf-8", newline="\n")
print(f"keys: {len(entries)}，SettingSaver 引用 {len(used)} 个")
