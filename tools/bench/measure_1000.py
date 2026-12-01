# -*- coding: utf-8 -*-
"""极简补测：压测-1000（列表靠前，不需滚动）。"""
import subprocess, time, re
from lxml import etree

SERIAL = "dae279cb"
ADB = ["adb", "-s", SERIAL]
LOAD_RE = re.compile(r"BlueprintPerf\s*:\s*load\s+压测-1000\s*:\s*(\d+)\s*ms,\s*cards=(\d+)")
EXEC_RE = re.compile(r"BlueprintPerf\s*:\s*exec\s+压测-1000\s*:\s*(\d+)\s*ms,\s*actions=(\d+)")

def sh(*a, t=300):
    r = subprocess.run(ADB + list(a), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=t)
    return r.stdout or ""

def tap(x, y): sh("shell", "input", "tap", str(int(x)), str(int(y)))
def back(): sh("shell", "input", "keyevent", "4")

def dump():
    sh("shell", "uiautomator", "dump", "/sdcard/u.xml")
    return sh("shell", "cat", "/sdcard/u.xml")

def center_of(xml, text):
    try:
        root = etree.fromstring(xml.encode("utf-8"))
    except Exception:
        return None
    for node in root.iter("node"):
        if node.get("text") == text:
            b = node.get("bounds") or ""
            m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", b)
            if m:
                x1,y1,x2,y2 = map(int, m.groups())
                return (x1+x2)//2, (y1+y2)//2
    return None

# 重启进入任务列表
sh("shell", "monkey", "-p", "top.bogey.touch_tool.debug", "-c", "android.intent.category.LAUNCHER", "1")
time.sleep(3)

c = None
for _ in range(8):
    c = center_of(dump(), "压测-1000")
    if c and 200 < c[1] < 2950:
        break
    sh("shell", "input", "swipe", "720", "1800", "720", "1000", "300")
    time.sleep(0.4)

print("定位 压测-1000:", c)
if c:
    sh("logcat", "-c")
    tap(*c)
    load = None
    end = time.time() + 240
    while time.time() < end:
        m = LOAD_RE.search(sh("logcat", "-d"))
        if m:
            load = {"ms": int(m.group(1)), "cards": int(m.group(2))}
            break
        time.sleep(1)
    print("加载:", load)
    time.sleep(1)
    sh("logcat", "-c")
    tap(1083, 229)
    exec_r = None
    end = time.time() + 60
    while time.time() < end:
        m = EXEC_RE.search(sh("logcat", "-d"))
        if m:
            exec_r = {"ms": int(m.group(1)), "actions": int(m.group(2))}
            break
        time.sleep(1)
    print("执行:", exec_r)
    print(f"RESULT 压测-1000: load={load and load['ms']}ms(cards={load and load['cards']}) "
          f"exec={exec_r and exec_r['ms']}ms(actions={exec_r and exec_r['actions']})")
