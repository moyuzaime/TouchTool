"""R18 局部变量和子任务深度短测。只读取 AndroidJUnitRunner 原始或 gzip 日志。"""
import argparse
import gzip
import json
from pathlib import Path

if __package__:
    from .r16_freeze import canonical, parse, require, sha
else:
    from r16_freeze import canonical, parse, require, sha

PATHS = ("JAVA", "RUST_FRAMES")
TYPES = ("BOOL", "I32", "I64", "F32", "F64", "RANGE", "TEXT")
DEPTHS = (2, 8, 32, 64)


def _check(data, name, expected):
    """逐方法绑定状态数据。按规范 JSON 严格比较数值类型、字段集合和有序数组。"""
    raw = data if isinstance(data, bytes) else Path(data).read_bytes()
    if raw.startswith(b"\x1f\x8b"):
        raw = gzip.decompress(raw)
    size = sum(map(len, expected.values()))
    tests = parse(raw, len(expected), size)
    prefix = "top.bogey.touch_tool.runtime." + name + "#"
    require(set(tests) == {prefix + key for key in expected}, "测试身份错误 " + name)
    for method, rows in expected.items():
        require(canonical(tests[prefix + method]) == canonical(rows), "轨迹或计数不符 " + method)
    return dict(sha256=sha(raw), methods=len(tests), rows=size,
                junitOnly=[method for method, rows in expected.items() if not rows])


def verify_local(data):
    """按每侧汇总结构化样本。消息的实际 ID、文本与顺序在设备端完整断言。"""
    # 入口和退出共 2 个事件。每次写入进入、写值、退出，3 次 GET 各有一次求值。
    steps = 5
    events = 2 + steps * 3 + 3
    values = [dict(kind="localValues", type=kind, path=path, messages=steps,
                   jni=steps + 4 if native else 0, steps=steps, events=events)
              for kind in TYPES for native, path in enumerate(PATHS)]
    # 内外运行各自持有句柄。在第二次写入后停止一侧，会少一次终态轮询。
    runs = []
    for stop_outer in (False, True):
        outer, inner = (2, steps) if stop_outer else (steps, 2)
        for native, path in enumerate(PATHS):
            runs.append(dict(kind="reentrantWrite", path=path, stopOuter=stop_outer, outer=outer, inner=inner,
                             messages=outer + inner, jni=(outer + inner + 4 * 2 - 1) if native else 0))
    result = _check(data, "engine.LocalVariableDeviceTest", {
        "localTypesAndNotifications": values, "reentrantStop": runs, "mixedConstants": [],
        "fallbackBeforeEffects": [],
    })
    return dict(**result, types=list(TYPES), valuePairs=len(values) // 2, reentrantPairs=len(runs) // 2,
                valueEvents=len(TYPES) * events, messages=sum(row["messages"] for row in (values + runs)[::2]),
                frameJni=sum(row["jni"] for row in values + runs))


def verify_depth(data):
    """深度含根。每个非根任务对应一次调用、一次子任务进入及一次返回。"""
    pairs = [dict(depth=n, steps=3 * (n - 1)) for n in DEPTHS]
    result = _check(data, "adapter.FrameDepthDeviceTest", {
        "returnToRoot": [dict(kind="frameDepth", path=path, **pair) for pair in pairs for path in PATHS],
        "rejectBeforeRunning": [],
    })
    return dict(**result, pairs=pairs, steps=sum(p["steps"] for p in pairs))


def verify(local, depth):
    """安装包和 K70 身份由各自目录的 manifest 核对，不把独立运行视作同一构建。"""
    return dict(local=verify_local(local), depth=verify_depth(depth))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("local", type=Path, help="LocalVariableDeviceTest 原始或 gzip 输出")
    parser.add_argument("depth", type=Path, help="FrameDepthDeviceTest 原始或 gzip 输出")
    args = parser.parse_args()
    print(json.dumps(verify(args.local, args.depth), ensure_ascii=False, indent=2))
