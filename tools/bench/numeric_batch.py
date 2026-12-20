"""R17 同图数值计算与单批边界核对。离线读取 K70 状态流，不安装、不调用设备。"""
import argparse
import gzip
import hashlib
import json
import math
from pathlib import Path
import re
import struct

import r0

SEED = 0x170017
EDGES = ("add", "sub", "mul", "div", "mod", "abs", "round", "ceil", "floor")
CASES = ("add", "round", "ceil", "floor")
PATHS = ("JAVA", "RUST_COMPUTE")
SIZES = (8, 10_000, 100_000)
TEST = "top.bogey.touch_tool.runtime.engine.NumericBatchDeviceTest"
METRICS = ("ns", "drainedNs", "compiles", "compileNs", "ops", "jniCalls", "jniNs", "bytes",
           "alloc", "gc", "gcMs", "nativeBefore", "nativeAfter", "rustAllocated", "rustFreed", "rustAllocs",
           "rustLiveBefore", "rustLiveAfter", "rustPeak", "handles", "temperature", "thermal")


def require(ok, msg):
    if not ok:
        raise ValueError(msg)


def same(actual, expected):
    """Python 中布尔值可等于整数，记录复核时保留类型差别。"""
    return json.dumps(actual, sort_keys=True, allow_nan=False) == json.dumps(expected, sort_keys=True, allow_nan=False)


def unique(fields):
    """拒绝同一行两次上报同名计数，避免最后一个值覆盖错误。"""
    obj = dict(fields)
    require(len(obj) == len(fields), "回传字段重复")
    return obj


def raw_rows(data):
    """仅允许一个 compare 用例，所有状态行必须夹在开始和成功两条状态之间。"""
    lines = data.decode("utf-8-sig").strip().splitlines()
    require(lines and lines[-1] == "INSTRUMENTATION_CODE: -1" and
            sum(line.startswith("INSTRUMENTATION_CODE:") for line in lines) == 1 and
            [line for line in lines if line.startswith("OK (")] == ["OK (1 test)"], "JUnit 结束状态错误")
    rows, fields, state = [], {}, "begin"
    for line in lines:
        if line.startswith("INSTRUMENTATION_STATUS: "):
            name, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            require(name not in fields, "重复状态字段")
            fields[name] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = line.split(": ", 1)[1]
            if state == "running" and code == "2":
                require(set(fields) == {"r0"}, "缺失采样回传")
                item = json.loads(fields["r0"], object_pairs_hook=unique)
                require(isinstance(item, dict), "回传应为对象")
                rows.append(item)
            else:
                require(fields.get("class") == TEST and fields.get("test") == "compare" and
                        fields.get("current") == "1" and fields.get("numtests") == "1" and
                        fields.get("id") == "AndroidJUnitRunner" and "r0" not in fields, "用例不匹配")
                require((state, code) in (("begin", "1"), ("running", "0")), "测试失败、跳过或重复")
                state = "running" if state == "begin" else "end"
            fields = {}
        elif line.startswith(("INSTRUMENTATION_RESULT: shortMsg", "INSTRUMENTATION_FAILED")):
            raise ValueError("进程异常")
    require(not fields and state == "end" and len(rows) >= 2, "缺失回传或状态")
    return rows


def inputs():
    """按 java.util.Random.nextDouble 的 26+27 位生成固定种子样本。"""
    x = (SEED ^ 0x5DEECE66D) & ((1 << 48) - 1)

    def bits(n):
        nonlocal x
        x = (x * 0x5DEECE66D + 11) & ((1 << 48) - 1)
        return x >> (48 - n)

    tiny = math.ulp(0.0)
    normal = 2.0 ** -1022
    largest = float.fromhex("0x1.fffffffffffffp1023")
    values = [0.0, -0.0, 5., -5., -6., 1.5, -1.5, .5, -.5,
              math.nextafter(.5, -math.inf), math.nextafter(.5, math.inf),
              math.nextafter(-.5, -math.inf), math.nextafter(-.5, math.inf),
              tiny, -tiny, normal, -normal, 2147483647., 2147483647.5, 2147483648.,
              -2147483648., -2147483648.5, -2147483649., 4294967296., -4294967296.,
              math.nextafter(2.0 ** 63, 0), 2.0 ** 63, -(2.0 ** 63),
              math.nextafter(-(2.0 ** 63), -math.inf), largest, -largest, -2.75]
    for i in range(64):
        sample = ((bits(26) << 27) + bits(27)) / (1 << 53)
        values.append(math.ldexp(sample - .5, (2, 12, 33, 64)[i % 4]))
    return values


