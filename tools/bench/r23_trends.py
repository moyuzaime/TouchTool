"""R23 长测只读趋势复核。标准输出为 JSON，不连接设备，不改写采样、状态或已有报告。

单项传入由 r23.py 生成的运行目录。--live 仅预览主机已发布的前缀，不能代替最终复核。
--smoke-out 预检目录 后接 L1 至 L9 九个目录，用 r23.series 先检查顺序、同包、同机和预检。
退出码 1 表示无效或尚无可用证据，2 表示可核算预算存在超限，0 仍须审查 missingEvidence。
verifiedMinutes 只统计完整采集时长。当前工具无法核实独立功率计、亮度和供电的可比性。
"""
import argparse
from datetime import datetime
import hashlib
import json
from pathlib import Path
import statistics
import sys
import time

import business_soak
import engine_soak
import r0
import r23
from r23 import require

MIB = 1 << 20
R0 = r0.ROOT / "docs/reports/performance/R0"
DURATION = dict(canvas7=1800, logsoak=1800, **engine_soak.DURATION, soak=28800, business=28800)
ENGINE = (*engine_soak.DURATION, "business")
BASIC = ("javaBytes", "nativeBytes", "pssKiB", "threads")
SENSORS = ("tempTenthsC", "thermal", "frequencyKHz", "currentUA", "chargeUAh", "voltageMv", "plugged")
NATIVE = ("rustLive", "rustPeak", "handles", "activeRuns", "cacheBytes")
COUNTERS = ("cpuMs", "alloc", "gc", "gcMs", "blockingGcMs")


def number(row, key, minimum=0):
    """布尔值不能冒充零计数。"""
    value = row.get(key)
    require(type(value) is int and (minimum is None or value >= minimum), "计数无效 " + key)
    return value


def resources(row):
    return row.get("resources", row)


def duration(row):
    # T12 的 elapsedMs 是设备开机时间，不能用它计算第一分钟吞吐。
    return number(row, "durationMs" if row["kind"] == "soak" and "phase" not in row else "elapsedMs")


def counter(row):
    return number(row, "runs" if row["kind"] == "logsoak" else "cycles")


def sensor(res, key):
    """保留电流方向。Android 不支持的属性与未采集的 CPU 频率均记为缺测。"""
    if key not in res:
        return None
    value = number(res, key, None)
    if key == "currentUA":
        return None if value == -(1 << 31) else value
    if key == "tempTenthsC":
        return None if value == -1 else value
    return value if value >= (1 if key in ("voltageMv", "frequencyKHz") else 0) else None


def identity(status):
    """拒绝混合设备、缺失包摘要、测试与应用共用同一摘要。"""
    require(status["phase"] in DURATION and status["model"] == r23.MODEL and status["serial"] == r23.SERIAL,
            "设备或阶段不符")
    apk = status["apk"]
    require(isinstance(apk, dict) and set(apk) == {r0.PKG, r0.PKG + ".test"}
            and all(isinstance(v, str) and len(v) == 64 and not set(v) - set("0123456789abcdef")
                    for v in apk.values()) and len(set(apk.values())) == 2, "安装包摘要不符")
    run = status["run"]
    require(isinstance(run, str) and len(run) == 32 and not set(run) - set("0123456789abcdef"), "运行编号无效")


def preview(root, now):
    """只读采集器已发布序号内的完整行，允许下一行尚未刷完。不能参与验收。"""
    status = r23.read_record(r23.bounded(root / "status.json"))
    require(status["state"] == "collecting" and status["smoke"] is False and status["protocol"] == 2,
            "实时预览只读正在采集的正式记录")
    for key, timeout in (("heartbeat", 60), ("lastSample", 150)):
        require(-5 <= now - datetime.fromisoformat(status.get(key, status["started"])).timestamp() < timeout,
                "主机时间异常或失联 " + key)
    phase = status["phase"]
    identity(status)
    count = number(status, "lastIndex", -1) + 1
    require(0 < count < r23.MAX_ROWS, "尚无样本或序号越界")
    folder = "engine" if phase in engine_soak.DURATION else "" if phase == "business" else phase
    raw = r23.bounded(root / "data" / folder / (phase + ".partial"))
    lines = raw.split(b"\n")
    require(len(lines) > count, "已发布的样本尚未完整落盘")
    rows = [r23.read_record(line) for line in lines[:count]]
    previous = 0
    for i, row in enumerate(rows):
        require(number(row, "r23Pid", 1) == number(status, "devicePid", 1) and number(row, "r23Index") == i
                and row["r23Run"] == status["run"], "不同运行、重启或顺序异常")
        previous = number(row, "r23Time", previous)
    return status, rows


