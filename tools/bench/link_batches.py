"""T10 连线合批诊断。只复核已保存的隔离包记录。"""
import argparse
from collections import Counter
import gzip
import hashlib
import json
from pathlib import Path

import blueprint_phases as phases
from r15 import signed_quantiles

FIELDS = ("vsync", "recordings", "candidates", "solids", "gradients", "buckets", "drawPaths",
          "groupNs", "recordNs", "coveragePasses", "coverageNs", "childrenNs")
WINDOW = ("layout", "draw", "sync", "command", "gpu", "wait", "swap")
PREFIX = "INSTRUMENTATION_STATUS: r0="


def require(ok, message):
    """诊断失败不能当成有效帧或像素通过。"""
    if not ok:
        raise ValueError(message)


def pixels(row):
    """保留严格对照失败时的差异数，先确认组内复测稳定和实际分批。"""
    checks = row["comparisons"]
    require(row["n"] == 1000 and row["cards"] == 1001 and row["actual"] == row["lines"] == 64 and len(checks) == 2, "像素测试图或偏移不符")
    for c in checks:
        require(all(type(v) is int and v >= 0 for v in c.values()), "像素记录格式错误")
        area = c["width"] * c["height"]
        require(area > 0 and all(c[k] <= area for k in ("changed", "repeatOriginal", "repeatSplit")), "无效像素数")
    require(len({(c["width"], c["height"]) for c in checks}) == 1, "偏移间窗口尺寸不同")
    stable = all(c["repeatOriginal"] == c["repeatSplit"] == 0 for c in checks)
    split = all(c["originalLines"] == c["splitLines"] > 8 and c["splitCalls"] > c["originalCalls"] > 0 for c in checks)
    return dict(stable=stable, split=split, exact=stable and split and all(c["changed"] == 0 for c in checks),
                comparisons=checks)


