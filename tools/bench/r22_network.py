"""R22 网络与触发器离线复核。只读 K70 隔离包的原始日志，不调用设备或重新派发测试。"""
import argparse
from collections import Counter
import gzip
import hashlib
import io
import json
from pathlib import Path
import re

from engine_accept import waits
from r16_freeze import DEVICE, PKG, canonical, manifest, parse, require, sha
from triggers import ROUTES

SERVICE = "top.bogey.touch_tool.service."
METHOD = {
    "queued": SERVICE + "TriggerDeviceTest#queuedEntries",
    "network": SERVICE + "NetworkAdapterDeviceTest#dispatchAndRelease",
    "ws": SERVICE + "WebSocketAdapterDeviceTest#loopback",
    "triggers": SERVICE + "TriggerDeviceTest#isolatedEntries",
    "waits": "top.bogey.touch_tool.runtime.engine.EngineAcceptanceDeviceTest#waits",
}
QUEUED = ("notice0", "broadcast0", "http0", "notice1", "broadcast1", "http1", "timer")
NETWORK = ("invalid", "linked", "broadcast", "TIMEOUT", "STOP", "PAUSED_AUTO", "PAUSED_TARGET")
WS = ("TEXT", "BINARY", "TIMEOUT", "REJECT", "STOP_CONNECT", "STOP_RECEIVE")
LIMIT = 16 * 1024 * 1024


def _raw(data):
    """原文与 gzip 使用同一摘要口径，限制解压后的大小。"""
    if not isinstance(data, bytes):
        with Path(data).open("rb") as stream:
            data = stream.read(LIMIT + 1)
    require(0 < len(data) <= LIMIT, "日志大小异常")
    if data.startswith(b"\x1f\x8b"):
        with gzip.GzipFile(fileobj=io.BytesIO(data)) as stream:
            data = stream.read(LIMIT + 1)
        require(0 < len(data) <= LIMIT, "解压后日志大小异常")
    return data


def _number(value, minimum=0):
    """计数必须是整数，布尔值和浮点数不能冒充 0 或 1。"""
    return type(value) is int and minimum <= value < 2**63


def _entry(rows, queued):
    """每种触发必须绑定同一任务。不同入口只有 MCP 与 HTTP 手动执行共用一个手动任务。"""
    routes = QUEUED if queued else ROUTES
    groups = "abcabcd" if queued else "aabcddef"
    finish = (dict(kind="queuedFinish", routes=7, mcpCancelled=6, mcpRejected=1, alarmReschedules=1, handles=0)
              if queued else dict(kind="triggerFinish", routes=8, native=2, fallback=6, alarmReschedules=1,
                                  fixturesRemoved=6, handles=0))
    require(len(rows) == len(routes) + 1 and canonical(rows[-1]) == canonical(finish), "触发计数或清理错误")
    ids = {}
    for route, group, row in zip(routes, groups, rows):
        task = row.get("task")
        require(isinstance(task, str) and re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", task),
                "触发任务标识异常 " + route)
        path = "RUST_VM" if route in ("mcp", "httpRun") else "JAVA_FALLBACK"
        expected = dict(kind="trigger", route=route, steps=1, path=path, task=ids.setdefault(group, task))
        require(canonical(row) == canonical(expected), "触发任务、路由或顺序错误 " + route)
    require(len(set(ids.values())) == len(ids), "不同入口串用了同一任务")
    return dict(finish=finish, tasks=len(ids), paths=dict(Counter(row["path"] for row in rows[:-1])))


def _network(rows):
    """发送后停止归入未知，已收到的超时响应按业务失败结果正常消费，禁止重放。"""
    require(len(rows) == 2 * len(NETWORK), "网络场景数量错误")
    for i, row in enumerate(rows):
        side, index = divmod(i, len(NETWORK))
        case = NETWORK[index]
        path = ("JAVA_FALLBACK" if case == "linked" else "RUST_VM") if side else "JAVA"
        stopped = case in ("STOP", "PAUSED_AUTO", "PAUSED_TARGET")
        calls = 2 if case in ("invalid", "linked", "broadcast") else 1
        wait = row.get("waitNs")
        require(_number(wait) and (case != "broadcast" or wait == 0) and (calls == 2 or wait > 0),
                "等待区间错误 " + case)
        expected = dict(kind="networkAdapter", case=case, path=path, steps=1 if stopped else calls + 1,
                        calls=calls, consumed=0 if stopped else calls, unknown=int(stopped),
                        stopped=stopped, waitNs=wait)
        require(canonical(row) == canonical(expected), f"网络回执、路由或顺序错误 {path}/{case}")
    return dict(paths=dict(Counter(row["path"] for row in rows)),
                totals={key: sum(row[key] for row in rows) for key in ("calls", "consumed", "unknown", "steps")})