def convert(case, value):
    """先按 Java long 饱和再收窄 int。半整数前后使用精确分数，避免 x + 0.5 的二次舍入。"""
    if math.isnan(value):
        return 0
    if case == "round":
        if value >= 2 ** 63:
            n = 2 ** 63 - 1
        elif value <= -(2 ** 63):
            n = -(2 ** 63)
        else:
            top, bottom = value.as_integer_ratio()
            n = (2 * top + bottom) // (2 * bottom)
        return (n + (1 << 31)) % (1 << 32) - (1 << 31)
    if value >= 2 ** 31 - 1:
        return 2 ** 31 - 1
    if value <= -(2 ** 31):
        return -(2 ** 31)
    return math.ceil(value) if case == "ceil" else math.floor(value)


def edge_row(case):
    """独立计算每个输入的待写槽位值，保留双精度负零与 Java 有符号取余。"""
    integer = case in CASES[1:]
    values = inputs() + ([math.nan, math.inf, -math.inf] if integer else [])
    words = []
    for i, value in enumerate(values):
        if integer:
            raw = convert(case, value)
        else:
            b = (0., -0., -3., 3., 3., 2., -2., .5)[i % 8]
            if case == "mul" and abs(value) == float.fromhex("0x1.fffffffffffffp1023"):
                b = math.copysign(.5, b)
            result = {"add": lambda: 0. + value + b, "sub": lambda: value - b,
                      "mul": lambda: value * b, "div": lambda: value / b if b else 0.,
                      "mod": lambda: math.fmod(value, b) if b else 0., "abs": lambda: abs(value)}[case]()
            raw = struct.unpack(">Q", struct.pack(">d", result))[0]
        words.append(format(raw & ((1 << 64) - 1), "x"))
    return dict(kind="numericEdges", case=case, count=len(values), rejected=3 if integer else 0,
                jniCalls=7, raw=words)


def order(rounds):
    """每组各一次预热，计时轮对调执行顺序，禁止把独立 Java 针脚或 VM 分解计入吞吐。"""
    for size in SIZES:
        for case in CASES:
            for i in range(-1, rounds):
                for path in PATHS[::-1] if i % 2 else PATHS:
                    yield size, case, i, path


def shape(n, case, index, path):
    """取整的两次赋值分别占业务步，FOR 入口额外一步。"""
    iterations = n if case == "add" else n // 2
    last = n if case == "add" else iterations / 2 - 1 + dict(round=.5, ceil=.25, floor=.75)[case]
    value = n if case == "add" else convert(case, last)
    return dict(kind="numericBatch", case=case, path=path, round=index, writes=n,
                iterations=iterations, checked=n if index < 0 else 0, steps=n + 1, last=last, result=value)


def check_sample(row, key):
    expected = shape(*key)
    identity = {k: v for k, v in row.items() if k not in METRICS}
    if type(identity.get("last")) is float and identity["last"].is_integer():
        identity["last"] = int(identity["last"])
    require(same(identity, expected), f"步数、路径、顺序或结果不符 {key}")
    require(all(type(row.get(k)) is int and row[k] >= 0 for k in METRICS), f"计量缺失 {key}")
    require(row["drainedNs"] >= row["ns"] > 0 and row["temperature"] > 0 and row["handles"] == 0
            and max(row["compileNs"], row["jniNs"]) <= row["ns"],
            f"时间、环境或句柄不符 {key}")
    require(row["rustLiveAfter"] - row["rustLiveBefore"] == row["rustAllocated"] - row["rustFreed"]
            and row["rustPeak"] >= max(row["rustLiveBefore"], row["rustLiveAfter"]), f"分配计数不守恒 {key}")
    if row["path"] == "JAVA":
        require(all(row[k] == 0 for k in ("compiles", "compileNs", "jniCalls", "jniNs", "bytes",
                                          "rustAllocated", "rustFreed", "rustAllocs", "ops")),
                f"Java 计时混入原生工作 {key}")
    else:
        batches = (row["steps"] + 511) // 512
        require(row["jniCalls"] == 5 + 3 * batches and row["compiles"] == 1
                and row["ops"] >= row["steps"] and row["bytes"] >= 32 * row["steps"] + 40 * batches
                and row["compileNs"] > 0 and row["jniNs"] > 0
                and row["rustAllocated"] > 0 and row["rustAllocs"] > 0, f"批量推进或原生计量错误 {key}")


