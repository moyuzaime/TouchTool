"""TouchVision 真机基准。示例 python tools/bench/vision.py -s SERIAL generated corpus bench full"""
import argparse
import collections
import csv
import hashlib
import json
import math
import os
import shutil
import statistics
import subprocess
import time
import uuid
from pathlib import Path

from vision_corpus import DIR, build

APP = "top.bogey.touch_tool.debug"
TEST = "top.bogey.touch_tool.utils.VisionBaselineDeviceTest"
SUITES = ("release", "perfectBalanced", "repeat100", "patterns", "icons", "matrixAll", "perfect", "matrix", "holdout", "smoke", "generated", "corpus", "bench", "full", "virtual", "main", "regions", "templates", "paired", "multi", "ssd", "routed", "integral", "bounds", "strict", "features", "featureReal", "featureGen", "threads", "sequence", "batch", "cards", "pipeline", "projection", "plane", "correlation")


def execute(adb, suite):
    """只操作选定的在线真机；收集完整数据后才覆盖上一份结果。"""
    def call(*args):
        return subprocess.check_output([*adb, *args])

    if suite in ("corpus", "featureReal", "holdout", "icons", "patterns", "repeat100", "release"):
        if suite == "release":
            from vision_release import build_release
            build_release()
        elif suite in ("patterns", "repeat100"):
            from vision_holdout import build_patterns
            build_patterns(suite == "repeat100")
        elif suite == "icons":
            from vision_holdout import build_icons
            build_icons()
        elif suite == "holdout":
            from vision_holdout import build_holdout
            build_holdout()
        else:
            build()
        tmp = "/data/local/tmp/vision-" + uuid.uuid4().hex + ".zip"
        path = DIR / "vision-input.zip"
        call("push", str(path), tmp)
        try:
            call("shell", f"cat {tmp} | run-as {APP} sh -c 'cat > cache/vision-input.zip'")
            digest = call("shell", "run-as", APP, "sha256sum", "cache/vision-input.zip").split()[0]
            if digest.decode() != hashlib.sha256(path.read_bytes()).hexdigest():
                raise ValueError("设备端测试集摘要不一致")
        finally:
            call("shell", "rm", tmp)
    device_suite = "corpus" if suite in ("icons", "patterns", "release") else suite
    command = [*adb, "shell", "am", "instrument", "-w", "-e", "class", TEST, "-e", "visionSuite", device_suite]
    if suite in ("virtual", "batch", "pipeline"):
        command.extend(["-e", "displayShizuku", "true"])
    command.append(APP + ".test/androidx.test.runner.AndroidJUnitRunner")
    start = time.monotonic()
    result = subprocess.check_output(command).decode("utf-8", "replace")
    if "OK (1 test)" not in result:
        raise RuntimeError(result)
    raw = call("exec-out", "run-as", APP, "cat", "cache/vision-result.jsonl")
    rows = raw.splitlines()
    if json.loads(rows[0])[:2] != ["env", "start"] or json.loads(rows[-1])[:2] != ["env", "end"]:
        raise ValueError("缺少起止标记")
    (DIR / (suite + ".jsonl")).write_bytes(raw)
    print(suite, len(rows), "rows", round(time.monotonic() - start, 2), "s", flush=True)


def quantile(values, pct):
    """P50 用中位数，其余百分位采用最邻近秩。"""
    return statistics.median(values) if pct == 50 else sorted(values)[math.ceil(len(values) * pct / 100) - 1]


def rect(box):
    return tuple(box[k] for k in ("left", "top", "right", "bottom"))


def iou(a, b):
    """半开区间上的交并比。"""
    overlap = max(0, min(a[2], b[2]) - max(a[0], b[0])) * max(0, min(a[3], b[3]) - max(a[1], b[1]))
    return overlap / ((a[2]-a[0])*(a[3]-a[1]) + (b[2]-b[0])*(b[3]-b[1]) - overlap)