def _websocket(rows):
    """双出口保留整图 Java 执行。核对握手失败、等待超时与两种停止的实际步数。"""
    require(len(rows) == 2 * len(WS), "WebSocket 场景数量错误")
    baseline = rows[0].get("listeners")
    require(_number(baseline), "事件监听器基线无效")
    for i, row in enumerate(rows):
        side, index = divmod(i, len(WS))
        case = WS[index]
        path = "JAVA_FALLBACK" if side else "JAVA"
        stopped = case in ("STOP_CONNECT", "STOP_RECEIVE")
        expected = dict(kind="websocket", case=case, path=path, steps=1 if case == "STOP_CONNECT" else 3 if stopped else 5,
                        calls=0 if stopped else 1, stopped=stopped, sockets=0, listeners=baseline)
        require(canonical(row) == canonical(expected), f"WebSocket 消息、出口或资源错误 {path}/{case}")
    return dict(paths=dict(Counter(row["path"] for row in rows)), listeners=baseline, sockets=0,
                calls=sum(row["calls"] for row in rows), stopped=sum(row["stopped"] for row in rows))


def _waits(rows):
    """本报告只接受实际完成 R16 回环的样本。历史等待记录仍由 engine_accept 复核。"""
    count, remainder = divmod(len(rows) - 1, 4)
    require(1 <= count <= 10 and remainder == 0 and canonical(rows[-1]) == canonical(dict(kind="release", handles=0)),
            "等待轮次或收尾异常")
    for i, row in enumerate(rows[:-1]):
        keys = ("awaitNs", "peerNs", "requests", "consumed") if i % 2 else ("sleepNs", "copyStepNs", "pixelCopyNs")
        require(row.get("requestProtocol") == "R16" and (i % 2 or row.get("network") is True)
                and _number(row.get("round")) and all(_number(row.get(k), 1) for k in (*keys, "steps", "wallNs")),
                "等待回执格式错误")
    return waits(rows[:-1], count)


def verify(name, data):
    """原始回执须唯一且对应指定测试，完整绑定起止状态、每条样本与成功尾标。"""
    raw = _raw(data)
    require(not any(value in raw for value in (b"INSTRUMENTATION_FAILED", b"INSTRUMENTATION_ABORTED",
                                               b"INSTRUMENTATION_RESULT: shortMsg", b"FAILURES!!!",
                                               b"INSTRUMENTATION_STATUS: stack=", b"Process crashed.")),
            "测试失败或中断 " + name)
    tests = parse(raw, 1, sum(line.startswith(b"INSTRUMENTATION_STATUS: r0=") for line in raw.splitlines()))
    require(set(tests) == {METHOD[name]} and tests[METHOD[name]], "测试方法不匹配或缺少采样 " + name)
    env, *rows = tests[METHOD[name]]
    require(env.get("kind") == "env" and env.get("model") == DEVICE[1] and env.get("abi") == "arm64-v8a"
            and isinstance(env.get("version"), str) and env["version"]
            and all(_number(env.get(key), 1) for key in ("apkBytes", "api", "density", "heapLimit"))
            and type(env.get("refreshHz")) in (float, int) and 0 < env["refreshHz"] < 1000,
            "K70 环境头错误 " + name)
    if name in ("queued", "triggers"):
        result = _entry(rows, name == "queued")
    elif name == "network":
        result = _network(rows)
    elif name == "ws":
        result = _websocket(rows)
    else:
        result = _waits(rows)
    return dict(method=METHOD[name], env=env, sha256=sha(raw), rows=len(rows), **result)


def analyze(folder):
    """必需三个 R22 单项，若有触发器或系统等待旧套件同样核对。原包在场时额外核对文件摘要。"""
    record = (folder / "manifest.json").read_bytes()
    try:
        info = manifest(record)
    except (KeyError, TypeError, AttributeError) as exc:
        raise ValueError("安装记录损坏") from exc
    require(len(set(info["sha256"].values())) == 2, "安装包摘要重复")
    results = {}
    identity = None
    for name in METHOD:
        files = [path for path in (folder / (name + ".log"), folder / (name + ".log.gz")) if path.is_file()]
        if not files and name in ("triggers", "waits"):
            continue
        require(len(files) == 1, "须有唯一原始日志 " + name)
        item = results[name] = verify(name, files[0])
        env = item["env"]
        current = {key: env[key] for key in ("model", "api", "abi", "version", "apkBytes", "density", "heapLimit")}
        require(identity is None or identity == current, "设备、版本或包体不一致 " + name)
        identity = current
    apks = {PKG: folder / "app.apk", PKG + ".test": folder / "test.apk"}
    available = any(path.exists() for path in apks.values())
    if available:
        for pkg, path in apks.items():
            require(path.is_file(), "缺少安装包 " + pkg)
            with path.open("rb") as stream:
                require(hashlib.file_digest(stream, "sha256").hexdigest() == info["sha256"][pkg], "安装包摘要不符 " + pkg)
        require(apks[PKG].stat().st_size == identity["apkBytes"], "应用包长度不符")
    return dict(manifestSha256=sha(record), apkFilesVerified=available, install=info, samples=results)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, help="同批 manifest.json 和 queued、network、ws 的 .log 或 .log.gz")
    args = parser.parse_args()
    print(json.dumps(analyze(args.folder), ensure_ascii=False, indent=2))
