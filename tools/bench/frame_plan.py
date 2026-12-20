"""R16 控制帧短测正反顺序复核。打印开减关的带符号差值，不自动判定发布收益。"""
import argparse
from collections import Counter
import gzip
import json
from pathlib import Path
import re

from engine_report import require
from r0 import quantiles


ORDERS = ("off-on", "on-off")
SWITCHES = (False, True, True, False)
CASES = {"framePlan": "cache", "frameSnapshot": "reuse"}
TRIALS = {"frameCopy": "compact", "frameLayout": "layout"}
COPY_COUNTERS = ("javaBytes", "nativeBytes", "pssKiB", "gc", "gcMs", "blockingGcMs")


def summarize(rows, kind):
    """两种顺序单列，保留各段资源、编译与 JNI 计数。"""
    flag = TRIALS[kind] if kind in TRIALS else CASES[kind]
    require([row.get("block") for row in rows] == list(range(4)), kind + " 区段缺失、重复或错序")
    blocks = []
    for i, row in enumerate(rows):
        enabled = SWITCHES[i]
        require(row.get(flag) is enabled and row.get("order") == ORDERS[i // 2] and not row.get("error"),
                kind + " 开关与采集顺序不符")
        times = row["runNs"]
        require(len(times) == 100 and all(type(t) is int and t > 0 for t in times) and row["alloc"] >= 0,
                kind + " 轮数、时间或 ART 计数缺失")
        if kind == "frameSnapshot":
            require(row["payload"] == rows[0]["payload"] > 0 and 0 <= row["scratchBytes"] <= 16 * 1024
                    and (row["scratchBytes"] > 0) == enabled, "快照长度或编码表容量不符")
        else:
            cached = kind == "frameCopy" or enabled
            require(row["cache"] is cached and row["hits"] == (100 if cached else 0)
                    and row["hits"] + row["compiles"] == 100
                    and 0 <= row["cachedBytes"] <= 16 * 1024 ** 2 and (row["cachedBytes"] > 0) == cached,
                    "控制帧编译、命中或计划预算不符")
            require(row["coldPrepareNs"] >= row["coldCompileNs"] > 0 and row["prepareNs"] > 0
                    and row["prepareNs"] >= row["compileNs"] >= 0 and (row["compileNs"] == 0) == cached
                    and min(row["jniNs"], row["jniCalls"], row["bytes"]) > 0, "准备或 JNI 计数不符")
            require(all(0 <= row["before"][k] <= row["after"][k] for k in ("gc", "gcMs", "elapsedMs")),
                    "GC 或进程时间计数异常")
        block = dict(row, runNs=quantiles(times))
        if kind == "frameCopy":
            require(row.get("copies") == (100 if enabled else 0)
                    and all(row[key] == rows[0][key] for key in ("cachedBytes", "jniCalls", "bytes")),
                    "固定图副本计数、版本大小或 JNI 工作量不同")
        if kind == "frameLayout":
            require(row.get("layoutHits") == row["hits"] and row.get("copies") == 0
                    and row.get("compact") is False and row["jniCalls"] == rows[0]["jniCalls"]
                    and all(row[k] == rows[1 if enabled else 0][k] for k in ("cachedBytes", "bytes")),
                    "只读槽位命中、缓存大小、探针开关或 JNI 工作量不符")
        if kind in TRIALS:
            before, after = row["before"], row["after"]
            require(all(before.get(k, -1) > 0 and after.get(k, -1) > 0 for k in COPY_COUNTERS[:3])
                    and 0 <= before.get("blockingGcMs", -1) <= after.get("blockingGcMs", -1),
                    "副本组内存采集缺失或 GC 时间回退")
            block["resourceDelta"] = {k: after[k] - before[k] for k in COPY_COUNTERS}
        blocks.append(block)
    deltas = {}
    for order, off, on in zip(ORDERS, (blocks[0], blocks[3]), (blocks[1], blocks[2])):
        delta = {k + "Ns": on["runNs"][k] - off["runNs"][k] for k in ("p50", "p95", "p99", "max")}
        fields = ("alloc", "prepareNs", "compileNs", "jniCalls", "jniNs", "bytes") if kind != "frameSnapshot" else ("alloc",)
        delta.update({k: on[k] - off[k] for k in fields})
        if kind in TRIALS:
            delta.update({k: on["resourceDelta"][k] - off["resourceDelta"][k] for k in COPY_COUNTERS})
        deltas[order] = delta
    return dict(blocks=blocks, onMinusOff=deltas)


def read_run(path):
    """只收完整的一次 instrumentation，保留全部状态行。"""
    data = path.read_bytes()
    if path.suffix == ".gz":
        data = gzip.decompress(data)
    lines = data.decode("utf-16" if data.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig").splitlines()
    tests = [int(m[1]) for line in lines if (m := re.fullmatch(r"OK \((\d+) tests?\)", line))]
    status = [int(line.split(": ", 1)[1]) for line in lines if line.startswith("INSTRUMENTATION_STATUS_CODE: ")]
    require(lines.count("INSTRUMENTATION_CODE: -1") == 1 and len(tests) == 1 and tests[0] > 0
            and [s for s in status if s != 2] == [1, 0] * tests[0]
            and not any("FAILURES!!!" in line or "INSTRUMENTATION_FAILED:" in line for line in lines),
            "测试失败、中断或混入多次采集")
    rows = [json.loads(line.split("=", 1)[1]) for line in lines if line.startswith("INSTRUMENTATION_STATUS: r0=")]
    require(status.count(2) == len(rows), "分项样本状态数量不符")
    return tests[0], rows


def analyze(path, copy_only=False, layout_only=False):
    tests, rows = read_run(path)
    counts = Counter(r["kind"] for r in rows)
    # 保留原帧计划和快照联合验收，也允许显式复核只跑完整控制帧测试类的采集。
    require(not (copy_only and layout_only), "副本试验和只读槽位试验只能指定一个必需项目")
    kinds = ["frameLayout"] if layout_only else ["frameCopy"] if copy_only else list(CASES)
    for trial in TRIALS:
        if trial not in kinds and counts[trial]:
            kinds.append(trial)
    if (copy_only or layout_only) and counts["framePlan"]:
        kinds.append("framePlan")
    return dict(tests=tests, counts=counts,
                **{kind: summarize([r for r in rows if r["kind"] == kind], kind) for kind in kinds})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--copy-only", action="store_true", help="只要求固定图副本试验，允许没有快照分项")
    parser.add_argument("--layout-only", action="store_true", help="要求只读槽位与常规路径直接对照，允许没有快照分项")
    args = parser.parse_args()
    print(json.dumps(analyze(args.log, args.copy_only, args.layout_only), indent=2))
