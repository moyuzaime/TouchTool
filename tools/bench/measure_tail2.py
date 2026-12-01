# -*- coding: utf-8 -*-
"""补测 900/1000：重启应用 -> 滚动到底 -> dump 精确定位 -> 打开测量。"""
import subprocess, time, re
from lxml import etree

SERIAL = "dae279cb"
ADB = ["adb", "-s", SERIAL]
LOAD_RE = re.compile(r"BlueprintPerf\s*:\s*load\s+(压测-\d+)\s*:\s*(\d+)\s*ms,\s*cards=(\d+)")
EXEC_RE = re.compile(r"BlueprintPerf\s*:\s*exec\s+(压测-\d+)\s*:\s*(\d+)\s*ms,\s*actions=(\d+)")

def sh(*a, t=320):
    r = subprocess.run(ADB + list(a), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=t)
    return r.stdout or ""

def tap(x, y): sh("shell", "input", "tap", str(int(x)), str(int(y)))
def back(): sh("shell", "input", "keyevent", "4")
def swipe(x1,y1,x2,y2): sh("shell", "input", "swipe", str(x1),str(y1),str(x2),str(y2),"300")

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

def wait_log(regex, name, timeout):
    end = time.time() + timeout
    while time.time() < end:
        m = regex.search(sh("logcat", "-d"))
        if m and m.group(1) == name:
            return m
        time.sleep(1)
    return None

def measure(n):
    # 滚动到底：先滚 8 次
    for _ in range(8):
        swipe(720, 2200, 720, 700)
        time.sleep(0.4)
    # dump 找坐标
    c = None
    for _ in range(6):
        c = center_of(dump(), f"压测-{n}")
        if c and 200 < c[1] < 2950:
            break
        swipe(720, 2200, 720, 1600)  # 小幅回滚
        time.sleep(0.4)
    if not c:
        print(f"压测-{n}: 未定位到卡片")
        return
    print(f"压测-{n}: 定位到 {c}，打开并测量加载...")
    sh("logcat", "-c")
    tap(*c)
    m = wait_log(LOAD_RE, f"压测-{n}", 300)
    load = {"ms": int(m.group(2)), "cards": int(m.group(3))} if m else None
    print(f"  加载完成: {load}")
    time.sleep(1)
    sh("logcat", "-c")
    tap(1083, 229)
    m = wait_log(EXEC_RE, f"压测-{n}", 60)
    exec_r = {"ms": int(m.group(2)), "actions": int(m.group(3))} if m else None
    print(f"  执行完成: {exec_r}")
    back()
    time.sleep(1)
    return load, exec_r

# 重启进入任务列表
sh("shell", "monkey", "-p", "top.bogey.touch_tool.debug", "-c", "android.intent.category.LAUNCHER", "1")
time.sleep(3)

for n in (900, 1000):
    r = measure(n)
    if r:
        load, exec_r = r
        print(f"RESULT 压测-{n}: load={load and load['ms']}ms(cards={load and load['cards']}) "
              f"exec={exec_r and exec_r['ms']}ms(actions={exec_r and exec_r['actions']})")
