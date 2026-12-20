"""R19 K70 集合基准离线验收。对照混合帧、原始 Java 和预检回退，峰值采样只在预热轮进行。"""
import argparse
import gzip
import json
from pathlib import Path

from r0 import quantiles
from r16_freeze import PKG, canonical, manifest, parse, require, sha, unique

TEST = "top.bogey.touch_tool.runtime.engine.CollectionBatchDeviceTest#compare"
CASES = ("QUERY", "MUTATE", "FOREACH")
SIZES = (8, 1000, 10000)
METRICS = ("ns", "drainedNs", "compileNs", "jniNs", "alloc", "gc", "gcMs", "javaBefore", "javaAfter",
           "nativeBefore", "nativeAfter", "peakSamples", "javaPeak", "nativePeak", "rustAllocated", "rustFreed",
           "rustAllocs", "rustLiveBefore", "rustLiveAfter", "rustPeak", "temperature", "thermal")


def shape(n, case, index, candidate):
    """独立由任务图推导结果、业务步和 JNI 账目。循环每次一次 REPEAT，最后有 COMPLETE 与 DONE。"""
    frames = candidate and case != "FOREACH"
    fallback = candidate and not frames
    steps = {"QUERY": n + 2, "MUTATE": 2 * n + 7, "FOREACH": 2 * n + 3}[case]
    value = {"QUERY": 6 * n * n + 3 * n, "FOREACH": 4 * n * n + 3 * n, "MUTATE": n * (n + 1) - 2}[case]
    ops = steps + n + 2 if frames else 0
    # 条件、循环、跳出各占 5、5、4 个 long。每个单出口动作再占 4 个 long。
    # 每次运行除控制分派外还有 open、cancel 和 close 三次调用。
    words = 14 + 4 * (1 if case == "QUERY" else 7)
    return dict(kind="collections", case=case, path="RUST_FRAMES" if frames else "JAVA_FALLBACK" if fallback else "JAVA",
                round=index, size=n, steps=steps, result=value, fallback="LIST_FOREACH" if fallback else "",
                ops=ops, jniCalls=ops + 3 if frames else 0, bytes=8 * words + 56 * ops if frames else 0, handles=0)


def validate(row, key):
    """逐样本检查口径、计量完整性和内存守恒，拒绝用回退样本冒充混合执行。"""
    target = shape(*key)
    require(set(row) == set(target) | set(METRICS) and all(type(row[k]) is int and row[k] >= 0 for k in METRICS),
            f"计量缺失或无效 {key}")
    for k, expected in target.items():
        require(type(row[k]) is type(expected) and row[k] == expected, f"{key} {k} 预期 {expected} 实际 {row[k]}")
    require(0 < row["ns"] <= row["drainedNs"] and row["alloc"] > 0 and row["temperature"] > 0,
            f"时间或 ART 计量无效 {key}")
    require(row["rustLiveAfter"] - row["rustLiveBefore"] == row["rustAllocated"] - row["rustFreed"]
            and row["rustPeak"] >= max(row["rustLiveBefore"], row["rustLiveAfter"]), f"原生内存不守恒 {key}")
    if target["path"] == "RUST_FRAMES":
        require(0 < row["jniNs"] <= row["ns"] and 0 < row["compileNs"] <= row["ns"]
                and row["rustAllocated"] > 0 and row["rustAllocs"] > 0, f"混合帧计量无效 {key}")
    else:
        require(all(row[k] == 0 for k in ("jniNs", "compileNs", "rustAllocated", "rustFreed", "rustAllocs")),
                f"Java 路径存在原生调用 {key}")
    if row["round"] == -1:
        require(row["peakSamples"] >= 2 and all(row[heap + "Peak"] >= max(row[heap + "Before"], row[heap + "After"]) > 0
                                                for heap in ("java", "native")), f"预热双堆观测不足 {key}")
    else:
        require(row["rustLiveAfter"] == row["rustLiveBefore"] and
                row["peakSamples"] == row["javaPeak"] == row["nativePeak"] == 0, f"计时混入峰值采样或未释放 {key}")


