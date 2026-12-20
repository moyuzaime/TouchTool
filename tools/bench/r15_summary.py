"""从 r15_matrix.py 复核后的目录导出 S6 分轮 CSV。空白为无数据，零为实测零。"""
import argparse
import csv
import json
from pathlib import Path

import r0
import r15
from r15_matrix import ORDER

CASES = tuple(k for k in r0.MATRIX if k != "T12/28800")
PAIRS = ("A-B", "B-C", "B-D", "C-E", "A-E")


def read(path):
    return json.loads(path.read_text(encoding="utf8"))


def scaled(value, scale):
    """缺测保持空白，转为百分比或毫秒时保留纳秒精度。"""
    return None if value is None else round(value * scale, 6)


def value(stats, key, q="p50"):
    return stats.get(key, {}).get(q)


def timings(group):
    """运行与首屏耗时为毫秒，速率保留基准定义的每秒操作量。"""
    metrics = group["metrics"]
    row = dict(passed=group["passed"], total=group["total"], warmup_errors=len(group["warmupErrors"]))
    for q in ("p50", "p95", "p99"):
        row[q + "_ms"] = scaled(value(metrics, "ns", q), 1e-6)
        row[q + "_toStack_ms"] = scaled(value(metrics, "toStackNs", q), 1e-6)
    for name in ("parse", "scene", "startup", "run", "wait", "vision", "firstDraw", "interactive", "fill", "search"):
        row[name + "_p50_ms"] = scaled(value(metrics, name+"Ns"), 1e-6)
    for name in ("opsPerSec", "actionsPerSec", "pinsPerSec", "views", "mounted"):
        row[name + "_p50"] = scaled(value(metrics, name), 1)
    return row


def resources(metrics, window):
    """进程绝对量和打开蓝图的有符号差值分列，Rust 已包含在 Native 内。"""
    row = dict(temp_p50_C=scaled(value(metrics, "tempTenthsC"), .1))
    for key in ("thermal", "threads", "javaBytes", "nativeBytes", "pssKiB"):
        row[key+"_p50"] = value(metrics, key)
    for key in ("javaBytes", "nativeBytes", "pssKiB"):
        row["windowDelta_"+key+"_p50"] = value(window, key)
    for key in ("gc", "gcMs", "blockingGcMs", "alloc", "cpuMs"):
        row["delta_"+key+"_p50"] = value(window, key) if window else value(metrics, "delta_"+key)
    return row


def engine(paths, diagnostics, group):
    """路径按样本计数，计划和回退按调用计数，JNI 耗时为传输上界。"""
    if (sum(paths.values()) != group["total"] or paths.get("failed", 0) != group["total"] - group["passed"]
            or set(paths) - {"java", "java-direct", "rust", "mixed", "failed"}):
        raise ValueError("运行路径与通过数不符")
    row = {k+"_samples": paths.get(k, 0) for k in ("java", "java-direct", "rust", "mixed", "failed")}
    for name in ("javaRuns", "nativeRuns", "fallbacks", "nativeErrors", "hits", "compiles"):
        row[name+"_sum"] = diagnostics.get("totals", {}).get(name)
    for name in ("jniCalls", "jniBytes", "jniNs", "handleStart", "handleEnd", "cachedBytes",
                 "rustLiveBytes", "rustPeakBytes", "rustAllocBytes", "rustFreeBytes"):
        row[name+"_p50"] = value(diagnostics, name)
    for q in ("p50", "p95"):
        row["jniUpperPct_"+q] = scaled(value(diagnostics, "jniTimePct", q), 1)
    return row


def frames(window, group):
    """T14 为连续切图，不补虚构手势。"""
    for name, stats in window["frames"].items():
        row = dict(motion=name, frames=stats["count"], repeatedVsync=stats.get("repeatedVsync") if group in "CDE" else None)
        for q in ("p50", "p95", "p99"):
            row[q+"_ms"] = scaled(stats[q], 1e-6)
        for limit in ("framePeriod", "8.3ms", "12ms", "16.7ms"):
            row["over_"+limit+"_pct"] = scaled(stats[limit]["ratio"], 100)
        yield row


def comparison(item):
    """仅导出原报告允许的性能对照，历史失败已修复也不能计算加速比。"""
    mismatch = item.get("mismatch", [])
    allowed = item["state"] == "comparable" and not mismatch
    row = dict(state=item["state"], mismatch="|".join(mismatch))
    for metric in ("ns", "startupNs", "fillNs", "opsPerSec", "actionsPerSec", "pinsPerSec"):
        delta = value(item, metric) if allowed else None
        if metric.endswith("PerSec"):
            row[metric+"_p50_x"] = scaled((delta or {}).get("multiple"), 1)
        else:
            row[metric+"_p50_reduction_pct"] = scaled((delta or {}).get("reduction"), 100)
    return row


def summarize(root, rounds):
    """只打开指定轮次，拒绝部分报告或缺失的场景。"""
    tables = {k: [] for k in ("timings", "resources", "engine", "frames", "comparisons")}
    for i in rounds:
        folder = root / str(i)
        for group in ORDER[i]:
            data = read(folder / group / "matrix.json")
            windows = read(folder / group / "windows.json")
            if set(data["groups"]) != set(CASES) or data["incomplete"] or data["missing"] != ["T12/28800"]:
                raise ValueError("短测不完整 " + str(i) + group)
            for case in CASES:
                key = dict(batch=i, group=group, scene=case)
                sample = data["groups"][case]
                if not sample["complete"]:
                    raise ValueError("样本缺失 " + case)
                tables["timings"].append(key | timings(sample))
                if sample["suite"] == "runtime":
                    diag = data.get("diagnostics", {}).get(case, {})
                    if group in "CDE" and sample["passed"] and not diag:
                        raise ValueError("缺少执行诊断 " + case)
                    tables["engine"].append(key | engine(data["paths"][case], diag, sample))
                    window = {}
                else:
                    window = windows[case]
                    motions = set() if case.startswith("T14/") else set(r15.MOTIONS)
                    if window["samples"] != sample["passed"] or set(window["frames"]) != motions:
                        raise ValueError("手势数据与矩阵不符 " + case)
                    tables["frames"].extend(key | row for row in frames(window, group))
                tables["resources"].append(key | resources(sample["metrics"], window))
        results = read(folder / "comparison.json")
        for pair in PAIRS:
            for case in CASES:
                key = dict(batch=i, pair=pair, scene=case)
                tables["comparisons"].append(key | comparison(results[pair][case]))
    return tables


def export(root, out, rounds):
    """校验完所有输入再生成 UTF-8 CSV。"""
    tables = summarize(root, rounds)
    out.mkdir(parents=True, exist_ok=True)
    for name, rows in tables.items():
        with (out / (name + ".csv")).open("w", encoding="utf8", newline="") as fp:
            writer = csv.DictWriter(fp, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)
        print(name, len(rows))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("matrix", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--batch", type=int, choices=range(len(ORDER)), help="仅导出指定轮次，默认两轮")
    args = parser.parse_args()
    export(args.matrix, args.out, range(len(ORDER)) if args.batch is None else [args.batch])
