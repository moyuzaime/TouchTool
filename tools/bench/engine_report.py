"""读取隔离压测包的原始输出，核对实际执行路径并汇总 R10～R13 指标。"""
from argparse import ArgumentParser
from collections import defaultdict
import gzip
import json
import math
from pathlib import Path
import re


def read_status(path):
    """保留每个 JSON 状态行。测试失败或截断时不产生通过报告。"""
    data = path.read_bytes()
    text = data.decode("utf-16" if data.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig")
    if any(s in text for s in ("FAILURES!!!", "INSTRUMENTATION_FAILED:", "Process crashed.")):
        raise ValueError(f"{path} 测试失败，原始输出需要单独留存")
    rows = []
    for line in text.splitlines():
        match = re.search(r"(?:INSTRUMENTATION_STATUS: )?r0=(\{.*\})\s*$", line)
        if match:
            rows.append(json.loads(match.group(1)))
    if not rows and all(line.startswith("{") for line in text.splitlines() if line.strip()):
        rows = [json.loads(line) for line in text.splitlines() if line.strip()]
    if not rows:
        raise ValueError(f"{path} 缺少 r0 状态行")
    if "INSTRUMENTATION_STATUS:" in text and not re.search(r"OK \(\d+ tests?\)", text):
        raise ValueError(f"{path} 输出缺少完成标记")
    return rows


def require(condition, message):
    if not condition:
        raise ValueError(message)


def summarize(rows):
    """分批核验。保留预热原始行，统计最近秩 P50/P95 和最大值。"""
    grouped = defaultdict(dict)
    result = {}
    for row in rows:
        kind = row.get("kind")
        if kind == "env":
            continue
        if kind == "memory":
            require(row["handles"] == 0, "清理后句柄仍存活")
            require("memory" not in result, "重复原生内存采样")
            result["memory"] = row
            continue
        require(kind in {"engine", "loop"}, f"未知数据 {kind}")
        n, case, index = row["n"], row["case"], row["round"]
        require("error" not in row and row["actual"] == n, f"{case} 输出不符")
        if kind == "engine":
            require(row["steps"] == row["sleeps"] == n, f"{case} 步数不符")
            require(row["nativeRuns"] == 1 and row["path"] == "RUST_VM", f"{case} 执行路径不符")
            require(0 <= row["cachedBytes"] <= 16 * 1024**2, "超过计划预算")
            if case == "T13" and index >= 0:
                require(row["hits"] == 1 and row["compiles"] == 0, "重复启动未命中")
            if case == "compile":
                require(row["compiles"] == 1, "冷编译未执行")
            if case == "depth":
                require(abs(row["firstDepth"] - row["lastDepth"]) <= 2, "顺序栈深异常")
        else:
            require(row["engine"] in ("java", "rust"), "缺少循环执行路径")
            expected = "JAVA" if row["engine"] == "java" else "RUST_COMPUTE"
            require(row["path"] == expected, f"{case} 发生回退")
            require(row["steps"] == n * (2 if case == "mixed" else 1) + 1, "循环进度不符")
            case += "/" + row["engine"]
        name = f"{case}/{n}"
        require(index not in grouped[name], f"{name} 重复样本 {index}")
        grouped[name][index] = row
    require(grouped, "无性能样本")
    for name, samples in sorted(grouped.items()):
        warm = samples.pop(-1, None)
        count = len(samples)
        require(count > 0 and sorted(samples) == list(range(count)), f"{name} 轮次缺失")
        item = {"rounds": count, "warmed": warm is not None}
        for key in sorted(samples[0]):
            if key in {"round", "n"} or type(samples[0][key]) not in (int, float):
                continue
            values = sorted(row[key] for row in samples.values())
            item[key] = {"p50": values[math.ceil(count * 0.5) - 1],
                         "p95": values[math.ceil(count * 0.95) - 1], "max": values[-1]}
        result[name] = item
    return result


def validate(summary):
    """正式样本达到指定规模才允许归入完整阶段报告。"""
    for n in (1000, 3000, 10000):
        for case in ("compile", "T01-probe"):
            row = summary[f"{case}/{n}"]
            minimum = 30 if case == "T01-probe" and n == 1000 else 10
            require(row["warmed"] and row["rounds"] >= minimum, f"{case}/{n} 缺少轮次或预热")
    require(summary["T13/1000"]["rounds"] >= 100, "T13 至少 100 次启动")
    require(summary["depth/50000"]["rounds"] >= 1, "五万张链未验证")
    require(summary["memory"]["n"] == 10000, "缺少万卡内存采样")


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--full", action="store_true")
    args = parser.parse_args()
    rows = [row for log in args.logs for row in read_status(log)]
    summary = summarize(rows)
    if args.full:
        validate(summary)
    args.out.mkdir(parents=True, exist_ok=True)
    body = "".join(json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n" for row in rows)
    (args.out / "samples.jsonl.gz").write_bytes(gzip.compress(body.encode(), mtime=0))
    (args.out / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
                                            encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