def verified(root):
    """调用主采集器核对负载、主机回执、双端原文与生命周期，再读取同一份设备副本。"""
    status = r23.check(root)
    identity(status)
    require(status.get("protocol") == 2 and status["smoke"] is False, "只接受正式双端记录")
    journal = r23.bounded(root / "device.jsonl")
    require(hashlib.sha256(journal).hexdigest() == status["deviceSha256"], "设备副本已变化")
    lines = journal.splitlines()
    return status, [r23.read_record(line) for line in lines[:-1]]


def timeline(phase, rows, live):
    """从分钟统计剔除独立停止、重启和结束快照，保留这些快照用于检查峰值与收尾。"""
    seconds = DURATION[phase]
    if phase == "business":
        schedule = list(business_soak.schedule(seconds, 600))
    elif phase in engine_soak.DURATION:
        schedule = [("soak", sec) for sec in range(0, seconds + 1, 60)] + [("finish", None)]
    elif phase == "canvas7":
        schedule = [(phase, None)] * 30
    else:
        schedule = [(phase, sec) for sec in range(0, seconds + 1, 60)]
    require(len(rows) <= len(schedule) if live else len(rows) == len(schedule), "分钟或结束记录数量异常")
    points = []
    for row, (kind, sec) in zip(rows, schedule):
        require(row["kind"] == kind and (sec is None or number(row, "targetSec") == sec), "缺测、错序或重复分钟")
        if kind in ("stop", "restart", "finish"):
            continue
        if phase in engine_soak.DURATION:
            require(row["phase"] == phase, "引擎负载不符")
        if phase == "canvas7":
            sec = 60 * (len(points) + 1)
        require(duration(row) >= sec * 1000, "分钟记录过早")
        points.append(row)
    return points


def check_snapshots(phase, rows):
    """进程计数只可递增。Rust 存量属于原生堆，不能再加到进程 Native 或 PSS 上。"""
    counters = engine_soak.COUNTERS if phase in ENGINE else COUNTERS
    previous = {}
    for row in rows:
        res = resources(row)
        for key in BASIC:
            number(res, key, 1)
        if phase in ENGINE:
            for key in NATIVE:
                number(res, key)
            require(res["rustLive"] <= res["rustPeak"] and number(res, "errors") == 0,
                    "Rust 资源或执行错误计数异常")
        for key in (*counters, "elapsedMs", *(("rustPeak",) if phase in ENGINE else ())):
            previous[key] = number(res, key, previous.get(key, 0))
    return counters

def intervals(phase, points, counters):
    """按每段实际工作量与经过时间算速率。画布无启动资源帧，首段只计算吞吐。"""
    output = []
    before = None if phase == "canvas7" else points[0]
    for row in points if before is None else points[1:]:
        ms = duration(row) - (duration(before) if before else 0)
        units = counter(row) - (counter(before) if before else 0)
        require(ms > 0 and units > 0, "分钟时钟或工作量未推进")
        res = resources(row)
        item = dict(minute=len(output) + 1, ms=ms, units=units, unitsPerMinute=60000 * units / ms)
        for key in (*BASIC, *NATIVE):
            if key in res:
                item[key] = res[key]
        for key in SENSORS:
            item[key] = sensor(res, key)
        if before:
            for key in counters:
                item[key] = res[key] - resources(before)[key]
            item["cpuPct"] = 100 * item["cpuMs"] / ms
            if phase in ENGINE:
                item["jniWallPct"] = item["jniNs"] / (ms * 10000)
            for key in ("activeNs", "waitNs", "drainNs", "frames", "branches", "visionNs", "records"):
                if key in row:
                    item[key] = number(row, key, number(before, key)) - before[key]
            if "activeNs" in item:
                item["activeNsPerUnit"] = item["activeNs"] / units
        if phase == "business":
            samples = row["cycleMs"]
            require(len(samples) == units and all(type(v) is int and v > 0 for v in samples), "业务周期缺测")
            item["cycleMsP95"] = r0.quantiles(samples)["p95"]
        output.append(item)
        before = row
    return output


def gauge(values):
    """保留原始单位、采样峰值和双向变化。传感器缺测不当作零。"""
    available = [v for v in values if v is not None]
    if not available:
        return None
    return dict(count=len(available), min=min(available), max=max(available), median=statistics.median(available),
                first=values[0], last=values[-1])


