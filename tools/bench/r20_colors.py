"""R20 颜色卡 K70 短测离线复核。图片来自合成样本，点击仅统计测试替身截获的手势。"""
import argparse
import gzip
import json
from pathlib import Path

from r16_freeze import PKG, canonical, manifest, parse, require, sha
from r18_branches import save

TEST = "top.bogey.touch_tool.service.ColorFrameDeviceTest#"


def expected():
    """按每张卡的取图方式推导释放次数。缺帧返回空租约，外部图片不经截图入口。"""
    def row(case, captures, missing=0, presses=0, linked=False):
        return {"kind": "colorFrame", "case": case, "captures": captures, "linked": linked,
                "ownedReleased": captures - missing, "mockPresses": presses, "sourceReadable": True}

    return {
        "pixelAlphaAndBounds": [row("pixel", 9, 1), row("pixel", 0, linked=True)],
        "matchAndRetry": [row("match", 9, 2), row("match", 0, linked=True)],
        "cachedReaderSurvivesReplacement": [
            {"kind": "colorFrame", "case": "cached", "captures": 2, "recycled": True}],
        "cropAndMockedClicks": [row("clip", 10, 1, 8)],
        "screenChangesDiscardPendingPresses": [row("moveOnCapture", 1), row("moveAfterPress", 1, presses=1)],
    }


def analyze(data, metadata):
    """只接受五个目标方法全部通过的原始状态流，各方法内次序固定。"""
    try:
        device = manifest(metadata)
    except (KeyError, AttributeError, TypeError) as error:
        raise ValueError("安装记录无效") from error
    require(len(set(device["sha256"].values())) == 2, "安装包摘要重复")
    require(not any(s in data for s in (b"INSTRUMENTATION_FAILED", b"INSTRUMENTATION_RESULT: shortMsg",
                                       b"FAILURES!!!", b"INSTRUMENTATION_STATUS: stack=", b"Process crashed.")),
            "存在异常记录")
    lines = [line for line in data.splitlines() if line.strip()]
    require([line for line in lines if line.startswith(b"OK (")] == [b"OK (5 tests)"] and
            lines[-2:] == [b"OK (5 tests)", b"INSTRUMENTATION_CODE: -1"], "JUnit 结束状态错误")
    graph = expected()
    tests = parse(data, len(graph), 8)
    require(set(tests) == {TEST + name for name in graph}, "测试类或方法不符")
    rows = []
    for name, target in graph.items():
        block = tests[TEST + name]
        require(canonical(block) == canonical(target), f"取帧、释放或模拟点击不符 {name}")
        rows.extend(block)
    owned = sum(r.get("ownedReleased", 0) for r in rows)
    acquired = sum(r["captures"] for r in rows)
    shared = next(r["captures"] for r in rows if r["case"] == "cached")
    return dict(logSha256=sha(data), device=device, methods=len(tests), rows=len(rows),
                captures=acquired, cachedReaders=shared, missing=acquired - owned - shared,
                ownedReleased=owned, linkedCases=sum(r.get("linked", False) for r in rows),
                mockPresses=sum(r.get("mockPresses", 0) for r in rows), cases=rows)


def read(log, record=None):
    """同批次仍留包时复算应用与测试包的哈希，归档用 --check 绑定安装清单与原始日志。"""
    raw = log.read_bytes()
    metadata = (record or log.with_name("manifest.json")).read_bytes()
    result = analyze(gzip.decompress(raw) if log.suffix == ".gz" else raw, metadata)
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
    args = parser.parse_args()
    if args.check and not args.out:
        parser.error("--check 需要 --out")
    report = read(args.log, args.manifest)
    if args.out:
        save(report, args.out, args.check)
    print({k: v for k, v in report.items() if k not in ("cases", "device", "logSha256")})
