"""P13 复核差例与真机记录；生成统计不自动批准发布。"""
import hashlib
import json
import statistics
from collections import Counter

from PIL import Image

from vision import DIR, compare, iou
from vision_holdout import CACHE, FROZEN


def read_json(path):
    return json.loads(path.read_bytes())


def inspect_positions():
    """在原图上核对预测像素，保留原始唯一位置的计分和同图其他位置。"""
    sources = {x["app"]: x for x in read_json(FROZEN)["sources"]}
    manifest = read_json(DIR / "holdout-manifest.json")
    labels = {b["id"]: b for item in manifest for b in item["labels"]}
    samples = read_json(DIR / "holdout-summary.json")
    if hashlib.sha256((DIR / "holdout-manifest.json").read_bytes()).hexdigest() != samples["manifestSha256"]:
        raise ValueError("保留集清单已变动")
    if hashlib.sha256((DIR / "holdout.jsonl").read_bytes()).hexdigest() != samples["rawSha256"]:
        raise ValueError("保留集真机记录已变动")
    result = []
    for name, mode, truth, hits, ref in read_json(DIR / "holdout-cases.json"):
        if mode != "standard":
            continue
        row = dict(name=name, truth=truth, hits=hits, reference=ref)
        if name.startswith(("gameCrop/", "appCrop/")) and truth and hits:
            info = sources[name.split("/")[1]]
            path = CACHE / info["sha256"]
            if hashlib.sha256(path.read_bytes()).hexdigest() != info["sha256"]:
                raise ValueError("图片已变动 " + name)
            box = tuple(map(int, hits[0][0].split()))
            x, y, _, _ = map(int, labels[name]["region"].split())
            dx, dy = box[0]-truth[0][0], box[1]-truth[0][1]
            expected = tuple(map(int, labels[name]["target"].split()))
            actual = (x+box[0], y+box[1], x+box[2], y+box[3])
            with Image.open(path) as image:
                left = image.crop(expected).convert("RGBA").tobytes()
                right = image.crop(actual).convert("RGBA").tobytes()
            row.update(dx=dx, dy=dy, iou=iou(truth[0], box), equalSourcePixels=left == right)
        result.append(row)
    return result


def additional_errors(suite):
    """逐例算新增误检和漏检，不能用其他样本的改善抵消。"""
    rows = read_json(DIR / (suite + "-cases.json"))
    result = {mode: dict(fp=0, fn=0, worse=[]) for mode in ("standard", "balanced", "speed")}
    for name, mode, truth, hits, ref in rows:
        if mode not in result:
            continue
        boxes = list(map(tuple, truth))
        _, fp, fn, _ = compare(boxes, hits)
        _, before_fp, before_fn, _ = compare(boxes, ref)
        result[mode]["fp"] += max(0, fp-before_fp)
        result[mode]["fn"] += max(0, fn-before_fn)
        if fp > before_fp or fn > before_fn:
            result[mode]["worse"].append(name)
    return result


def compare_performance():
    """同一构建交错运行的结果用各自完整参考归一，避免混入跨时段整体变慢。"""
    summaries = []
    for suite in ("bench", "full", "cards", "batch", "main", "virtual"):
        data = read_json(DIR / (suite + "-summary.json"))
        timing = {(x["scene"],x["mode"]): x for x in data["timing"]}
        for (name, mode), row in timing.items():
            ref = {"cards":"jni","batch":"independent"}.get(suite, "reference")
            if (name, ref) in timing and mode != ref:
                before = timing[name,ref]
                summaries.append(dict(suite=suite, scene=name, mode=mode, reference=ref, n=row["n"],
                                      p50Speedup=before["p50"]/row["p50"], p95Speedup=before["p95"]/row["p95"]))
    return summaries