def window(items):
    """工作量与时间按区间累加，CPU 百分比允许多个核心同时占用。"""
    units = sum(r["units"] for r in items)
    ms = sum(r["ms"] for r in items)
    result = dict(firstMinute=items[0]["minute"], lastMinute=items[-1]["minute"], units=units,
                  elapsedMs=ms, unitsPerMinute=units * 60000 / ms)
    for key in ("cpuPct", "jniWallPct", "activeNsPerUnit", "frames", "steps", "javaBytes", "nativeBytes",
                "pssKiB", "rustLive", "threads", "handles", "activeRuns", "tempTenthsC", "thermal", "frequencyKHz"):
        sample = gauge([r.get(key) for r in items])
        if sample:
            result[key] = sample
    for key in ("gc", "gcMs", "blockingGcMs", "alloc", "cpuMs", "jniCalls", "jniBytes", "jniNs"):
        if key in items[-1]:
            result[key] = sum(r[key] for r in items if key in r)
    result["counterMinutes"] = sum("cpuMs" in r for r in items)
    return result


def trend(items):
    """比较不重叠的起末窗口，不以吞吐下降直接判定热降频或泄漏。"""
    n = min(30, len(items) // 2)
    if not n:
        return None
    head, tail = window(items[:n]), window(items[-n:])
    change = {k: tail[k]["median"] - head[k]["median"]
              for k in head.keys() & tail.keys() if isinstance(head[k], dict)}
    return dict(windowMinutes=n, first=head, last=tail, medianChange=change,
                increasingWindows=[k for k, v in sorted(change.items()) if v > 0],
                speedDropPct=100 * (1 - tail["unitsPerMinute"] / head["unitsPerMinute"]))


def t12(rows):
    """与 R0 报告一致，第 91～120、451～480 分钟分别取常规中位数，排除零时点。"""
    require(r0.verify_soak(rows), "T12 时间、循环或结果不符")
    values = [number(r, "pssKiB", 1) for r in rows]
    first = statistics.median(values[91:121])
    last = statistics.median(values[451:481])
    temp = [sensor(r, "tempTenthsC") for r in rows]
    rise = max(temp) - temp[0] if None not in temp else None
    return dict(peakKiB=max(values), hour2TailKiB=first, hour8TailKiB=last, growthKiB=last - first,
                maxRiseTenthsC=rise, cycles=rows[-1]["cycles"])


def t12_reference(env):
    """固定 R0 八小时 T12 基线。电池净电流不换算能量，缺少独立计量维持未验收。"""
    meta, rows = r0.read_suite(R0, "soak")
    require(meta["sha256"] == "f871b7e779cc3c8d0ca01cc378b430d1e5f7f459c9155a20da2943aa2453d9cc"
            and all(meta[key] == env[key] for key in ("model", "api", "abi", "density", "heapLimit")),
            "R0 负载或设备环境不符")
    return t12(rows)


def gate(actual, limit):
    return dict(actual=actual, limit=limit, passed=actual <= limit)


def review(phase, env, rows, *, live=False, minutes=False):
    """分离负载完整性、可判定预算、资源缺口与趋势。没有释放快照时不给保留量通过。"""
    require(env["kind"] == "env" and env["model"] == r23.MODEL, "环境或机型不符")
    heap = number(env, "heapLimit", 1)
    points = timeline(phase, rows, live)
    result = dict(phase=phase, preview=live, targetMinutes=DURATION[phase] // 60, samples=len(rows))
    if not points:
        require(live, "缺少分钟采样")
        return dict(result, minutes=0)
    counters = check_snapshots(phase, rows)
    samples = [resources(r) for r in rows]
    items = intervals(phase, points, counters)
    measured = {k: gauge([r[k] for r in samples]) for k in (*BASIC, *(NATIVE if phase in ENGINE else ()))}
    sensors = {k: gauge([sensor(r, k) for r in samples]) for k in SENSORS}
    first = resources(points[0])
    last = resources(points[-1])
    totals = {k: last[k] - first[k] for k in counters}
    gauges = dict(measured, **sensors)
    result.update(minutes=len(items), countersFromMinute=int(phase == "canvas7"), counters=totals,
                  resources=gauges, sensorGaps={k: len(samples) - (v["count"] if v else 0)
                                              for k, v in sensors.items() if not v or v["count"] < len(samples)},
                  hours=[window(items[i:i+60]) for i in range(0, len(items), 60)], trend=trend(items))
    if minutes:
        result["intervals"] = items
    if live:
        return result

    gates = {"javaHeapPct": gate(100 * measured["javaBytes"]["max"] / heap, 85)}
    missing = ["independentEnergy", *sorted(result["sensorGaps"])]
    if phase in ENGINE:
        release = samples[-1]
        for key in ("handles", "activeRuns", "cacheBytes"):
            require(release[key] == 0, "退出后仍有未释放资源 " + key)
        result["finish"] = {k: release[k] for k in (*BASIC, *NATIVE)}
        gates["nativeRetainedBytes"] = gate(max(0, release["nativeBytes"] - first["nativeBytes"]), 8 * MIB)
        gates["cacheBytes"] = gate(measured["cacheBytes"]["max"], 16 * MIB)
        if phase in ("parallel", "display"):
            active = number(points[-1], "activeNs", 1) - number(points[0], "activeNs")
            require(active > 0, "有效执行时间无增量")
            gates["jniActivePct"] = gate(100 * totals["jniNs"] / active, 10)
        else:
            missing.append("jniActiveDenominator")
    else:
        missing.extend(("finishSnapshot", "nativeHandles", "activeRuns", "rustAttribution"))
    if phase == "canvas7":
        for r in rows:
            number(r, "children")
            number(r, "released")
            number(r, "live")
        result.update(released=rows[-1]["released"], peakLive=max(r["live"] for r in rows))
        missing.append("initialResources")
    if phase == "logsoak":
        for r in rows:
            for k in ("highCount", "highBytes", "pending", "lost", "errors", "records", "waitNs", "activeNs"):
                number(r, k)
        missing.extend(("logPaintLatency", "logTreeCounts"))
        result.update(records=rows[-1]["records"], queuePeak=max(r["highCount"] for r in rows),
                      queueBytesPeak=max(r["highBytes"] for r in rows), drainNs=rows[-1]["drainNs"])
    if phase == "business":
        result.update(restarts=sum(r["kind"] == "restart" for r in rows),
                      businessCycleMs=r0.quantiles(t for row in points[1:] for t in row["cycleMs"]))
    if phase == "soak":
        base, current = t12_reference(env), t12(rows)
        gates["pssPeakKiB"] = gate(current["peakKiB"], base["peakKiB"] * 1.05)
        gates["pssGrowthKiB"] = gate(current["growthKiB"], 16 * 1024)
        extra = current["maxRiseTenthsC"]
        if extra is not None:
            extra -= base["maxRiseTenthsC"]
        result["t12"] = dict(reference=base, current=current, additionalPeakRiseTenthsC=extra,
                             temperatureLimitTenthsC=30, energyPer1000IncreaseLimitPct=5,
                             energyPassed=None, temperaturePassed=None)
        missing.append("matchedBrightnessAndPower")
    result.update(budgets=gates, failedBudgets=[k for k, v in gates.items() if not v["passed"]],
                  missingEvidence=missing)
    return result

def report(roots, *, smoke=None, live=False, minutes=False, now=None):
    """单项可以独立复核。九项合并必须重新通过采集器的同包、顺序与冒烟核验。"""
    require(roots and (not live or (len(roots) == 1 and not smoke)), "预览只支持单项目录")
    if smoke is not None:
        r23.series(smoke, roots)
    else:
        require(len(roots) == 1, "复核整组需要 --smoke-out 和按顺序排列的九个正式目录")
    tests = []
    for root in roots:
        status, (env, *rows) = preview(root, time.time() if now is None else now) if live else verified(root)
        result = review(status["phase"], env, rows, live=live, minutes=minutes)
        result.update(run=status["run"], devicePid=status["devicePid"], lastIndex=status["lastIndex"],
                      rawSha256=None if live else status["sha256"], apk=status["apk"],
                      deviceSha256=None if live else status["deviceSha256"],
                      receiptSha256=None if live else status["receiptSha256"])
        tests.append(result)
    return dict(scope="preview" if live else "series" if smoke else "single", phases=tests,
                verifiedMinutes=None if live else sum(t["minutes"] for t in tests),
                failedBudgets=[t["phase"] + "." + k for t in tests for k in t.get("failedBudgets", [])],
                powerConclusion=None)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("roots", type=Path, nargs="+", help="一个 R23 运行目录，或按 L1～L9 顺序排列的九个目录")
    parser.add_argument("--smoke-out", dest="smoke", type=Path, help="整组复核所需的综合业务预检目录")
    parser.add_argument("--live", action="store_true", help="仅预览已发布的采集中前缀，不计入时长或预算")
    parser.add_argument("--minutes", action="store_true", help="附上逐分钟资源及工作量差分")
    args = parser.parse_args()
    try:
        result = report(args.roots, smoke=args.smoke, live=args.live, minutes=args.minutes)
        print(json.dumps(result, ensure_ascii=False, sort_keys=True, indent=2, allow_nan=False))
    except (KeyError, IndexError, OSError, TypeError, ValueError, OverflowError, EOFError) as error:
        print("采样证据无效或尚不可用", str(error), file=sys.stderr)
        return 1
    return 2 if result["failedBudgets"] else 0


if __name__ == "__main__":
    raise SystemExit(main())
