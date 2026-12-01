# -*- coding: utf-8 -*-
"""补测压测-900 与 压测-1000（列表定位坐标已从 uidump 确认）。"""
import subprocess, time, re

SERIAL = "dae279cb"
ADB = ["adb", "-s", SERIAL]
LOAD_RE = re.compile(r"BlueprintPerf\s*:\s*load\s+(压测-\d+)\s*:\s*(\d+)\s*ms,\s*cards=(\d+)")
EXEC_RE = re.compile(r"BlueprintPerf\s*:\s*exec\s+(压测-\d+)\s*:\s*(\d+)\s*ms,\s*actions=(\d+)")

def sh(*a, t=240):
    r = subprocess.run(ADB + list(a), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=t)
    return r.stdout or ""

def tap(x, y): sh("shell", "input", "tap", str(x), str(y))
def back(): sh("shell", "input", "keyevent", "4")

def measure(n, x, y):
    sh("logcat", "-c")
    tap(x, y)
    load = None
    end = time.time() + 180
    while time.time() < end:
        m = LOAD_RE.search(sh("logcat", "-d"))
        if m and m.group(1) == f"压测-{n}":
            load = {"ms": int(m.group(2)), "cards": int(m.group(3))}
            break
        time.sleep(1)
    time.sleep(1)
    sh("logcat", "-c")
    tap(1083, 229)
    exec_r = None
    end = time.time() + 60
    while time.time() < end:
        m = EXEC_RE.search(sh("logcat", "-d"))
        if m and m.group(1) == f"压测-{n}":
            exec_r = {"ms": int(m.group(2)), "actions": int(m.group(3))}
            break
        time.sleep(1)
    back()
    return load, exec_r

# 900 在列表末尾 y≈2749；1000 在 y≈1349（排序为 …压测-1000 压测-200…压测-900）
for n, x, y in [(900, 947, 2749), (1000, 947, 1349)]:
    load, exec_r = measure(n, x, y)
    print(f"压测-{n}: load={load and load['ms']}ms(cards={load and load['cards']}) "
          f"exec={exec_r and exec_r['ms']}ms(actions={exec_r and exec_r['actions']})")
