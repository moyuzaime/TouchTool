"""R22 日志慢写、计数重试和错误风暴验证。只读取 K70 隔离测试宿主已保存的证据。"""
import argparse
import gzip
from pathlib import Path

from r16_freeze import PKG, canonical, manifest, parse, require, sha
from r18_branches import save

PREFIX = "top.bogey.touch_tool.bean.save.log."
TEST = PREFIX + "DetailPressureDeviceTest#"
REGRESSION = PREFIX + "DetailFailureDeviceTest#"
SCALAR = PREFIX + "DetailScalarDeviceTest#"
SCALAR_CASES = ("originalJsonAndRawOrder", "scalarAndShapeChangesPersist",
                "unchangedParentStillRecoversAndPublishesChildren")
PRIOR = ("recoverFailedRootWithoutOverwritingNext", "recoverCountAndResetGeneration",
         "clearWhileWritingAndRejectLateFinish", "clearDuringFreezeSuppressesStaleNotification",
         "clearDuringFailedFinishKeepsReplacement", "unavailableStorageDoesNotBreakCleanup",
         "pressureAndOversizeRoundTrip")


def load_install(record):
    """同一份安装清单可交给 T11 两个引擎与可见性测试。原包仍在时直接核对摘要。"""
    try:
        info = manifest(record.read_bytes())
    except (KeyError, AttributeError, TypeError) as error:
        raise ValueError("安装记录无效") from error
    require(len(set(info["sha256"].values())) == 2, "安装包摘要重复")
    files = {PKG: record.with_name("app.apk"), PKG + ".test": record.with_name("test.apk")}
    if any(p.exists() for p in files.values()):
        for name, path in files.items():
            require(path.is_file() and sha(path.read_bytes()) == info["sha256"][name], "安装包摘要不符 " + name)
    return info


def verify_install(env, expected):
    """跨进程和跨套件复核相同设备、应用与测试 APK，避免同版本号混测。"""
    if expected is not None:
        require(env.get("serial") == expected["serial"] and env.get("model") == expected["model"]
                and env.get("apk") == expected["sha256"], "设备或 APK 与安装清单不符")


def expected():
    """父动作有子节点时必须保存终态，优化模式仅可跳过无变化的叶子。"""
    def row(case, fast, writes, publishes=1, errors=0, lost=0, **extra):
        return dict(kind="logPressure", case=case, fast=fast, writes=writes, publishes=publishes,
                    pending=0, pendingBytes=0, errors=errors, lost=lost, **extra)

    retry, stalled, storm = [], [], []
    for fast in (False, True):
        retry.append(row("countRetry", fast, 1, publishes=2, errors=1, chars=131073))
        stalled.append(row("blocked", fast, 1 if fast else 2, events=2))
        stalled.append(row("independent", not fast, 3 if fast else 4, events=4))
        storm.append(row("faultStorm", fast, 33, errors=32, lost=16, events=18, storageReports=5,
                         openReports=5, listenerReports=5, openErrors=16, listenerErrors=16))
    return {TEST + "recoverCountWithoutRewritingLargeBody": retry,
            TEST + "stalledPublisherOnlyBlocksOwnReaders": stalled,
            TEST + "faultStormRetainsDeliveryAndRedactsDiagnostics": storm}


def _tests(data, count, rows):
    """禁止跳过、崩溃及脱敏哨兵泄漏。"""
    require(not any(s in data for s in (b"INSTRUMENTATION_FAILED", b"INSTRUMENTATION_RESULT: shortMsg",
                                       b"FAILURES!!!", b"INSTRUMENTATION_STATUS: stack=", b"Process crashed.",
                                       b"r22-sensitive-value")), "异常或敏感内容泄漏")
    return parse(data, count, rows)


def analyze(data, prior=None, scalar=None):
    """所有丢失必须来自明确的拒写注入。普通并发、超大正文补发和恢复期不能丢失。"""
    report = _tests(data, 3, 8)
    require(canonical(report) == canonical(expected()), "交付、排空、重试或限频计数不符")
    result = dict(logSha256=sha(data), methods=3, rows=8, cases=report)
    if prior is not None:
        require(set(_tests(prior, 7, 0)) == {REGRESSION + m for m in PRIOR}, "历史故障回归不完整")
        result.update(regressionSha256=sha(prior), regressionMethods=7)
    if scalar is not None:
        require(set(_tests(scalar, 3, 0)) == {SCALAR + m for m in SCALAR_CASES}, "标量快照回归不完整")
        result.update(scalarSha256=sha(scalar), scalarMethods=3)
    return result


def read(log, record=None, regression=None, scalar=None):
    """压缩归档和原文使用同一份解压摘要。"""
    def raw(path):
        return gzip.decompress(path.read_bytes()) if path.suffix == ".gz" else path.read_bytes()

    device = load_install(record or log.with_name("manifest.json"))
    for path in (regression, scalar):
        if path is not None and log.parent.resolve() != path.parent.resolve():
            previous = load_install(path.with_name("manifest.json"))
            require(device["sha256"] == previous["sha256"], "主测与回归的安装包摘要不一致")
    result = analyze(raw(log), raw(regression) if regression else None, raw(scalar) if scalar else None)
    result["device"] = device
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--manifest", type=Path)
    parser.add_argument("--regression", type=Path)
    parser.add_argument("--scalar", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.check and not args.out:
        parser.error("--check 需要 --out")
    summary = read(args.log, args.manifest, args.regression, args.scalar)
    if args.out:
        save(summary, args.out, args.check)
    print("methods", summary["methods"], "rows", summary["rows"], "regression", summary.get("regressionMethods", 0),
          "scalar", summary.get("scalarMethods", 0))
