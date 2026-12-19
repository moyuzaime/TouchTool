# -*- coding: utf-8 -*-
"""验证优化后 1000 张卡是否仍 OOM：打开压测-1000，监控 load 日志与 OOM。"""
import subprocess, time, re
import xml.etree.ElementTree as etree

SERIAL = "dae279cb"
ADB = ["adb", "-s", SERIAL]

def sh(*a, t=120):
    try:
        r = subprocess.run(ADB + list(a), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=t)
        return r.stdout or ""
    except subprocess.TimeoutExpired:
        return ""

def tap(x, y): sh("shell", "input", "tap", str(int(x)), str(int(y)))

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

def pid_alive():
    return bool(sh("shell", "pidof", "top.bogey.touch_tool.debug").strip())


# 仅显式运行时读取参数并调用设备，允许 unittest 安全发现测试。
if __name__ == "__main__":
    LOAD_RE = re.compile(r"BlueprintPerf\s*:\s*load\s+压测-(\d+)\s*:\s*(\d+)\s*ms,\s*cards=(\d+)")

    sh("shell", "monkey", "-p", "top.bogey.touch_tool.debug", "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(3)

    c = None
    for _ in range(10):
        c = center_of(dump(), "压测-1000")
        if c and 200 < c[1] < 2950:
            break
        sh("shell", "input", "swipe", "720", "1800", "720", "1100", "300")
        time.sleep(0.4)

    print("定位 压测-1000:", c)
    if not c:
        print("未定位到")
    else:
        sh("logcat", "-c")
        tap(*c)
        start = time.time()
        oom = False
        load = None
        while time.time() - start < 280:
            log = sh("logcat", "-d")
            if "OutOfMemoryError" in log or "Process: top.bogey.touch_tool" in log:
                oom = True
                print(f"[!] 进程 OOM/崩溃，用时 {int(time.time()-start)}s")
                for line in log.splitlines():
                    if "OutOfMemoryError" in line or "FATAL" in line or "Process: top" in line:
                        print("   ", line[:180])
                break
            m = LOAD_RE.search(log)
            if m:
                load = {"cards": int(m.group(3)), "ms": int(m.group(2))}
                break
            if not pid_alive():
                print(f"[!] 进程已死（无崩溃日志），用时 {int(time.time()-start)}s")
                oom = True
                break
            time.sleep(1)
        print("加载结果:", load, "OOM:", oom)
