"""复核 K70 隔离包的蓝图分段诊断。正式 T09/T10 继续使用原始矩阵。"""
import argparse
import gzip
import json
from pathlib import Path

from r15 import frames, signed_quantiles


POINTS = ("before", "window", "read", "parse", "scene", "fill", "interactive", "detach", "idle")
METRICS = ("vsync", "intended", "wait", "input", "animation", "layout", "draw", "sync",
           "command", "swap", "gpu", "total", "deadline")


def memory(row):
    """先做单轮内的差分，再按轮统计。保留自然回收产生的负数。"""
    points = row["memory"]
    if [p["phase"] for p in points] != list(POINTS):
        raise ValueError("分段快照缺失或乱序")
    result = {}
    for a, b in zip(points, points[1:]):
        if not (0 < a["probeNs"] <= b["atNs"] - a["atNs"] and 0 < b["probeNs"]
                and 0 <= a["alloc"] <= a["afterAlloc"] <= b["alloc"] <= b["afterAlloc"]):
            raise ValueError("分段时间或分配计数无效")
        stats = {k: b[k] - a[k] for k in ("pssKiB", "graphicsKiB", "javaBytes", "nativeBytes",
                                          "gc", "gcMs", "blockingGcMs")}
        if any(a[k] < 0 or b[k] < 0 for k in stats) or any(stats[k] < 0 for k in ("gc", "gcMs", "blockingGcMs")):
            raise ValueError("资源或 GC 计数异常")
        stats.update(alloc=b["alloc"] - a["afterAlloc"], probeNs=b["probeNs"],
                     spanNs=b["atNs"] - a["atNs"] - a["probeNs"])
        result[b["phase"]] = stats
    return result


def pan(row):
    """仅按实际 VSYNC 等值关联，末帧用于定位第十二个间隔。"""
    stamps = row["vsync"]
    if (len(stamps) != 13 or sorted(set(stamps)) != stamps or stamps[0] <= 0
            or [b - a for a, b in zip(stamps, stamps[1:])] != row["panFramesNs"]):
        raise ValueError("VSYNC 和平移记录不一致")
    records = {}
    for index, values in enumerate(row["frameMetrics"]):
        if (len(values) != len(METRICS) or any(type(v) is not int for v in values)
                or not stamps[0] <= values[0] <= stamps[-1]):
            raise ValueError("窗口记录格式无效")
        records.setdefault(values[0], []).append(index)
    if row["lostMetrics"] < 0 or len(row["frameMetrics"]) > 64:
        raise ValueError("窗口回调或丢帧计数无效")

    # 同一 VSYNC 可能收到多条回调。逐项取一致值，不用先到、后到或较快的样本替代冲突项。
    matched, callbacks, repeated, extras = [], [], [], []
    for stamp, indices in records.items():
        group = [dict(zip(METRICS, row["frameMetrics"][i])) for i in indices]
        conflicts = {k: [m[k] for m in group] for k in METRICS if len({m[k] for m in group}) > 1}
        if len(indices) > 1:
            repeated.append(dict(vsync=stamp, rows=indices, conflicts=conflicts))
        if stamp not in stamps:
            extras.extend(indices)
        elif stamp != stamps[-1]:
            callbacks.extend(group)
            matched.append({k: v for k, v in group[0].items() if k not in conflicts})
    return matched, callbacks, dict(
        round=row["round"], matched=len(matched), lost=row["lostMetrics"],
        missing=[i for i, t in enumerate(stamps[:-1]) if t not in records],
        received=len(row["frameMetrics"]), matchedCallbacks=len(callbacks), repeated=repeated,
        extra=len(extras), extraRows=extras, tail=stamps[-1] in records, tailRows=records.get(stamps[-1], []))


def preferred(row):
    """系统首选时间线独立核验，尾帧只检查对齐，不参与预算分位数。"""
    entries = row["preferredTimeline"]
    if not isinstance(entries, list) or len(entries) != len(row["vsync"]):
        raise ValueError("首选时间线缺帧")
    previous = -1
    for stamp, entry in zip(row["vsync"], entries):
        if (not isinstance(entry, list) or len(entry) != 4 or any(type(v) is not int for v in entry)
                or entry[0] != stamp or entry[1] <= previous or not stamp < entry[2] <= entry[3]):
            raise ValueError("首选时间线错位或时间无效")
        previous = entry[1]
    return entries[:-1]


