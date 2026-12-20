"""R19 集合读取差分。验证 AndroidJUnitRunner 原始或 gzip 输出，不把采样堆增量视作峰值。"""
import argparse
import gzip
import json
from pathlib import Path

if __package__:
    from .r16_freeze import canonical, parse, require, sha
else:
    from r16_freeze import canonical, parse, require, sha

PREFIX = "top.bogey.touch_tool.runtime.engine.CollectionReadDeviceTest#"
PATHS = ("JAVA", "RUST_FRAMES")
SIZES = (0, 7, 1000, 10000)
# 场景、输入规模和写变量次数。另有一次条件分支，每个执行动作附带一次 GET 和一次查询。
CASES = {
    "constructors": [("make", 1, 4)],
    "nullMembers": [("null-map", 1, 5), ("null-list", 2, 3)],
    "mapQueries": [("map", n, 12) for n in SIZES],
    "listQueries": [("list", n, 26) for n in SIZES],
    "nestedAliases": [("list-map", 1, 4), ("map-list", 1, 4)],
}


def _wire(path, steps, outputs):
    """FramePlan 每行 3 字头部和一个或多个出口（RETURN 无出口），control 每次回传 7 字。"""
    if path == "JAVA":
        return dict(path=path, steps=steps, jni=0, bytes=0)
    dispatches = steps + 1  # 含 DONE。Java 求值回调不跨 JNI。
    words = 3 * steps + outputs + 7 * dispatches
    return dict(path=path, steps=steps, jni=3 + dispatches, bytes=8 * words)  # open、cancel、close


def verify_read(data):
    """按方法与执行顺序复核双侧轨迹。值与引用身份由设备端断言，堆增量按输入规模原样列出。"""
    raw = data if isinstance(data, bytes) else Path(data).read_bytes()
    if raw.startswith(b"\x1f\x8b"):
        raw = gzip.decompress(raw)
    tests = parse(raw, 6, 30)
    expected = {}
    for method, cases in CASES.items():
        expected[method] = [
            dict(kind="collectionRead", case=case, n=n, events=3 * (writes + 1),
                 **_wire(path, writes + 1, writes + 2))
            for case, n, writes in cases for path in PATHS
        ]
    # CALL、ENTER、RETURN 和末尾 DELAY 的出口数依次为 2、1、0、1。
    expected["childQueries"] = [
        dict(kind="collectionChild", map=is_map, aliases=4, reads=8, **_wire(path, 4, 4))
        for is_map in (False, True) for path in PATHS
    ]
    require(set(tests) == {PREFIX + method for method in expected}, "集合读取测试身份错误")
    heap, frames = [], []
    for method, rows in expected.items():
        actual = tests[PREFIX + method]
        require(len(actual) == len(rows), "状态行数量不符 " + method)
        for index, (value, ref) in enumerate(zip(actual, rows), 1):
            label = f"{method} 第 {index} 条"
            if method in CASES:
                growth = value.pop("sampledHeapGrowth", None)
                require(type(growth) is int and 0 <= growth < 2 ** 63, "采样堆增量无效 " + label)
                if ref["path"] == "JAVA":
                    heap.append({"case": ref["case"], "n": ref["n"]})
                heap[-1][ref["path"]] = growth
            require(canonical(value) == canonical(ref), "集合读取轨迹或计数不符 " + label)
            if value["path"] == "RUST_FRAMES":
                frames.append(value)
    steps = sum(row["steps"] for row in frames)
    reads = sum(row["reads"] if "reads" in row else row["events"] - row["steps"] for row in frames)
    return dict(sha256=sha(raw), methods=len(tests), rows=2 * len(frames), pairs=len(frames),
                steps=steps, evaluations=reads, frameJni=sum(row["jni"] for row in frames),
                frameBytes=sum(row["bytes"] for row in frames),
                bytesBySize={name: [row["bytes"] for row in frames if row.get("case") == name]
                             for name in ("list", "map")},
                sizes=list(SIZES), sampledHeapGrowth=heap)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("read", type=Path, help="CollectionReadDeviceTest 原始或 gzip 输出")
    args = parser.parse_args()
    print(json.dumps(verify_read(args.read), ensure_ascii=False, indent=2))
