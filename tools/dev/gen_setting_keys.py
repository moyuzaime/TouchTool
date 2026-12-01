# -*- coding: utf-8 -*-
"""一次性生成 SettingKeys 并改写 SettingSaver 的键字面量（开发工具，保留在 tools/dev 下备查）。"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SAVER = ROOT / "app/src/main/java/top/bogey/touch_tool/bean/save/setting/SettingSaver.java"
KEYS = ROOT / "app/src/main/java/top/bogey/touch_tool/bean/save/setting/SettingKeys.java"

DECL = re.compile(r'^(?P<indent>\s*)public final static (?P<type>[\w.]+(?:<[^;=]*>)?) (?P<name>\w+) =\s*$|'
                  r'^(?P<indent2>\s*)public final static (?P<type2>[\w.]+(?:<[^;=]*>)?) (?P<name2>\w+) = new [\w.]+\(\s*"(?P<key>[^"]*)"')
COMMENT = re.compile(r'^\s*///\s*(.*)$')

text = SAVER.read_text(encoding="utf-8")
lines = text.split("\n")

entries = []          # (name, key, comment)
out = []
pending_comment = None

for line in lines:
    comment_match = COMMENT.match(line)
    if comment_match:
        pending_comment = comment_match.group(1).strip()
        out.append(line)
        continue

    match = re.match(r'^(\s*)public final static ([\w.]+(?:<[^;=]*>)?) (\w+) = new ([\w.]+)(?:<>)?\(\s*"([^"]*)"', line)
    if match:
        indent, type_name, name, ctor, key = match.groups()
        entries.append((name, key, pending_comment or ""))
        line = line.replace(f'"{key}"', f'SettingKeys.{name}', 1)
        pending_comment = None
    elif line.strip():
        pending_comment = None

    out.append(line)

SAVER.write_text("\n".join(out), encoding="utf-8", newline="\n")

header = """package top.bogey.touch_tool.bean.save.setting;

// 设置键的单一事实源：SettingSaver 里每个键都引用这里的常量，
// 键名不一致由 SettingGuardTest 拦下（新增设置项必须在这里登记）
public class SettingKeys {
    private SettingKeys() {
    }

"""
body = []
for name, key, comment in entries:
    if comment:
        body.append(f"    /// {comment}")
    if name == key:
        body.append(f'    public final static String {name} = "{key}";')
    else:
        body.append(f'    public final static String {name} = "{key}";')
    body.append("")

KEYS.write_text(header + "\n".join(body).rstrip() + "\n}\n", encoding="utf-8", newline="\n")
print(f"keys: {len(entries)}")
for name, key, comment in entries:
    print(f"  {name} = {key}")