def analyze(path):
    """校验构建环境、轮次和实际工作量。未匹配的帧、系统丢报和不支持的计数单列。"""
    data = path.read_bytes()
    if path.suffix == ".gz":
        data = gzip.decompress(data)
    lines = data.decode("utf-8-sig").splitlines()
    if lines.count("OK (1 test)") != 1 or lines.count("INSTRUMENTATION_CODE: -1") != 1:
        raise ValueError("测试未正常结束或混入多次采集")
    env, *rows = [json.loads(line.split("=", 1)[1]) for line in lines
                  if line.startswith("INSTRUMENTATION_STATUS: r0=")]
    if (env["kind"] != "env" or env["model"] != "23113RKC6C" or not rows
            or env["group"] not in ("C", "E") or not env["canvas"]
            or env["rustEnabled"] != (env["group"] == "E")):
        raise ValueError("需要 K70 隔离包 C 或 E 组")
    first = rows[0]
    case, n, rounds = first["case"], first["n"], first["rounds"]
    dense = case == "T10"
    sizes = (1000, 5000, 10000) if dense else (100, 1000, 3000, 10000)
    if (case not in ("T09", "T10") or n not in sizes or not 1 <= rounds <= 10
            or [r["round"] for r in rows] != list(range(-1, rounds))):
        raise ValueError("缺少预热或正式轮次，或规模错误")
    for row in rows:
        if (row["kind"] != "blueprintPhases" or row.get("error") or row["ns"] <= 0
                or any(row[k] != first[k] for k in ("case", "n", "rounds"))
                or any(row[k] != env[k] for k in ("group", "canvas", "rustEnabled"))
                or row["cards"] != n + int(dense) or row["actual"] != row["expected"]
                or row["actual"] != (64 if dense else 4) or row["lines"] != (64 if dense else 3)):
            raise ValueError("任务规模、连线或执行路径异常")
        if dense and (row["coverage"] not in ("R7i", "R7j") or row["coverage"] != first["coverage"]
                      or not all(119 <= hz <= 121 for hz in (env["refreshHz"], row["panStartHz"], row["panEndHz"]))):
            raise ValueError("遮挡配置或刷新率不一致")
    result = dict(env=env, case=case, n=n, rounds=rounds)
    if not dense:
        groups = [memory(row) for row in rows][1:]
        result["phases"] = {name: {k: signed_quantiles(g[name][k] for g in groups)
                                  for k in groups[0][name]} for name in POINTS[1:]}
        result["timings"] = {key: signed_quantiles(r[key] for r in rows[1:])
                             for key in ("readNs", "parseNs", "sceneNs")}
        return result
    groups = [pan(row) for row in rows]
    if any("preferredTimeline" in row for row in rows):
        if not all("preferredTimeline" in row for row in rows):
            raise ValueError("不同轮次时间线来源不一致")
        selected = [entry for group in [preferred(row) for row in rows][1:] for entry in group]
        result["preferredNs"] = {
            "budget": signed_quantiles(d - t for t, _, d, _ in selected),
            "presentationSlack": signed_quantiles(p - d for _, _, d, p in selected)}
    matched = [m for records, _, _ in groups[1:] for m in records]
    callbacks = [m for _, records, _ in groups[1:] for m in records]
    result["coverage"] = first["coverage"]
    result["intervals"] = frames(rows[1:], env["refreshHz"])["pan"]
    result["alignment"] = [summary for _, _, summary in groups]
    for key, records in (("metricsNs", matched), ("callbackMetricsNs", callbacks)):
        result[key] = {k: signed_quantiles(m[k] for m in records if m.get(k, -1) >= 0) or {"count": 0}
                       for k in METRICS[2:]}
    result["complete"] = (all(not s["missing"] and not s["lost"] and not s["extra"] and s["tail"]
                              and not s["repeated"] for s in result["alignment"])
                          and all(stats["count"] == 12 * rounds for stats in result["metricsNs"].values()))
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    print(json.dumps([analyze(path) for path in parser.parse_args().logs], indent=2))