def compare(expected, hits):
    """按分数从高到低一对一匹配，完全重合与 IoU 达标分别计数。"""
    remaining = expected.copy()
    tp = exact = 0
    for area, _, _ in hits:
        pred = tuple(map(int, area.split()))
        if not remaining:
            break
        best = max(remaining, key=lambda b: iou(pred, b))
        if iou(pred, best) >= 0.5:
            remaining.remove(best)
            tp += 1
            exact += best == pred
    return tp, len(hits) - tp, len(remaining), exact


def feature_accuracy(cases, failures):
    """单目标筛选比较首个框，触发回退时使用同帧原图。"""
    modes = ["manual", "rgb4", "rgb8", "rgb16", "rgb32", "rgb64",
             "gray4", "gray8", "gray16", "gray32", "gray64", "reverse16"]
    result = collections.defaultdict(collections.Counter)
    for name, truth, ref, data, _ in cases:
        original = tuple(map(int, ref[0][0].split()))[:2] if ref else None
        for i, mode in enumerate(modes):
            row = data[2+10*i:12+10*i] if data else None
            hit = tuple(row[1:3]) if row and row[1] >= 0 else None
            fallback = not row or row[3] or len(truth) > 1
            final = original if fallback else hit
            # 极速模拟仅对不支持的输入回退；空集和复核失败保留为漏检。
            fast = original if not row or row[9] or len(truth) > 1 else hit
            if fast != original or final != original:
                failures.append([name, mode, original, hit, fast, final])
            for group in ("all", name.split("/")[0].split("-")[0]):
                result[group, mode].update(n=1, fallback=int(bool(fallback)), rawDifferent=int(hit != original),
                        different=int(final != original), fastDifferent=int(fast != original),
                        fastFn=int(fast is None and original is not None),
                        fastFp=int(fast is not None and original is None),
                        truthDifferent=int(final != (rect(truth[0])[:2] if truth else None)),
                        fp=int(final is not None and original is None),
                        fn=int(final is None and original is not None))
    return [dict(group=g, mode=m, **counts) for (g,m),counts in sorted(result.items())]


