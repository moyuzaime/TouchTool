"""R21 文本双路径离线验收，逐条核对 UTF-16、浮点位值、异常和批量控制流。"""
import argparse
import gzip
import json
from pathlib import Path
from statistics import median
import struct

if __package__:
    from .r16_freeze import canonical, parse, require, sha
else:
    from r16_freeze import canonical, parse, require, sha

PREFIX = "top.bogey.touch_tool.runtime.engine.TextValuesDeviceTest#"
PATHS = ("JAVA", "RUST_FRAMES")


def units(value):
    """保留单独的代理项，不能用 UTF-8 替换字符代替。"""
    return "null" if value is None else value.encode("utf-16-be", "surrogatepass").hex()


def _pair(sample, result, values, observed, writes=0, error=None, loops=0, trial=0):
    """一次控制事件传 7 字，单独计算循环的 REPEAT、COMPLETE 和成功终态。"""
    steps = writes + (1 + 2 * loops if loops else 1 if error else 2)
    events = steps + (0 if error else 1) + (loops + 1 if loops else 0)
    table = 3 * 5 + 4 * writes + (9 if loops else 0)
    rows = []
    for frames, path in enumerate(PATHS):
        row = dict(kind="textValue", sample=sample, path=path, steps=steps, evaluations=values,
                   exit=error or str(result).lower(), observed=observed,
                   jni=events + 3 if frames else 0, bytes=(table + 7 * events) * 8 if frames else 0)
        if trial:
            row["round"] = trial
        rows.append(row)
    return rows[::-1] if trial and trial % 2 == 0 else rows


def _expected():
    """原 Java 语义。分割按码点，截取按一基闭区间，数字抽取不把指数拼回尾数。"""
    out = dict(slices=[], splitSnapshots=[], replaceAndCompare=[], numbers=[], numberLocales=[], failures=[], batches=[])
    out["jsonBranch"] = _pair("json/false", False, 2, "false") + _pair("json/true", True, 2, "true")
    source = "A中🚀e\u0301B".encode("utf-16-be")
    for i, (start, end) in enumerate(((3, 4), (4, 3), (3, 3), (4, 4), (0, -1), (-4, -5), (5, 6),
                                      (-2147483648, 2147483647), (-2, -1))):
        size = len(source) // 2
        a, b = sorted(max(1, min(size, size + j + 1 if j < 0 else j)) for j in (start, end))
        text = source[2 * a - 2:2 * b].hex()
        out["slices"].extend(_pair(f"slice/{i}", text == units("🚀"), 3, text))
    out["slices"].extend(_pair("slice/empty", False, 3, ""))
    for i, parts in enumerate((list("A🚀e\u0301"), ["中", "🚀", "\u00a0"], ["a", "", "b"],
                               ["甲", "乙"], ["", "", "x"], [], [])):
        observed = str(len(parts)) + ":" + ",".join(map(units, parts))
        out["splitSnapshots"].extend(_pair(f"split/{i}", False, 2, observed, writes=2))
    # 正则全串匹配和字典序是两个相互独立的输出，忽略大小写不展开 ß。
    for i, (value, match, sign) in enumerate((("中+🚀+", True, 0), ("ab[12]cd", True, 0),
            ("abc", True, 1), (None, True, 0), ("straße", False, 1), ("AB", False, -1),
            ("abc", False, -1), ("e\u0301", False, -1))):
        out["replaceAndCompare"].extend(_pair(f"replace/{i}", match, 2, f"{units(value)}/{sign}"))
    for i, numbers in enumerate(((-12.50, 3, 5, -0.0), (1, -6, 3, 25, 4),
                                (9007199254740993, 0.10000000000000001), (-0.0,), (), ())):
        bits = ",".join(format(int.from_bytes(struct.pack(">d", n), "big"), "x") for n in numbers)
        out["numbers"].extend(_pair(f"number/{i}", bool(numbers and numbers[0] > 0), 3, bits, writes=1))
    for locale, formatted in (("en-US", "-12.3457"), ("de-DE", "-12,3457")):
        out["numberLocales"].extend(_pair(f"locale/{locale}", True, 3, formatted))
    for name in ("split", "replace", "overflow"):
        overflow = name == "overflow"
        error = "IllegalArgumentException" if overflow else "PatternSyntaxException"
        out["failures"].extend(_pair("bad/" + name, False, int(overflow), name, error=error))
    for length in (32, 32768):
        for count in (1, 32):
            for trial in range(1, 5):
                out["batches"].extend(_pair(f"batch/{length}/{count}", True, 4 * count, str(length),
                                            loops=count, trial=trial))
    return out


def _profile(batches):
    """每组先预热一对，4 次有序测量。分配为进程 ART 差值，缺测按 -1 保留。"""
    results = []
    for name, paths in batches.items():
        _, units_count, repeats = name.split("/")
        group = dict(utf16=int(units_count), iterations=int(repeats))
        for path, records in paths.items():
            elapsed, inputs, allocations = zip(*records)
            group[path] = dict(elapsedMedianNs=median(elapsed), inputMedianNs=median(inputs),
                               allocationMedian=median(allocations) if min(allocations) >= 0 else None,
                               missingAllocations=allocations.count(-1))
        results.append(group)
    return results


def verify_text(data):
    """逐项绑定方法、双路径顺序和原始结果。计时仅用于短测诊断，不设置相对加速门槛。"""
    raw = data if isinstance(data, bytes) else Path(data).read_bytes()
    if raw.startswith(b"\x1f\x8b"):
        raw = gzip.decompress(raw)
    tests = parse(raw, 8, 108)
    expected = _expected()
    require(set(tests) == {PREFIX + key for key in expected}, "文本测试身份错误")
    frames, batches = [], {}
    for method, refs in expected.items():
        rows = tests[PREFIX + method]
        require(len(rows) == len(refs), "状态行数不符 " + method)
        for index, (row, ref) in enumerate(zip(rows, refs), 1):
            label = f"{method} 第 {index} 条 {ref['sample']}"
            if method == "batches":
                values = tuple(row.pop(key, None) for key in ("elapsedNs", "inputNs", "allocated"))
                require(all(type(v) is int and v < 2 ** 63 for v in values)
                        and 0 < values[1] <= values[0] and values[2] >= -1, "批量耗时或分配无效 " + label)
                paths = batches.setdefault(ref["sample"], {path: [] for path in PATHS})
                paths[ref["path"]].append(values)
            require(canonical(row) == canonical(ref), "文本结果、顺序或事件不符 " + label)
            if ref["path"] == "RUST_FRAMES":
                frames.append(row)
    return dict(sha256=sha(raw), methods=len(tests), rows=sum(map(len, tests.values())), pairs=len(frames),
                steps=sum(row["steps"] for row in frames), evaluations=sum(row["evaluations"] for row in frames),
                expectedErrors=len(expected["failures"]) // 2, frameJni=sum(row["jni"] for row in frames),
                frameBytes=sum(row["bytes"] for row in frames), batches=_profile(batches))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("text", type=Path, help="TextValuesDeviceTest 原始或 gzip 日志")
    args = parser.parse_args()
    print(json.dumps(verify_text(args.text), ensure_ascii=False, indent=2))
