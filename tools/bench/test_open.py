# -*- coding: utf-8 -*-
"""直接在当前任务列表点击指定坐标打开任务，监控 OOM 与加载日志。用法: python test_open.py <title> <x> <y>"""
import subprocess, time, re, sys

SERIAL = "dae279cb"
ADB = ["adb", "-s", SERIAL]

def sh(*a, t=60):
    try:
        r = subprocess.run(ADB + list(a), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=t)
        return r.stdout or ""
    except subprocess.TimeoutExpired:
        return ""

def pid_alive():
    return bool(sh("shell", "pidof", "top.bogey.touch_tool.debug").strip())


# 仅显式运行时读取参数并调用设备，允许 unittest 安全发现测试。
if __name__ == "__main__":
    TITLE = sys.argv[1]
    X, Y = int(sys.argv[2]), int(sys.argv[3])
    LOAD_RE = re.compile(r"BlueprintPerf\s*:\s*load\s+" + re.escape(TITLE) + r"\s*:\s*(\d+)\s*ms,\s*cards=(\d+)")

    sh("logcat", "-c")
    sh("shell", "input", "tap", str(X), str(Y))
    start = time.time()
    oom = False
    load = None
    while time.time() - start < 280:
        log = sh("logcat", "-d")
        if "OutOfMemoryError" in log or "Process: top.bogey.touch_tool" in log:
            oom = True
            print(f"[!] OOM/崩溃，用时 {int(time.time()-start)}s")
            for line in log.splitlines():
                if "OutOfMemoryError" in line or "FATAL" in line:
                    print("   ", line[:200])
            break
        m = LOAD_RE.search(log)
        if m:
            load = {"cards": int(m.group(2)), "ms": int(m.group(1))}
            break
        if not pid_alive():
            print(f"[!] 进程已死，用时 {int(time.time()-start)}s")
            oom = True
            break
        time.sleep(1)

    if load:
        mem = sh("shell", "dumpsys", "meminfo", "top.bogey.touch_tool.debug")
        mt = re.search(r"TOTAL PSS:\s+(\d+)", mem)
        heap = re.search(r"Java Heap:\s+(\d+)", mem)
        print(f"加载成功: {load}  PSS={mt.group(1) if mt else '?'}KB  JavaHeap={heap.group(1) if heap else '?'}KB")
    else:
        print("未完成 / OOM:", oom)
