"""R18 K70 并行调度离线验收。读取完整 BranchScheduleDeviceTest 原始输出及同批次安装记录。"""
import argparse
import gzip
import json
from pathlib import Path

from r16_freeze import PKG, canonical, manifest, parse, require, sha, unique

TEST = "top.bogey.touch_tool.runtime.engine.BranchScheduleDeviceTest#"
METHODS = {
    "admissionAndPause": ("RESUME", "LIMIT", "EARLY"),
    "parentEndsBeforeChildren": ("STOP_PAUSED", "TIMEOUT"),
    "failedBranchDoesNotCompleteParent": ("FAILURE",),
}
WIDTHS = (2, 4, 8)
PATHS = ("JAVA", "RUST_FRAMES")
COUNTERS = ("accepted", "rejected", "stopped", "late", "rootStopped", "result", "errors")


def expected(case, n, path):
    """按图推导。获准分支在限额场景只有一半，超时和暂停后停止都在父运行结束后回调。"""
    late = n if case in ("TIMEOUT", "STOP_PAUSED") else 0
    rejected = n // 2 if case == "LIMIT" else 0
    stopped = n - 1 if case == "EARLY" else 1 if case == "FAILURE" else late
    return dict(kind="r18Branches", case=case, path=path, branches=n,
                accepted=n - rejected, rejected=rejected, stopped=stopped, late=late,
                rootStopped=case == "STOP_PAUSED", rootSteps=1 if case == "STOP_PAUSED" else 2,
                result=case in ("RESUME", "EARLY"), errors=int(case == "FAILURE" and path == "RUST_FRAMES"),
                registry=0, active=0, permits=0, monitor=0, handleDelta=0)


def analyze(data, metadata):
    """逐方法核对 36 行及两条路径的状态。JUnit 方法顺序可变，方法内严格按提交顺序验收。"""
    try:
        device = manifest(metadata)
    except (KeyError, TypeError, AttributeError) as e:
        raise ValueError("无效安装记录") from e
    require(len(set(device["sha256"].values())) == 2, "两个安装包摘要相同")
    text = data.decode("utf-8-sig")
    require(not any(s in text for s in ("INSTRUMENTATION_FAILED", "INSTRUMENTATION_RESULT: shortMsg",
                                       "INSTRUMENTATION_STATUS: stack=", "FAILURES!!!", "Process crashed.")),
            "运行异常")
    lines = [line for line in text.splitlines() if line.strip()]
    require([s for s in lines if s.startswith("OK (")] == ["OK (3 tests)"] and
            lines[-2:] == ["OK (3 tests)", "INSTRUMENTATION_CODE: -1"], "JUnit 结束状态错误")
    groups = parse(data, len(METHODS), 36)
    require(set(groups) == {TEST + name for name in METHODS}, "用例名称不符")
    summary = {}
    for method, cases in METHODS.items():
        keys = [(case, n, path) for case in cases for n in WIDTHS for path in PATHS]
        block = groups[TEST + method]
        require(len(keys) == len(block), f"用例采样数错误 {method}")
        for key, row in zip(keys, block):
            case, n, path = key
            ms = row.pop("ms", None)
            floor = {"RESUME": 80, "TIMEOUT": 1500}.get(case, 0)
            require(type(ms) is int and ms >= floor, f"等待时间错误 {key}")
            target = expected(case, n, path)
            if canonical(row) != canonical(target):
                changed = sorted(k for k in row.keys() | target.keys() if k not in row or k not in target or
                                 canonical(row[k]) != canonical(target[k]))
                raise ValueError(f"分支行为不符 {key} {changed}")
            counts = summary.setdefault(case, dict.fromkeys(COUNTERS, 0))
            for field in COUNTERS:
                counts[field] += row[field]
    totals = {k: sum(row[k] for row in summary.values()) for k in COUNTERS}
    return dict(logSha256=sha(data), device=device, methods=len(groups), rows=sum(map(len, groups.values())),
                cases=summary, totals=totals)


def read(log, record=None):
    """同目录仍有 APK 时两个都校验；归档副本用 --check 同时核对原始日志与设备安装记录。"""
    data = log.read_bytes()
    metadata = (record or log.with_name("manifest.json")).read_bytes()
    report = analyze(gzip.decompress(data) if log.suffix == ".gz" else data, metadata)
    files = {PKG: log.with_name("app.apk"), PKG + ".test": log.with_name("test.apk")}
    if any(p.exists() for p in files.values()):
        for package, path in files.items():
            require(path.is_file() and sha(path.read_bytes()) == report["device"]["sha256"][package],
                    f"安装包摘要不符 {package}")
    return report


def save(report, out, check):
    """首次写入拒绝覆盖。归档校验要求所有计数、安装信息和原始日志哈希一致。"""
    if check:
        require(canonical(report) == canonical(json.loads(out.read_bytes(), object_pairs_hook=unique)),
                "报告与原始证据不符")
    else:
        out.parent.mkdir(parents=True, exist_ok=True)
        with out.open("x", encoding="utf8") as stream:
            json.dump(report, stream, ensure_ascii=False, indent=2, allow_nan=False)
            stream.write("\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--manifest", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.check and not args.out:
        parser.error("--check 需要 --out")
    result = read(args.log, args.manifest)
    if args.out:
        save(result, args.out, args.check)
    print("methods", result["methods"], "rows", result["rows"], result["totals"])
