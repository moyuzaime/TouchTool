# -*- coding: utf-8 -*-
"""点击助手Debug 压力任务批量压测：100~1000 张卡，步进 100。

流程（每档 N）：
  1) 设置页长按版本号 -> 线程状态弹窗 -> 生成压力任务 -> 输入 N -> 保存
  2) 切到任务页，找到「压测-N」卡片并点击打开
  3) 清 logcat，等待 BlueprintPerf "load 压测-N" 日志 => 加载耗时
  4) 点蓝图顶部「运行」按钮，等待 BlueprintPerf "exec 压测-N" 日志 => 执行耗时
  5) 返回任务列表
最后输出对比表（Markdown + CSV）。
"""
import subprocess
import time
import re
import sys
import json
from lxml import etree

SERIAL = "dae279cb"
ADB = ["adb", "-s", SERIAL]

LOAD_RE = re.compile(r"BlueprintPerf\s*:\s*load\s+(压测-\d+)\s*:\s*(\d+)\s*ms,\s*cards=(\d+)")
EXEC_RE = re.compile(r"BlueprintPerf\s*:\s*exec\s+(压测-\d+)\s*:\s*(\d+)\s*ms,\s*actions=(\d+)")
VER_RE = re.compile(r"\d{6}_\d{4}\(\d+\)")


def sh(*args, timeout=90):
    r = subprocess.run(ADB + list(args), capture_output=True, text=True,
                       encoding="utf-8", errors="replace", timeout=timeout)
    return r.stdout or ""


def tap(x, y):
    sh("shell", "input", "tap", str(int(x)), str(int(y)))


def long_press(x, y, ms=1800):
    sh("shell", "input", "motionevent", "DOWN", str(int(x)), str(int(y)))
    time.sleep(ms / 1000.0)
    sh("shell", "input", "motionevent", "UP", str(int(x)), str(int(y)))


def back():
    sh("shell", "input", "keyevent", "4")


def text_input(s):
    # 数字直接 input text；中文走剪贴板。这里只需数字
    sh("shell", "input", "text", s)


