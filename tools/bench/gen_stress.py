# -*- coding: utf-8 -*-
"""通过设置页调试入口生成压测任务。用法: python gen_stress.py <N>"""
import subprocess, time, re, sys
from lxml import etree

SERIAL = "dae279cb"
ADB = ["adb", "-s", SERIAL]
N = int(sys.argv[1])
VER_RE = re.compile(r"\d{6}_\d{4}\(\d+\)")

def sh(*a, t=90):
    try:
        r = subprocess.run(ADB + list(a), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=t)
        return r.stdout or ""
    except subprocess.TimeoutExpired:
        return ""

def dump():
    sh("shell", "uiautomator", "dump", "/sdcard/g.xml")
    return sh("shell", "cat", "/sdcard/g.xml")

def find(xml, pred):
    try:
        root = etree.fromstring(xml.encode("utf-8"))
    except Exception:
        return None
    for node in root.iter("node"):
        if pred(node):
            b = node.get("bounds") or ""
            m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", b)
            if m:
                x1,y1,x2,y2 = map(int, m.groups())
                return (x1+x2)//2, (y1+y2)//2
    return None

def tap(x, y): sh("shell", "input", "tap", str(int(x)), str(int(y)))

def long_press(x, y, ms=1800):
    sh("shell", "input", "motionevent", "DOWN", str(int(x)), str(int(y)))
    time.sleep(ms/1000.0)
    sh("shell", "input", "motionevent", "UP", str(int(x)), str(int(y)))

# 设置 tab
tap(1200, 3032); time.sleep(1)
xml = dump()
ver = find(xml, lambda n: VER_RE.search(n.get("text") or ""))
print("版本号", ver)
if not ver:
    print("找不到版本号"); sys.exit(1)
long_press(*ver); time.sleep(1)
xml = dump()
btn = find(xml, lambda n: n.get("text") == "生成压力任务")
print("生成按钮", btn)
if not btn:
    print("找不到生成按钮"); sys.exit(1)
tap(*btn); time.sleep(0.8)
xml = dump()
inp = find(xml, lambda n: (n.get("class") or "").endswith("EditText"))
print("输入框", inp)
if not inp:
    print("找不到输入框"); sys.exit(1)
tap(*inp); time.sleep(0.3)
sh("shell", "input", "text", str(N)); time.sleep(0.3)
xml = dump()
save = find(xml, lambda n: n.get("text") == "保存")
print("保存", save)
tap(*save)
time.sleep(2)
print(f"已生成 压测-{N}")