def recordings(row):
    """行首为手势采样的帧时间。仅关联同一手势区间的录制次数，不假定每次 VSYNC 必然触发重录。"""
    require(len(row["vsync"]) == 13, "末帧或区间缺失")
    values = row["linkRecordings"]
    limit = row["linkBatch"]
    require(type(limit) is int and limit in (0, 8) and len(values) == 12, "缺少合批配置或区间")
    result = []
    for stamp, record in zip(row["vsync"][:-1], values):
        require(len(record) == len(FIELDS) and record[0] == stamp and all(type(n) is int and n >= 0 for n in record),
                "录制时间戳或字段不符")
        frame = dict(zip(FIELDS, record))
        count, solids, buckets, calls = (frame[key] for key in ("recordings", "solids", "buckets", "drawPaths"))
        require(frame["candidates"] >= solids + frame["gradients"] and 0 <= buckets <= calls <= solids
                and (buckets > 0) == (solids > 0), "颜色桶、提交或命中数量错误")
        if limit:
            require(calls * limit >= solids and calls <= buckets + (solids - buckets) // limit, "分批数越界")
        else:
            require(calls == buckets, "整批提交数不符")
        require(frame["coveragePasses"] <= count and (frame["coveragePasses"] > 0 or frame["coverageNs"] == 0),
                "遮挡计算次数与计时不符")
        require(count or not any(record[1:]), "未录制的区间出现工作量")
        result.append(frame)
    return result


def timing(path, rows):
    """使用旧报告的窗口帧对齐和截止时间检查。冲突字段不补值，不合计彼此重叠的阶段。"""
    base = phases.analyze(path)
    require(base["case"] == "T10" and base["env"]["group"] == "C" and base["coverage"] == "R7j", "需要 C 组 R7j")
    measured = any("linkBatch" in r or "linkRecordings" in r for r in rows)
    links, windows = [], []
    for row in rows:
        if measured:
            require(row.get("linkBatch") == rows[0].get("linkBatch") and "linkRecordings" in row, "批次配置不一致")
            records = recordings(row)
        if row["round"] < 0:
            continue
        matched = {m["vsync"]: m for m in phases.pan(row)[0]}
        for i, delta in enumerate(row["panFramesNs"]):
            values = matched.get(row["vsync"][i], {})
            windows.append(dict(interval=delta, **values))
            if measured:
                links.append(records[i])
    repeated = [e for s in base["alignment"][1:] for e in s["repeated"]]
    result = dict(n=base["n"], rounds=base["rounds"], intervals=base["intervals"],
                  windowComplete=base["complete"], windowNs=base["metricsNs"],
                  duplicateVsyncs=len(repeated), conflicts=dict(Counter(k for e in repeated for k in e["conflicts"])),
                  lostCallbacks=sum(s["lost"] for s in base["alignment"][1:]),
                  missingVsyncs=sum(len(s["missing"]) for s in base["alignment"][1:]),
                  extraCallbacks=sum(s["extra"] for s in base["alignment"][1:]),
                  missingTails=sum(not s["tail"] for s in base["alignment"][1:]))
    result["windowFieldsMatched"] = not any(result[k] for k in ("lostCallbacks", "missingVsyncs", "extraCallbacks",
                                                                 "missingTails")) and all(
        result["windowNs"][k]["count"] == len(windows) for k in WINDOW)
    for key, slow in (("over12ms", True), ("within12ms", False)):
        group = [w for w in windows if (w["interval"] > 12_000_000) == slow]
        result[key] = {metric: signed_quantiles(w[metric] for w in group if w.get(metric, -1) >= 0)
                       for metric in ("interval", *WINDOW)}
        if measured:
            singles = [f for w, f in zip(windows, links) if (w["interval"] > 12_000_000) == slow and f["recordings"] == 1]
            result[key]["recordedOnce"] = {k: signed_quantiles(f[k] for f in singles) for k in FIELDS[2:]}
    if not measured:
        return result
    once = [frame for frame in links if frame["recordings"] == 1]
    require(once, "没有恰好录制一次的帧")
    if rows[0]["linkBatch"]:
        require(any(frame["drawPaths"] > frame["buckets"] for frame in once), "未发生实际分批")
    work = [(f["recordings"], f["candidates"], f["solids"], f["gradients"], f["buckets"], f["coveragePasses"])
            for f in links]
    result.update(workSha256=hashlib.sha256(json.dumps(work, separators=(",", ":")).encode()).hexdigest(),
                  limit=rows[0]["linkBatch"], recordingCounts=dict(Counter(f["recordings"] for f in links)),
                  recordedOnce={key: signed_quantiles(f[key] for f in once) for key in FIELDS[2:]},
                  coverageWhenPrepared=signed_quantiles(f["coverageNs"] for f in once if f["coveragePasses"]),
                  recordingsComplete=len(once) == len(links))
    return result


def analyze(path):
    """兼容旧时间线样本。像素不一致时可保留完整的预期失败报告。"""
    data = path.read_bytes()
    raw = gzip.decompress(data) if path.suffix == ".gz" else data
    text = raw.decode("utf-8-sig")
    env, *rows = [json.loads(s[len(PREFIX):]) for s in text.splitlines() if s.startswith(PREFIX)]
    require(env["kind"] == "env" and env["model"] == "23113RKC6C" and env["group"] == "C"
            and env["canvas"] and not env["rustEnabled"] and rows, "隔离包或采样记录不符")
    lines = text.splitlines()
    status = "INSTRUMENTATION_STATUS_CODE: "
    stream = ["row" if line.startswith(PREFIX) else line[len(status):] for line in lines
              if line.startswith((PREFIX, status))]
    require(lines.count("INSTRUMENTATION_STATUS: class=top.bogey.touch_tool.ui.blueprint.BlueprintBenchTest") == 2
            and lines.count("INSTRUMENTATION_STATUS: test=blueprint") == 2, "非蓝图单方法记录")
    require(stream[:-1] == ["1"] + ["row", "2"] * (1 + len(rows)) and text.count("INSTRUMENTATION_CODE:") == 1
            and text.strip().endswith("INSTRUMENTATION_CODE: -1"), "测试缺失起始、输出或结束记录")
    if rows[0]["kind"] == "linkPixels":
        require(len(rows) == 1 and rows[0]["group"] == "C" and rows[0]["canvas"] and not rows[0]["rustEnabled"],
                "像素记录数量或执行组错误")
        result = pixels(rows[0])
        if result["exact"]:
            require(stream[-1] == "0" and text.count("OK (1 test)") == 1, "像素一致但测试未通过")
        else:
            require(stream[-1] == "-2" and "Failures: 1" in text, "像素差异未标记为失败")
    else:
        require(stream[-1] == "0", "平移采集失败")
        result = timing(path, rows)
    return dict(file=path.name, sha256=hashlib.sha256(raw).hexdigest(), env=env, **result)


def abba(reports):
    """核对独立进程的 0、8、8、0 交叉顺序、同一环境与相同探针工作量。保留各次独立分位。"""
    require([r.get("limit") for r in reports] == [0, 8, 8, 0], "按 0、8、8、0 顺序传入同一规模的四次采集")
    require(len({r["sha256"] for r in reports}) == 4, "重复日志")
    for report in reports:
        require(all(report[k] == reports[0][k] for k in ("n", "env", "rounds", "workSha256")), "对照环境或工作量漂移")
        require(report["recordingsComplete"] and report["rounds"] >= 3, "需要至少三轮且每个区间只录制一次")
    # 窗口缺样不影响独立采集的手势间隔。该次窗口分位留空，原始可用子集在单文件报告中单列。
    return [dict(file=r["file"], sha256=r["sha256"], n=r["n"], limit=r["limit"],
                 windowComplete=r["windowComplete"], duplicateVsyncs=r["duplicateVsyncs"], conflicts=r["conflicts"],
                 intervals=r["intervals"]["count"], over8_3ms=r["intervals"]["8.3ms"]["count"],
                 over12ms=r["intervals"]["12ms"]["count"], panP95Ns=r["intervals"]["p95"],
                 linkP95={k: v["p95"] for k, v in r["recordedOnce"].items()},
                 coverageWhenPrepared=r["coverageWhenPrepared"],
                 missingVsyncs=r["missingVsyncs"], lostCallbacks=r["lostCallbacks"],
                 missingTails=r["missingTails"], extraCallbacks=r["extraCallbacks"],
                 matchedCounts={k: r["windowNs"][k]["count"] for k in WINDOW},
                 windowP95Ns={k: r["windowNs"][k]["p95"] for k in WINDOW} if r["windowFieldsMatched"] else None)
            for r in reports]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    parser.add_argument("--abba", action="store_true", help="仅复核同规模 0、8、8、0 交叉计时")
    args = parser.parse_args()
    reports = [analyze(path) for path in args.logs]
    if args.abba:
        reports = abba(reports)
    print(json.dumps(reports, indent=2, ensure_ascii=False))
    if any(report.get("exact") is False for report in reports):
        raise SystemExit(1)