def dump_xml():
    sh("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    return sh("shell", "cat", "/sdcard/ui.xml")


def parse(xml):
    try:
        return etree.fromstring(xml.encode("utf-8"))
    except Exception:
        return None


def find_center(root, text=None, text_re=None, desc=None, cls=None):
    if root is None:
        return None
    for node in root.iter("node"):
        t = node.get("text") or ""
        d = node.get("content-desc") or ""
        c = node.get("class") or ""
        ok = True
        if text is not None and t != text:
            ok = False
        if text_re is not None and not text_re.search(t):
            ok = False
        if desc is not None and d != desc:
            ok = False
        if cls is not None and c != cls:
            ok = False
        if not ok:
            continue
        b = node.get("bounds") or ""
        m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", b)
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def wait_for_node(finder, timeout=8, interval=0.5):
    end = time.time() + timeout
    while time.time() < end:
        c = finder(parse(dump_xml()))
        if c:
            return c
        time.sleep(interval)
    return None


def gen_task(n):
    """在设置页生成「压测-N」任务"""
    # 长按版本号
    ver = wait_for_node(lambda r: find_center(r, text_re=VER_RE), timeout=8)
    if not ver:
        print(f"  [!] 找不到版本号，跳过 {n}")
        return False
    long_press(*ver)
    time.sleep(1.0)
    # 点「生成压力任务」
    btn = wait_for_node(lambda r: find_center(r, text="生成压力任务"), timeout=8)
    if not btn:
        print(f"  [!] 找不到「生成压力任务」按钮，跳过 {n}")
        return False
    tap(*btn)
    time.sleep(0.8)
    # 聚焦输入框（EditText）
    inp = wait_for_node(lambda r: find_center(r, cls="android.widget.EditText"), timeout=8)
    if not inp:
        print(f"  [!] 找不到数量输入框，跳过 {n}")
        return False
    tap(*inp)
    time.sleep(0.3)
    text_input(str(n))
    time.sleep(0.3)
    # 点「保存」
    save = wait_for_node(lambda r: find_center(r, text="保存"), timeout=8)
    if not save:
        print(f"  [!] 找不到保存按钮，跳过 {n}")
        return False
    tap(*save)
    time.sleep(1.5)
    return True


def open_task(n):
    """在任务页滚动找到「压测-N」并点击打开"""
    title = f"压测-{n}"
    for _ in range(12):
        c = find_center(parse(dump_xml()), text=title)
        if c and 200 < c[1] < 3000:
            tap(*c)
            return True
        # 向上滚动任务列表
        sh("shell", "input", "swipe", "720", "2200", "720", "700", "400")
        time.sleep(0.5)
    return False


def grab_load(n):
    """点击任务后抓加载耗时"""
    sh("logcat", "-c")
    if not open_task(n):
        print(f"  [!] 找不到任务卡「压测-{n}」")
        return None
    end = time.time() + 150
    while time.time() < end:
        log = sh("logcat", "-d")
        m = LOAD_RE.search(log)
        if m:
            return {"title": m.group(1), "ms": int(m.group(2)), "cards": int(m.group(3))}
        time.sleep(0.5)
    return None


def grab_exec(n):
    """点运行后抓执行耗时"""
    sh("logcat", "-c")
    # 蓝图顶部运行按钮（顶栏位置固定）
    tap(1083, 229)
    end = time.time() + 60
    while time.time() < end:
        log = sh("logcat", "-d")
        m = EXEC_RE.search(log)
        if m and m.group(1) == f"压测-{n}":
            return {"title": m.group(1), "ms": int(m.group(2)), "actions": int(m.group(3))}
        time.sleep(0.5)
    return None


def goto_tasks_tab():
    # 底部「任务」标签
    tap(240, 3032)
    time.sleep(1.0)


def goto_settings_tab():
    tap(1200, 3032)
    time.sleep(1.0)


def main():
    counts = list(range(100, 1001, 100))
    # 任务已在上一轮生成（100~1000 各一档），这里只做测量，避免重复生成
    results = []
    for n in counts:
        print(f"== 压测-{n} ==")
        goto_tasks_tab()
        load = grab_load(n)
        time.sleep(0.5)
        exec_r = grab_exec(n) if load else None
        back()  # 返回任务列表
        time.sleep(0.8)
        results.append({
            "count": n,
            "load_ms": load["ms"] if load else None,
            "load_cards": load["cards"] if load else None,
            "exec_ms": exec_r["ms"] if exec_r else None,
            "exec_actions": exec_r["actions"] if exec_r else None,
        })
        print(f"  加载={load['ms'] if load else '?'}ms(cards={load['cards'] if load else '?'}) "
              f"执行={exec_r['ms'] if exec_r else '?'}ms(actions={exec_r['actions'] if exec_r else '?'})")

    print("\n" + "=" * 60)
    print("对比结果（Markdown）")
    print("=" * 60)
    print("| 卡片数 | 加载耗时(ms) | 执行耗时(ms) | 加载卡片数 | 执行动作数 |")
    print("|---|---|---|---|---|---|")
    for r in results:
        print(f"| {r['count']} | {r['load_ms']} | {r['exec_ms']} | {r['load_cards']} | {r['exec_actions']} |")

    # 存 JSON / CSV
    with open("stress_bench_result.json", "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    with open("stress_bench_result.csv", "w", encoding="utf-8") as f:
        f.write("count,load_ms,exec_ms,load_cards,exec_actions\n")
        for r in results:
            f.write(f"{r['count']},{r['load_ms']},{r['exec_ms']},{r['load_cards']},{r['exec_actions']}\n")
    print("\n结果已写入 stress_bench_result.json / .csv")


if __name__ == "__main__":
    main()
