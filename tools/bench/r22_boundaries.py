"""核对 R22 受控权限/屏幕、内存通知及独立窗口日志，不将未授权视作可见。"""
import argparse
import gzip
import json
from pathlib import Path

if __package__:
    from .r16_freeze import canonical, parse, require, sha
else:
    from r16_freeze import canonical, parse, require, sha

BASE = "top.bogey.touch_tool."
SYSTEM = BASE + "runtime.engine.SystemBoundaryDeviceTest#"
WINDOW = BASE + "utils.float_window_manager.LogWindowBoundaryDeviceTest#"


def _raw(data):
    raw = data if isinstance(data, bytes) else Path(data).read_bytes()
    return gzip.decompress(raw) if raw.startswith(b"\x1f\x8b") else raw


def _expected(weights, permitted):
    """屏幕触发卡保持 Java 入口。回调覆盖 UI 隐藏、后台、完全回收三档。"""
    return {
        SYSTEM + "revokeAfterRegistration": [
            dict(kind="controlledRevoke", path=path, calls=1, checks=1, unknown=1, progress=step,
                 stopped=True, consumed=0) for path, step in (("JAVA", 1), ("RUST_VM", 1), ("RUST_FRAMES", 2))],
        SYSTEM + "screenStateTransitions": [
            dict(kind="controlledScreen", path=path, state=state, pin=pin, progress=1)
            for path in ("JAVA", "JAVA_FALLBACK") for state, pin in (("ON", 2), ("OFF", 0), ("LOCKED", 1), ("ON", 2))],
        SYSTEM + "trimDuringLease": [
            dict(kind="injectedTrim", level=level, path="RUST_VM", evictedBytes=weight, leasedAfter=0,
                 compiles=2, steps=10) for level, weight in zip((20, 40, 80), weights)],
        WINDOW + "activityContent": [dict(kind="logWindow", host="activityContent", visible=2, detached=True)],
        WINDOW + "deniedRetry": [dict(kind="logWindow", host="deniedProxy", shows=6, appAttempts=6,
                                      accessibilityAttempts=2, cleanup=8)],
        WINDOW + "overlayAvailability": [dict(kind="logWindow", host="systemOverlay", permitted=permitted,
                                              visible=2 if permitted else 0,
                                              state="detached" if permitted else "notAuthorized")],
    }


def verify(data, windows=None):
    """接受合并的 6 项日志，或两个各 3 项的独立日志。逐项验证路径与输出顺序。"""
    raw = _raw(data)
    digests = [sha(raw)]
    if windows is None:
        tests = parse(raw, 6, 17)
    else:
        other = _raw(windows)
        digests.append(sha(other))
        tests = parse(raw, 3, 14)
        ui = parse(other, 3, 3)
        require(all(m.startswith(SYSTEM) for m in tests) and all(m.startswith(WINDOW) for m in ui),
                "边界与日志用例错绑")
        tests.update(ui)
    weights = [row.get("evictedBytes") for row in tests.get(SYSTEM + "trimDuringLease", [])]
    require(len(weights) == 3 and all(type(n) is int and 0 < n <= 16 * 1024 * 1024 for n in weights),
            "缺少计划清理样本或回收量越界")
    overlays = tests.get(WINDOW + "overlayAvailability", [])
    require(len(overlays) == 1 and type(overlays[0].get("permitted")) is bool, "缺少明确的系统覆盖授权状态")
    permission = overlays[0]["permitted"]
    expected = _expected(weights, permission)
    require(set(tests) == set(expected), "边界用例身份错误")
    for method, rows in expected.items():
        require(canonical(tests[method]) == canonical(rows), "事件或边界状态不符 " + method)

    return dict(sha256=digests, methods=len(tests), rows=sum(map(len, tests.values())),
                controlledRevoke=3, controlledScreen=8, injectedTrimBytes=weights, processDeathTested=False,
                activityMessages=2, deniedProxyAttempts=8, systemOverlay=overlays[0]["state"],
                systemMessages=overlays[0]["visible"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("boundary", type=Path, help="系统边界日志或包含窗口用例的合并日志")
    parser.add_argument("windows", type=Path, nargs="?", help="独立窗口日志")
    args = parser.parse_args()
    print(json.dumps(verify(args.boundary, args.windows), ensure_ascii=False, indent=2))