def audit_endurance():
    """不从短跑目录读数，记录缺失和时长不足必须显式报出。"""
    from vision_endurance import DURATIONS, summarize
    results = {}
    for scene in DURATIONS:
        path = DIR / "endurance" / scene
        if not path.with_suffix(".json").is_file() or not path.with_suffix(".jsonl").is_file():
            results[scene] = dict(complete=False)
            continue
        record = read_json(path.with_suffix(".json"))
        fresh = summarize(path.with_suffix(".jsonl").read_bytes(), scene, False)
        if any(fresh[k] != record[k] for k in fresh):
            raise ValueError("长测结果与原始记录不同 " + scene)
        if not record.get("exitInfoAvailable") or any(x["reason"] in (4, 5, 6) for x in record["newExits"]):
            raise ValueError("退出信息缺失或发生异常 " + scene)
        clocks = [row[1] for row in record["clusterKHz"]]
        if not clocks or not clocks[0] or len({len(x) for x in clocks}) != 1:
            raise ValueError("频率采集缺失或簇数不一致 " + scene)
        # 每小时独立计算，避免首尾五分钟恰好处在不同垃圾回收周期。
        hourly = []
        for start in range(0, DURATIONS[scene], 3600):
            rows = [row for row in fresh["checkpoints"][1:] if start*1000 < row[2] <= (start+3600)*1000]
            hourly.append(dict(minutes=len(rows), pssMedianMiB=statistics.median(x[7] for x in rows)/1024,
                               javaMinMiB=min(x[8] for x in rows)/1048576,
                               nativeMinMiB=min(x[9] for x in rows)/1048576))
        results[scene] = dict(complete=True, seconds=fresh["seconds"], frames=fresh["frames"],
                              hourly=hourly, polls=len(clocks), missingPolls=record["missingPolls"],
                              clusterMedianKHz=list(map(statistics.median, zip(*clocks))),
                              build=record["build"], endVsStart=fresh["endMedianMs"]/fresh["startMedianMs"])
    return results


def audit_matrix():
    """复核完整矩阵的原始摘要，按实际目标数量和分辨率统计修正，保留阈值差异。"""
    summary = read_json(DIR / "matrixAll-summary.json")
    raw = (DIR / "matrixAll.jsonl").read_bytes()
    if (hashlib.sha256(raw).hexdigest() != summary["rawSha256"] or summary["samples"] != 19200
            or summary["errors"] or summary["digest"]["cold"] != summary["digest"]["warm"]):
        raise ValueError("矩阵不完整、冷/热输出不同或摘要不符")
    groups = {}
    for line in raw.splitlines():
        row = json.loads(line)
        if row[0] == "env":
            continue
        _, res, _, _, threshold, _, _ = row[1].split("/")
        group = groups.setdefault(res, Counter())
        if row[0] == "truth":
            group["samples"] += 1
            group["targets"] += len(row[2])
            group[("empty", "single", "double")[len(row[2])]] += 1
        elif row[2] == "reference":
            reference_id, reference = row[1], row[3]
        elif row[2] == "cold" and row[1] != reference_id:
            raise ValueError("矩阵参考记录错位 " + row[1])
        elif row[2] == "cold" and row[3] != reference:
            if threshold != "100" or len(row[3]) <= len(reference):
                raise ValueError("新增非满分补回差异 " + row[1])
            group["changed"] += 1
            group["restored"] += len(row[3])-len(reference)
    return groups


def review(extra=()):
    """重放阶段审查，保留只有早期保留集时的独立复核入口。"""
    summary = dict(positionErrors=inspect_positions(), comparison=compare_performance(),
                   added={s: additional_errors(s) for s in ("generated", "corpus", "holdout", "icons", "patterns", "repeat100", *extra)},
                   endurance=audit_endurance(), matrix=audit_matrix())
    (DIR / "review.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print("原始定位偏差", len(summary["positionErrors"]))
    print("长测未完成", [name for name, info in summary["endurance"].items() if not info["complete"]])
    return summary


if __name__ == "__main__":
    review()
