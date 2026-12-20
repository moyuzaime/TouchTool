"""R21 JSON 卡离线复核。比较相同针脚转换与字典取值下的三种解析方式，分离冷读和批读。"""
import argparse
import gzip
from pathlib import Path

from r0 import quantiles
from r16_freeze import PKG, canonical, manifest, parse, require, sha
from r18_branches import save

TEST = "top.bogey.touch_tool.bean.action.string.JsonReuseDeviceTest#"
MODES = ("FRESH", "SHARED", "TREE")
ROUNDS = 6
LIMIT = 4096
OBJECT = ('{"a":1.25,"b":-2.5,"c":3.75,"d":4.5,'
          '"nested":{"list":[null,true,"中文🚀",1.25e-6]},"int":9007199254740993,"zero":-0.0}')
CHARS = len(OBJECT.encode("utf-16-le")) // 2
CASES = {"single": (64, 1, CHARS), "four": (32, 4, CHARS), "repeated": (8, 64, CHARS),
         "large": (2, 4, CHARS + 4 * 16383)}
METRICS = ("ns", "alloc", "gc", "gcMs", "heapBefore", "heapAfter")


def contracts():
    """Gson 默认 Map 适配器处理根对象，内部 Object 解析同键取后值。"""
    groups = {"precisionDuplicatesAndFailures": [], "depthAndSingleConversion": [], "linkedValuesAndIsolation": []}
    for mode in MODES:
        groups["precisionDuplicatesAndFailures"].append(dict(kind="jsonContract", mode=mode, rootRejected=3,
                                                            nestedLast=2, numeric=3, arraySize=2))
        groups["depthAndSingleConversion"].append(dict(kind="jsonDepth", mode=mode, depth=255, rejected=256,
                                                      visits=1, largeChars=262155, largeParses=2))
        groups["linkedValuesAndIsolation"].append(dict(kind="jsonIsolation", mode=mode, linkedReads=4,
                                                       parses=4 if mode == "TREE" else 5, freshItems=4))
    return groups


def samples():
    """按 UTF-16 长度判定复用上限，切换运行后必须重新解析。"""
    for name, (runs, fields, chars) in CASES.items():
        for index in range(-1, ROUNDS):
            for offset in range(len(MODES)):
                mode = MODES[(index + offset) % len(MODES)]
                reads = 1 if mode == "TREE" and chars <= LIMIT else fields
                total = runs * 5 // 4 if fields == 1 else runs * fields * 7 // 4
                yield {"kind": "jsonRead", "case": name, "mode": mode, "round": index, "chars": chars,
                       "runs": runs, "fields": fields, "parses": runs * reads, "result": total}


def analyze(data, metadata, allow_missing_allocation=False):
    """每一组都要单独过语义和计数门槛。单次与批读的中位耗时、分配量分别比较。"""
    try:
        device = manifest(metadata)
    except (KeyError, AttributeError, TypeError) as error:
        raise ValueError("安装记录无效") from error
    require(len(set(device["sha256"].values())) == 2, "安装包摘要重复")
    require(not any(s in data for s in (b"INSTRUMENTATION_FAILED", b"INSTRUMENTATION_RESULT: shortMsg",
                                       b"FAILURES!!!", b"INSTRUMENTATION_STATUS: stack=")), "存在异常记录")
    methods = parse(data, 4, 94)
    semantic = contracts()
    require(set(methods) == {TEST + key for key in (*semantic, "compareFieldReads")}, "测试类或方法不符")
    for key, expected in semantic.items():
        require(canonical(methods[TEST + key]) == canonical(expected), f"语义验收不符 {key}")
    rows = methods[TEST + "compareFieldReads"]
    require(canonical(rows[-1]) == canonical(dict(kind="jsonEnd", samples=84, rounds=ROUNDS, limit=LIMIT)),
            "缺少结束标记或样本不符")
    missing = []
    batches = {case: {mode: [] for mode in MODES} for case in CASES}
    for i, (target, row) in enumerate(zip(samples(), rows[:-1], strict=True)):
        require(set(row) == set(target) | set(METRICS), f"字段不符 {i}")
        require(all(type(row[k]) is int and row[k] >= 0 for k in METRICS) and
                all(row[k] > 0 for k in ("ns", "heapBefore", "heapAfter")), f"内存或耗时无效 {i}")
        if row["alloc"] == 0:
            require(allow_missing_allocation, f"ART 分配增量为 0，分配量缺测 {i}")
            missing.append(dict(sample=i, case=target["case"], mode=target["mode"], round=target["round"]))
        # Android 将恰好等于整数的 double 输出为整数时，两种 JSON 数字写法均表示同一和。
        require(type(row["result"]) in (int, float) and row["result"] == target["result"], f"求和错误 {i}")
        target["result"] = row["result"]
        require(canonical({k: row[k] for k in target}) == canonical(target), f"解析次数或输出不符 {i}")
        if row["round"] >= 0:
            batches[row["case"]][row["mode"]].append(row)
    results = {}
    for case, modes in batches.items():
        stats = {}
        for mode, block in modes.items():
            # 有任何分配量缺测则报告整体禁用分配比较，不剔除相应的实测耗时。
            summary = {k: quantiles(r[k] for r in block) if k != "alloc" or not missing else None
                       for k in METRICS}
            reads = block[0]["runs"] * block[0]["fields"]
            summary.update(parses=block[0]["parses"], nsPerReadP50=round(summary["ns"]["p50"] / reads, 2),
                           bytesPerReadP50=None if missing else round(summary["alloc"]["p50"] / reads, 2),
                           gcTotal=sum(r["gc"] for r in block),
                           gcMsTotal=sum(r["gcMs"] for r in block))
            stats[mode] = summary
        ratios = {}
        for left, right in (("FRESH", "SHARED"), ("SHARED", "TREE")):
            ratios[f"{left}/{right}"] = {
                k: None if k == "alloc" and missing else round(stats[left][k]["p50"] / stats[right][k]["p50"], 4)
                for k in ("ns", "alloc")}
        runs, fields, chars = CASES[case]
        results[case] = dict(runs=runs, fields=fields, chars=chars, modes=stats, ratiosP50=ratios)
    report = dict(logSha256=sha(data), device=device, limit=LIMIT, rounds=ROUNDS, contracts=semantic, warmups=12,
                  measurements=72, results=results)
    if missing:
        report.update(allocationValid=False, missingAllocation=missing, warning="ART 分配缺测，整组禁用于分配结论")
    return report


def read(log, record=None, allow_missing_allocation=False):
    data = log.read_bytes()
    metadata = (record or log.with_name("manifest.json")).read_bytes()
    result = analyze(gzip.decompress(data) if log.suffix == ".gz" else data, metadata, allow_missing_allocation)
    files = {PKG: log.with_name("app.apk"), PKG + ".test": log.with_name("test.apk")}
    if any(p.exists() for p in files.values()):
        for name, path in files.items():
            require(path.is_file() and sha(path.read_bytes()) == result["device"]["sha256"][name],
                    f"安装包摘要不符 {name}")
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--manifest", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--allow-missing-allocation", action="store_true", help="仅核对语义和耗时，标记 ART 零增量并禁用分配结论")
    args = parser.parse_args()
    if args.check and not args.out:
        parser.error("--check 需要 --out")
    report = read(args.log, args.manifest, args.allow_missing_allocation)
    if "warning" in report:
        print(report["warning"], report["missingAllocation"])
    if args.out:
        save(report, args.out, args.check)
    print("warmups", report["warmups"], "timed", report["measurements"])
    for key, cell in report["results"].items():
        print(key, cell["ratiosP50"])