def analyze(data, manifest):
    """逐行核实，再独立统计同步返回与主队列屏障。无稳定热条件的比值仅供诊断。"""
    rows = raw_rows(data)
    header = rows[0]
    digests = manifest.get("sha256", {})
    rounds = header.get("rounds")
    require(manifest.get("serial") == "dae279cb" and manifest.get("model") == "23113RKC6C", "非 K70")
    require(set(digests) == {r0.PKG, r0.PKG + ".test"} and
            all(isinstance(s, str) and re.fullmatch("[a-f0-9]{64}", s) for s in digests.values()) and
            len(set(digests.values())) == 2, "安装摘要缺失或相同")
    require(type(rounds) is int and 2 <= rounds <= 10 and rounds % 2 == 0, "轮数应为 2 到 10 的偶数")
    require(type(header.get("sdk")) is int and header["sdk"] > 0 and
            same(header, dict(kind="numericStart", schema=1, model=manifest["model"], sdk=header["sdk"],
                              package=r0.PKG, rounds=rounds, seed=SEED, apk=digests[r0.PKG],
                              testApk=digests[r0.PKG + ".test"])), "环境或双包摘要不符")
    total = 0
    for case, row in zip(EDGES, rows[1:]):
        expected = edge_row(case)
        require(same(expected, row), f"数值边界或固定随机样本不一致 {case}")
        total += expected["count"]
    keys = list(order(rounds))
    samples = rows[len(EDGES) + 1:-1]
    require(len(samples) == len(keys) and
            same(rows[-1], dict(kind="numericEnd", samples=len(keys), handles=0)), "缺测或终态错误")
    groups = {}
    for row, key in zip(samples, keys):
        check_sample(row, key)
        if row["round"] >= 0:
            group = groups.setdefault(f"{row['case']}/{row['writes']}", {path: [] for path in PATHS})
            group[row["path"]].append(row)

    summary = {}
    for name, pair in groups.items():
        series = {}
        for path, block in pair.items():
            stats = {metric: r0.quantiles(sample[metric] for sample in block) for metric in METRICS}
            stats["jniSharePct"] = r0.quantiles(round(100 * sample["jniNs"] / sample["ns"], 3) for sample in block)
            stats["gcTotal"] = sum(sample["gc"] for sample in block)
            stats["gcMsTotal"] = sum(sample["gcMs"] for sample in block)
            series[path] = stats
        java, rust = pair.values()
        max_gap = max(abs(a["temperature"] - b["temperature"]) for a, b in zip(java, rust))
        thermal = max(sample["thermal"] for block in pair.values() for sample in block)
        ratios = {k: round(series[PATHS[0]][k]["p50"] / series[PATHS[1]][k]["p50"], 4)
                  for k in ("ns", "drainedNs", "alloc") if series[PATHS[1]][k]["p50"] > 0}
        summary[name] = dict(samples=series, javaOverRustP50=ratios,
                             maxPairTempGapTenthsC=max_gap, maxThermalStatus=thermal)
    return dict(logSha256=hashlib.sha256(data).hexdigest(), device=header, edges=total,
                memoryOnlyNonFinite=9, rustPeakScope="process-since-load", warmups=2 * len(summary), measurements=2 * rounds * len(summary),
                results=summary)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--manifest", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.check and not args.out:
        parser.error("--check 需要 --out")
    folder = args.log.parent
    manifest = json.loads((args.manifest or folder / "manifest.json").read_text("utf-8-sig"))
    artifacts = [folder / "app.apk", folder / "test.apk"]
    if any(p.exists() for p in artifacts):
        for path, suffix in zip(artifacts, ("", ".test")):
            require(hashlib.sha256(path.read_bytes()).hexdigest() == manifest["sha256"][r0.PKG + suffix],
                    "本机包与安装摘要不符")
    data = args.log.read_bytes()
    result = analyze(gzip.decompress(data) if args.log.suffix == ".gz" else data, manifest)
    if args.check:
        require(same(result, json.loads(args.out.read_text("utf-8-sig"))), "报告与原始记录不符")
    elif args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        with args.out.open("x", encoding="utf8") as stream:
            json.dump(result, stream, ensure_ascii=False, allow_nan=False, indent=2)
            stream.write("\n")
    print("edges", result["edges"], "warmups", result["warmups"], "timed", result["measurements"])
    for case, cell in result["results"].items():
        print(case, cell["javaOverRustP50"], "tempGap", cell["maxPairTempGapTenthsC"],
              "thermal", cell["maxThermalStatus"])