def summarize(rows):
    """分开报告两侧预热的观测峰值与正式轮的最近秩，保留热状态差异供解释。"""
    result = {}
    for path in dict.fromkeys(r["path"] for r in rows):
        warm, *timed = (r for r in rows if r["path"] == path)
        stats = {k: quantiles(r[k] for r in timed) for k in
                 ("ns", "drainedNs", "alloc", "compileNs", "jniNs", "jniCalls", "bytes", "rustAllocated", "rustFreed")}
        stats.update(gc=sum(r["gc"] for r in timed), gcMs=sum(r["gcMs"] for r in timed),
                     rustPeakProcess=max(r["rustPeak"] for r in timed),
                     warmup={k: warm[k] for k in ("javaBefore", "nativeBefore", "javaPeak", "nativePeak", "peakSamples")})
        result[path] = stats
    candidate = rows[0]["path"]
    ratios = {k: round(result["JAVA"][k]["p50"] / result[candidate][k]["p50"], 4)
              for k in ("ns", "drainedNs", "alloc")}
    return dict(candidate=candidate, paths=result, javaOverCandidateP50=ratios,
                thermalMax=max(r["thermal"] for r in rows[2:]),
                tempGapMaxTenthsC=max(abs(a["temperature"] - b["temperature"])
                                      for a, b in zip(rows[2::2], rows[3::2])))


def analyze(data, metadata):
    """方法内每一轮固定交错两条路径，释放记录必须在当前图的末尾。"""
    try:
        device = manifest(metadata)
    except (KeyError, TypeError, AttributeError) as e:
        raise ValueError("安装记录无效") from e
    hashes = device["sha256"]
    require(len(set(hashes.values())) == 2, "安装包摘要重复")
    require(not any(s in data for s in (b"INSTRUMENTATION_FAILED", b"INSTRUMENTATION_RESULT: shortMsg",
                                         b"FAILURES!!!", b"INSTRUMENTATION_STATUS: stack=")), "JUnit 异常")
    methods = parse(data, 1, data.count(b"INSTRUMENTATION_STATUS: r0="))
    require(set(methods) == {TEST} and len(methods[TEST]) >= 2, "测试身份或记录数错误")
    header, *body, end = methods[TEST]
    rounds = header.get("rounds")
    require(type(rounds) is int and 2 <= rounds <= 10 and rounds % 2 == 0, "对照轮数无效")
    require(type(header.get("sdk")) is int and header["sdk"] > 0 and canonical(header) == canonical(
        dict(kind="collectionsStart", schema=1, model=device["model"], sdk=header["sdk"], package=PKG,
             rounds=rounds, apk=hashes[PKG], testApk=hashes[PKG + ".test"])), "设备与应用摘要不符")
    width = 2 * (rounds + 1)
    groups = len(CASES) * len(SIZES)
    require(len(body) == groups * (width + 1) and canonical(end) == canonical(
        dict(kind="collectionsEnd", samples=groups * width, handles=0, active=0)), "记录残缺或终态错误")
    pos, results = 0, {}
    for n in SIZES:
        for case in CASES:
            block = body[pos:pos + width]
            for i, row in enumerate(block):
                index = i // 2 - 1
                validate(row, (n, case, index, index % 2 != i % 2))
            pos += width
            require(canonical(body[pos]) == canonical(dict(kind="collectionsRelease", size=n, case=case,
                    refs=width * 2, retained=0, active=0, handles=0)), f"集合或原生实例残留 {n}/{case}")
            pos += 1
            results[f"{case}/{n}"] = summarize(block)
    return dict(logSha256=sha(data), device=device, run=header, warmups=2 * groups,
                measurements=2 * rounds * groups, releasedRefs=width * groups * 2,
                rustPeakScope="process-since-load", heapPeakScope="2ms-warmup-sampled", results=results)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--manifest", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.check and not args.out:
        parser.error("--check 需要 --out")
    data = args.log.read_bytes()
    report = analyze(gzip.decompress(data) if args.log.suffix == ".gz" else data,
                     (args.manifest or args.log.with_name("manifest.json")).read_bytes())
    files = {PKG: args.log.with_name("app.apk"), PKG + ".test": args.log.with_name("test.apk")}
    if any(p.exists() for p in files.values()):
        for package, path in files.items():
            require(path.is_file() and sha(path.read_bytes()) == report["device"]["sha256"][package],
                    f"本机包摘要不符 {package}")
    if args.check:
        require(canonical(report) == canonical(json.loads(args.out.read_bytes(), object_pairs_hook=unique)),
                "报告与原始证据不符")
    elif args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        with args.out.open("x", encoding="utf8") as stream:
            json.dump(report, stream, ensure_ascii=False, indent=2, allow_nan=False)
            stream.write("\n")
    print("warmups", report["warmups"], "timed", report["measurements"], "released", report["releasedRefs"])
    for key, cell in report["results"].items():
        print(key, cell["candidate"], cell["javaOverCandidateP50"], "tempGap", cell["tempGapMaxTenthsC"])
