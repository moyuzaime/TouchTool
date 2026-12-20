"""R22 逐卡对照受控业务回执、事件和日志。另列已有引擎用例，不把替身计成真实外部操作。"""
import argparse
import gzip
import json
from pathlib import Path

if __package__:
    from .r16_freeze import canonical, parse, require, sha
else:
    from r16_freeze import canonical, parse, require, sha

ENGINE = "top.bogey.touch_tool.runtime.engine."
PREFIX = ENGINE + "AdapterMatrixDeviceTest#"
PATHS = dict(javaDispatch="JAVA", sequentialVm="RUST_VM", controlFrames="RUST_FRAMES")
CASES = ("SUCCESS", "FAILED", "CANCELLED", "STOP_READY", "TIMEOUT", "DENIED")
PINS = dict(SEND_TOAST=4, LOG=7, TOUCH=5, MOVE_APP_DISPLAY=6, COPY_FILE=4, WRITE_FILE=5,
            WS_CLOSE=5, HTTP_REQUEST=15, HTTP_SERVER_RESPONSE=5, SEND_BROADCAST=7,
            SWITCH_TASK=4, CROP_IMAGE=6, READ_SCREEN_TEXT=3)


def _raw(data):
    raw = data if isinstance(data, bytes) else Path(data).read_bytes()
    return gzip.decompress(raw) if raw.startswith(b"\x1f\x8b") else raw


def _case(card, path, sample):
    """控制帧先经过 IF。提交后的主动停止属于未知，明确撤销只有 CANCELLED。"""
    step = 2 if path == "RUST_FRAMES" else 1
    success = int(sample == "SUCCESS")
    failed = int(sample == "FAILED")
    cancelled = int(sample == "CANCELLED")
    unknown = int(sample in ("STOP_READY", "TIMEOUT", "DENIED"))
    abort = sample in ("FAILED", "TIMEOUT", "DENIED")
    return dict(kind="adapterProtocol", backend="controlled", card=card, pins=PINS[card],
                path=path, sample=sample, step=step, frame=2 if step == 2 else 0,
                events="ENTER/REQUEST/RETURN/" + ("ABORT" if abort else "EXIT"),
                calls=1, consumed=success, failed=failed, cancelled=cancelled, unknown=unknown,
                applied=success, cancelHooks=cancelled + unknown,
                released=3 if sample in ("SUCCESS", "STOP_READY") else 1,
                stopped=not success, finished=1, progress=step + success,
                actionLogs=step + success + 1, handlesDelta=0)


def verify_matrix(data):
    """逐方法核对每卡六个场景。登记次序可调整，卡片和回执不能缺失、混用或重复。"""
    raw = _raw(data)
    width = len(CASES)
    count = len(PATHS) * len(PINS) * width
    tests = parse(raw, len(PATHS), count)
    require(set(tests) == {PREFIX + key for key in PATHS}, "适配器用例身份不符")
    cards = {card: [] for card in PINS}
    for method, path in PATHS.items():
        rows = tests[PREFIX + method]
        require(len(rows) == len(PINS) * width, "适配器行数不符 " + method)
        seen = set()
        for start in range(0, len(rows), width):
            card = rows[start].get("card")
            require(isinstance(card, str) and card in PINS and card not in seen, "卡片重复或未登记 " + str(card))
            seen.add(card)
            for i, sample in enumerate(CASES):
                row = rows[start + i]
                require(canonical(row) == canonical(_case(card, path, sample)),
                        f"适配器结果或顺序不符 {path}/{card}/{sample}")
                cards[card].append(row)

    def totals(rows):
        return {key: sum(row[key] for row in rows) for key in
                ("calls", "consumed", "failed", "cancelled", "unknown", "applied", "cancelHooks",
                 "released", "stopped", "finished", "progress", "actionLogs")}

    return dict(sha256=sha(raw), methods=len(tests), rows=count, backend="controlled",
                paths=list(PATHS.values()), cases=list(CASES),
                totals=totals([row for group in cards.values() for row in group]),
                cards={card: dict(pins=PINS[card], **totals(rows)) for card, rows in cards.items()})


# 保留跳过真实注入、屏幕缺失和空服务等边界。仅以下方法出现在同份成功日志时列证。
BUSINESS = {
    "EngineBusinessDeviceTest#fileAndLogExactlyOnce": {
        "COPY_FILE": "私有目录复制及源文件缺失", "LOG": "关闭浮窗，真实日志仅写入一次"},
    "EngineBusinessDeviceTest#emptyServiceAndMissingTargets": {
        "SWITCH_TASK": "未注册任务", "WS_CLOSE": "未注册连接", "READ_SCREEN_TEXT": "无服务清空旧值"},
    "EngineBusinessDeviceTest#touchRejectedBeforeInjection": {"TOUCH": "屏幕替身拒绝，未注入"},
    "EngineBusinessDeviceTest#localCropAndOffset": {"CROP_IMAGE": "本地生成位图、裁剪及偏移"},
    "EngineAdapterDeviceTest#alternateAndNoReplay": {"MOVE_APP_DISPLAY": "移动替身，主出口、备用出口和抛错"},
    "PilotDeviceTest#file": {"WRITE_FILE": "私有文件覆盖、追加、停止及 I/O 失败"},
}


def verify_engine_samples(data):
    """单列回归中的既有业务样本。只核这些方法，构建身份由批次 manifest 校验。"""
    raw = _raw(data)
    lines = raw.splitlines()
    tests = parse(raw, lines.count(b"INSTRUMENTATION_STATUS_CODE: 1"),
                  sum(line.startswith(b"INSTRUMENTATION_STATUS: r0=") for line in lines))
    samples = {}
    for key in ("EngineAdapterDeviceTest#registeredRequests", *BUSINESS):
        expected = []
        if key == "PilotDeviceTest#file":
            expected = [dict(kind="pilotFile", path=path, overwrites=1, appends=1, afterStop=0, ioFailure=1)
                        for path in ("JAVA", "RUST_VM")]
        require(canonical(tests.get(ENGINE + key)) == canonical(expected), "引擎样本缺失或结果不符 " + key)
        for card, scope in BUSINESS.get(key, {}).items():
            samples[card] = dict(method=key, scope=scope)
    return dict(sha256=sha(raw), methods=len(tests), samples=samples,
                outsideSubset=sorted(set(PINS) - set(samples)))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("matrix", type=Path, help="AdapterMatrixDeviceTest 原始或 gzip 日志")
    parser.add_argument("--engine", type=Path, help="另列引擎回归中已有的业务样本")
    args = parser.parse_args()
    result = verify_matrix(args.matrix)
    if args.engine:
        result["engineSubset"] = verify_engine_samples(args.engine)
    print(json.dumps(result, ensure_ascii=False, indent=2))