def report(suite):
    """重放原始 JSONL，输出可跨阶段核对的签名、分组准确率与计时表。"""
    raw = (DIR / (suite + ".jsonl")).read_bytes()
    env, signatures, failures = [], {}, []
    counts = collections.defaultdict(collections.Counter)
    times = collections.defaultdict(list)
    truth = {}
    seen = set()
    colors, rejected, cache = [], [], []
    pruning, verified = [], {}
    correlation = []
    plane = []
    batch = []
    pipes = []
    sequence = []
    threads = []
    featurecases = []
    features = []
    strict = []
    bounds = []
    integral = []
    for row in map(json.loads, raw.splitlines()):
        kind, name, *data = row
        if kind == "env":
            env.append(row[1:])
        elif kind == "time":
            mode, r, ns, stages, *extra = data
            times[name, mode].append((r, ns, stages, extra))
        elif kind == "integral":
            integral.append(row[1:])
        elif kind == "bounds":
            bounds.append(row[1:])
        elif kind == "strict":
            strict.append(row[1:])
        elif kind == "featurecase":
            featurecases.append(row[1:])
        elif kind == "features":
            features.append(row[1:])
        elif kind == "threads":
            threads.append(row[1:])
        elif kind == "sequence":
            sequence.append(row[1:])
        elif kind == "pipe":
            pipes.append(row[1:])
        elif kind == "batch":
            batch.append(row[1:])
        elif kind == "plane":
            plane.append(row[1:])
        elif kind == "correlation":
            correlation.append(row[1:])
        elif kind == "ssd":
            pruning.append(row[1:])
        elif kind == "verified":
            verified[name] = data[0]
        elif kind == "cache":
            cache.append(row[1:])
        elif kind == "color":
            colors.append(row[1:])
        elif kind == "threshold":
            rejected.append(row[1:])
        elif kind == "truth":
            if name in truth:
                raise ValueError("重复样本 " + name)
            if suite == "release" and data[1:] != [90, 100 if name.startswith("repeat/") else 1]:
                raise ValueError("真实场景阈值或数量上限不符 " + name)
            if suite == "repeat100" and data[1:] != [100, 100]:
                raise ValueError("满分阈值或数量上限不符")
            truth[name] = [rect(b) for b in data[0]]
        elif kind in ("prediction", "result"):
            if kind == "result":
                mode, actual, hits = data
                truth[name] = [rect(b) for b in actual]
            else:
                mode, hits, _ = data
            if (name, mode) in seen:
                raise ValueError("重复预测 " + name)
            seen.add((name, mode))
            signatures.setdefault(name, {})[mode] = hits
    if not env or env[0][0] != "start" or env[-1][0] != "end":
        raise ValueError("测试未完成 " + suite)
    if suite in ("perfect", "perfectBalanced") and set(times) != {
            ("multiple-" + score + "-" + outcome, m) for score in ("99", "100")
            for outcome in ("hit", "miss") for m in ("reference", "balanced" if suite == "perfectBalanced" else "standard")}:
        raise ValueError("多目标满分对照缺失")
    matrix_errors = []
    if suite in ("matrix", "matrixAll"):
        grid = {(w, s, p) for w in ("720x1600", "1080x2400", "1220x2712", "1440x3200")
                for s in (8, 16, 24, 32, 48, 64, 96, 128, 256, 512) for p in (100, 50, 25, 10, 0)}
        if suite == "matrixAll":
            grid = {(*case, str(threshold), str(pos), str(kind)) for case in grid
                    for threshold in (60, 70, 80, 85, 90, 95, 98, 100) for pos in range(4) for kind in range(3)}
        if len(truth) != len(grid) or set(truth) != set(signatures):
            raise ValueError("矩阵不完整")
        for name, values in signatures.items():
            _, size, side, percent, threshold, pos, kind = name.split("/")
            case = (size, int(side), int(percent))
            grid.remove((*case, threshold, pos, kind) if suite == "matrixAll" else case)
            if values["cold"] != values["warm"]:
                matrix_errors.append("首次与缓存结果不一致 " + name)
            boxes = [tuple(map(int, hit[0].split())) for hit in values["cold"]]
            if sorted(boxes) != sorted(truth[name]):
                matrix_errors.append("位置或数量不符 " + name)
            if values["reference"] != values["cold"]:
                expected = sorted(truth[name], key=lambda box: (box[1], box[0]))
                original = [hit for hit in values["cold"] if hit in values["reference"]]
                if (threshold != "100" or original != values["reference"] or boxes != expected or
                        any(hit[1:] != [1.0, 1.0] for hit in values["cold"])):
                    matrix_errors.append("精确匹配出现新增差异 " + name)
    if suite == "integral" and (len(times) != 12 or len(integral) != 9):
        raise ValueError("缺少 integral 对照")
    if suite == "bounds" and (len(times) != 24 or len(bounds) != 18):
        raise ValueError("缺少 bounds 对照")
    if suite == "strict" and (len(times) != 10 or len(strict) != 16):
        raise ValueError("缺少 strict 对照")
    if suite == "features" and (len(times) != 182 or len(features) != 21):
        raise ValueError("缺少 features 对照")
    if suite == "threads":
        scenes = {"solid", "mask", "cross", "sparse", "dense", "small", "screen"}
        required = {(name, mode) for name in scenes for mode in
                    ("one", "two", "four", "adaptive", "hybrid", "previous")}
        required.update((name, "opencv") for name in scenes if name != "screen")
        required.update({("pair", "serial"), ("pair", "concurrent")})
        if set(times) != required or len(threads) != 21 or {(name, r) for name, r, _ in threads} != {
                (name, r) for name in scenes for r in range(3)}:
            raise ValueError("缺少线程对照")
        for name, _, (x, y, windows, skipped) in threads:
            if name == "cross":
                if (x, y) != (352, 122) or skipped:
                    raise ValueError("跨区命中错误")
            else:
                w, h = {"screen": (720, 1600), "small": (113, 89)}.get(name, (369, 271))
                if (x, y) != (-1, -1) or windows != (w-16)*(h-16):
                    raise ValueError("未命中窗口数或位置错误 " + name)
    if suite == "sequence":
        scenes = {"112x88-fixed", "move", "jump", "gone", "better", "patch", "animation"}
        if set(times) != {(s, m) for s in scenes for m in ("full", "exact", "local")} or len(sequence) != 21:
            raise ValueError("缺少连续识别对照")
        expected = {(s, r, {"112x88-fixed": 1000, "gone": 60}.get(s, 100), 50 if s == "better" else 0)
                    for s in scenes for r in range(3)}
        if set(map(tuple, sequence)) != expected:
            raise ValueError("连续识别命中数或双目标位置优先语义变化")
    if suite in ("pipeline", "projection"):
        channels = {"accessibility", "virtual"} if suite == "pipeline" else {"projection"}
        required = {("pipeline", channel) for channel in channels}
        if suite == "projection":
            required.add(("serial", "projection"))
        if set(times) != required:
            raise ValueError("截图通道缺失")
        if len(pipes) != (8 if suite == "pipeline" else 3):
            raise ValueError("缺少首帧或交互对照")
        if suite == "pipeline":
            taps = [p for p in pipes if p[0] == "tap"]
            rotations = [p for p in pipes if p[0] == "rotate"]
            if len(taps) != 1 or taps[0][2] != 0 or taps[0][3] <= taps[0][4]:
                raise ValueError("点击后返回旧帧")
            if len(rotations) != 1 or rotations[0][1:4] != [1, 1600, 720]:
                raise ValueError("副屏旋转后方向或尺寸不符")
    if suite == "batch":
        expected = {}
        for count in (1, 5, 10, 20, 50, 100):
            for kind, indices in (("none", []), ("single", [count-1]), ("many", [0, 4] if count == 5 else list(range(0, count, 5)))):
                expected[f"{kind}-{count}"] = indices
        if set(times) != {(s, m) for s in expected for m in ("independent", "shared", "batch")}:
            raise ValueError("缺少批量计时")
        if len(batch) != 54 or {(s, r): indices for s, r, indices in batch} != {
                (s, r): matches for s, matches in expected.items() for r in range(3)}:
            raise ValueError("批量命中索引或顺序有误")
    if suite == "plane" and (len(times) != 2 or len(plane) != 3):
        raise ValueError("缺少 plane 对照")
    if suite == "correlation" and (len(times) != 21 or len(correlation) != 21):
        raise ValueError("缺少相关分数对照")
    if suite == "routed" and len(times) != 8:
        raise ValueError("缺少平方差入口对照")
    if suite == "ssd":
        if verified.get("ssd") != 10000 or len(pruning) != 36 or len(times) != 36:
            raise ValueError("缺少平方差对照")
    if suite == "multi" and set(times) != {(s, m) for s in ("dense", "sparse") for m in ("original", "neon")}:
        raise ValueError("缺少多点找色对照")
    if suite == "cards":
        if verified != {"112x88-fixed": 3000, "changing": 300, "absent": 300} or set(times) != {
                (s, m) for s in verified for m in ("jni", "engine", "card", "cardOpenCV")}:
            raise ValueError("卡片对照缺失")
    if suite == "paired":
        if set(times) != {(mode + "-" + outcome, variant) for mode in ("edge", "scales", "pyramid")
                          for outcome in ("hit", "miss") for variant in ("original", "cache")}:
            raise ValueError("缺少同机缓存对照")
    if suite == "templates":
        groups = {"template-128-1", "template-128-10", "template-128-100", "template-128-1-cold", "template-256-100"}
        if set(times) != {(name, mode) for name in groups for mode in ("original", "cache")} or (
                {(name, r) for name, r, _, _ in cache} != {(name, r) for name in groups for r in range(3)}):
            raise ValueError("模板对照缺失")
    if suite == "regions":
        required = {(size + "-" + color, mode) for size in ("1440x3200", "3200x1440")
                    for color in ("bgr", "gray") for mode in ("old", "direct")}
        required.update((size + "-roi", mode) for size in ("153x101", "339x227", "113x89")
                        for mode in ("crop", "roi"))
        if set(times) != required:
            raise ValueError("缺少整帧或区域对照")
    if suite in ("main", "virtual") and (len(times) != 1 or len(colors) != 3):
        raise ValueError("缺少截图或颜色对照")
    if suite == "generated" and len(truth) != 10000:
        raise ValueError("合成样本缺失")
    if suite in ("corpus", "holdout", "icons", "patterns", "repeat100", "release"):
        manifest = (DIR / ("manifest.json" if suite == "corpus" else suite + "-manifest.json")).read_bytes()
        if suite == "release":
            from vision_release import validate_truth
            validate_truth(manifest, truth, signatures)
        if suite == "repeat100" and hashlib.sha256(manifest).hexdigest() != (
                "5a572e55f88436df2fa26d1ab31b898713e76dfc36df8060e8c0eeece7e397c0"):
            raise ValueError("重复目标满分清单有变化")
        if suite == "patterns" and hashlib.sha256(manifest).hexdigest() != (
                "cd61f575f1445a446b51908e7f7cb03171573a908a23ca0b7f32a41ea0f43220"):
            raise ValueError("真实干扰图案清单有变化")
        if suite == "icons" and hashlib.sha256(manifest).hexdigest() != (
                "4f9d08d47ee166f18877f7fd4ff2fe2ec41945f5f48e128877a1392ceaae7e3a"):
            raise ValueError("补充图标清单有变化")
        if suite == "holdout" and hashlib.sha256(manifest).hexdigest() != (
                "90b054d4b27de53be7a18f4f88eebe97a82162a612b0b65c2ce1f8c71ad13077"):
            raise ValueError("独立保留集已变化，禁止直接对照")
        if set(truth) != {b["id"] for s in json.loads(manifest) for b in s["labels"]}:
            raise ValueError("素材与清单不符")
    for name, expected in truth.items():
        ref = signatures[name]["reference"]
        if suite in ("generated", "corpus", "holdout", "icons", "patterns", "repeat100", "release"):
            required = {"reference", "standard", "balanced", "speed", "fast2", "fast4",
                        "gray", "edge", "pyramid", "scales"}
            if not required.issubset(signatures[name]):
                raise ValueError("缺少识别方式 " + name)
        if suite == "repeat100":
            # 两个逐像素相同的目标按行、列依次返回，原始命中必须保留。
            want = [[" ".join(map(str, box)), 1.0, 1.0] for box in sorted(expected, key=lambda b: (b[1], b[0]))]
            if (len(want) != 2 or signatures[name]["standard"] != want or signatures[name]["balanced"] != want
                    or [h for h in want if h in ref] != ref):
                raise ValueError("满分重复图案结果不符 " + name)
        for mode, hits in signatures[name].items():
            tp, fp, fn, exact = compare(expected, hits)
            diff = hits != ref
            if fp or fn or exact != tp or diff:
                failures.append([name, mode, expected, hits, ref])
            for group in ("all", name.split("/")[0].split("-")[0]):
                counts[group, mode].update(n=1, tp=tp, fp=fp, fn=fn, exact=exact, different=int(diff),
                                           equalBoxes=int([b[0] for b in hits] == [b[0] for b in ref]))
    accuracy = []
    for (group, mode), c in sorted(counts.items()):
        tp, fp, fn = c["tp"], c["fp"], c["fn"]
        accuracy.append(dict(group=group, mode=mode, **c,
                             precision=tp/(tp+fp) if tp+fp else None, recall=tp/(tp+fn) if tp+fn else None,
                             f1=2*tp/(2*tp+fp+fn) if 2*tp+fp+fn else None))
    timing = []
    for (name, mode), samples in sorted(times.items()):
        ns = [s[1] for s in samples]
        rounds = collections.Counter(s[0] for s in samples)
        if suite != "smoke" and rounds != {r: 1000 if suite == "multi" or name.startswith(("112x88", "113x89", "template-")) else 100 for r in range(3)}:
            raise ValueError((name, mode, rounds))
        capture = suite in ("main", "virtual")
        stages = ("capture", "verify") if capture else ("template", "source", "search", "review")
        row = dict(scene=name, mode=mode, n=len(samples), mean=statistics.mean(ns)/1e6, maximum=max(ns)/1e6,
                   perSecond=1e9/statistics.mean(ns))
        for pct in (50, 90, 95, 99):
            row[f"p{pct}"] = quantile(ns, pct)/1e6
        if samples[0][2] is not None:
            for i, stage in enumerate(stages):
                row[stage] = statistics.median(s[2][i] for s in samples)/1e6
        if capture:
            row["sameObject"] = sum(s[3][0] for s in samples)
            row["hits"] = sum(s[3][1] for s in samples)
            row["controlHits"] = sum(s[3][3] >= 0.98 for s in samples)
            row["controlMs"] = statistics.median(s[3][2] for s in samples)/1e6
        if name == "serial" and suite == "projection":
            row.update(hits=len(samples))
        if name == "pipeline":
            for i, metric in enumerate(("capture", "wait", "search", "age")):
                values = [s[3][i] / (1e6 if i < 3 else 1) for s in samples]
                for pct in (50, 95, 99):
                    row[metric+str(pct)] = quantile(values, pct)
            row.update(versions=len({s[3][4] for s in samples}), dropped=samples[-1][3][8],
                       display=samples[-1][3][5], session=samples[-1][3][6], hits=len(samples))
            if len({tuple(s[3][5:8]) for s in samples}) != 1:
                raise ValueError("截图期间来源或方向变化")
        timing.append(row)
    for suffix, entries in (("accuracy", accuracy), ("timing", timing)):
        if entries:
            with (DIR / f"{suite}-{suffix}.csv").open("w", encoding="utf-8", newline="") as out:
                writer = csv.DictWriter(out, fieldnames=list(dict.fromkeys(k for e in entries for k in e)))
                writer.writeheader()
                writer.writerows(entries)
    summary = dict(samples=len(truth), rawSha256=hashlib.sha256(raw).hexdigest(), env=env, colors=colors,
                   rejectedAt100=rejected,
                   accuracy=accuracy, timing=timing)
    if integral:
        summary["integral"] = integral
    if bounds:
        summary["bounds"] = bounds
    if strict:
        summary["strict"] = strict
    if suite == "featureGen":
        if len(featurecases) != 10000 or len({x[0] for x in featurecases}) != 10000:
            raise ValueError("特征合成样本缺失")
        summary["featureCases"] = len(featurecases)
        summary["featureAccuracy"] = feature_accuracy(featurecases, failures)
    if suite == "featureReal":
        manifest = (DIR / "manifest.json").read_bytes()
        if len(featurecases) != 1010 or {x[0] for x in featurecases} != {
                b["id"] for s in json.loads(manifest) for b in s["labels"]}:
            raise ValueError("特征样本与清单不符")
        summary["manifestSha256"] = hashlib.sha256(manifest).hexdigest()
        summary["featureCases"] = len(featurecases)
        summary["featureAccuracy"] = feature_accuracy(featurecases, failures)
    if features:
        summary["features"] = features
        summary["featureAccuracy"] = feature_accuracy(features[::3], failures)
    if any(row["different"] for row in summary.get("featureAccuracy", [])):
        raise ValueError("特征回退后仍有位置或命中差异")
    if threads:
        summary["threads"] = threads
    if sequence:
        summary["sequence"] = sequence
    if pipes:
        summary["pipeline"] = pipes
    if batch:
        summary["batch"] = batch
    if plane:
        summary["plane"] = plane
    if correlation:
        summary["correlation"] = correlation
    if suite == "cards":
        summary["verified"] = verified
    if pruning:
        summary.update(pruning=pruning, verified=verified)
    if cache:
        summary["cache"] = cache
    if suite in ("corpus", "holdout", "icons", "patterns", "repeat100", "release"):
        summary["manifestSha256"] = hashlib.sha256(manifest).hexdigest()
    for mode in sorted({m for _, m in seen}):
        payload = [(name, truth[name], signatures[name][mode]) for name in sorted(signatures) if mode in signatures[name]]
        summary.setdefault("digest", {})[mode] = hashlib.sha256(json.dumps(payload).encode()).hexdigest()
    # P0 的满分差例只能从空结果变为对应位置的一项原尺寸满分命中。
    if suite in ("matrix", "matrixAll"):
        summary["errors"] = matrix_errors
    if suite == "generated" and summary["digest"]["standard"] != summary["digest"]["reference"]:
        frozen = Path(__file__).resolve().parents[2] / "docs/reports/vision/P0/generated-summary.json"
        known = json.loads(frozen.read_text(encoding="utf-8"))["rejectedAt100"]
        changed = {name for name, modes in signatures.items() if modes["reference"] != modes["standard"]}
        if changed != {item[0] for item in known} or rejected != known:
            raise ValueError("满分差异清单与冻结对照不一致")
        for name, box, _ in known:
            if (truth[name] != [tuple(map(int, box.split()))] or signatures[name]["reference"]
                    or signatures[name]["standard"] != [[box, 1.0, 1.0]]):
                raise ValueError("满分修正未命中唯一真值 " + name)
        summary["verifiedAt100"] = sorted(changed)
    (DIR / f"{suite}-summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    (DIR / f"{suite}-cases.json").write_text(json.dumps(failures), encoding="utf-8")
    print(suite, "samples", len(truth), "timings", len(timing), "diffs", len(failures))
    if suite in ("generated", "corpus", "holdout", "icons", "patterns", "release") and not summary.get("verifiedAt100") and summary["digest"]["standard"] != summary["digest"]["reference"]:
        raise ValueError("标准入口与原图参考不一致，详见差例")
    if suite == "release":
        from vision_release import evaluate
        evaluate(summary, failures, compare, truth, signatures)
    if matrix_errors:
        raise ValueError(f"矩阵中有 {len(matrix_errors)} 项异常，首项 {matrix_errors[0]}")
    return summary


def verify(summary, baseline):
    """对照冻结数据，缺少对照或输入有变动时拒绝给出通过结论。"""
    if baseline.get("featureAccuracy") != summary.get("featureAccuracy"):
        raise ValueError("特征候选与回退结果变化")
    if baseline.get("manifestSha256") != summary.get("manifestSha256"):
        raise ValueError("图库或标注已变动，不能直接比较")
    expected = dict(baseline.get("digest", {}))
    if summary.get("verifiedAt100") and not baseline.get("verifiedAt100"):
        # 原始参考、真值和其他档位仍逐位对照，标准档的全部变动已在上面严格核验。
        if expected["reference"] != expected["standard"] or baseline["rejectedAt100"] != summary["rejectedAt100"]:
            raise ValueError("旧基线与满分修正清单不一致")
        expected["standard"] = summary["digest"]["standard"]
    if expected != summary.get("digest", {}):
        raise ValueError("结果框、分数、比例或排序有变化，请逐例核查")
    old = {(row["scene"], row["mode"]): row for row in baseline["timing"]}
    for row in summary["timing"]:
        previous = old.pop((row["scene"], row["mode"]))
        print(row["scene"], row["mode"], *(f"{k} {row[k]/previous[k]-1:+.1%}" for k in ("p50", "p95")))
        if row.get("hits", 0) < previous.get("hits", 0):
            raise ValueError("取帧识别命中减少")
    if old:
        raise ValueError("缺少测速场景")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suites", choices=SUITES, nargs="+")
    parser.add_argument("-s", "--serial")
    parser.add_argument("--report", action="store_true", help="只分析本地原始结果")
    parser.add_argument("--compare", type=Path, help="包含各组 summary.json 的基准目录")
    opt = parser.parse_args()
    DIR.mkdir(parents=True, exist_ok=True)
    if not opt.report:
        if not opt.serial or opt.serial.startswith("emulator-"):
            parser.error("请通过 -s 指定真机序列号")
        exe = shutil.which("adb") or str(Path(os.environ.get("ANDROID_HOME", r"D:\AndroidDev\sdk")) / "platform-tools/adb.exe")
        device = [exe, "-s", opt.serial]
        if subprocess.check_output([*device, "shell", "getprop", "ro.kernel.qemu"]).strip() == b"1":
            parser.error("模拟器不能用于正式验收")
    for suite in opt.suites:
        if not opt.report:
            execute(device, suite)
        current = report(suite)
        if opt.compare:
            verify(current, json.loads((opt.compare / f"{suite}-summary.json").read_text(encoding="utf-8")))
