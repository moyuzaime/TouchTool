"""R20 几何、颜色与 P13 静态片段。复算 JVM 宿主求值和控制帧的有序结果。"""
import argparse
import gzip
import json
from pathlib import Path

if __package__:
    from .r16_freeze import canonical, parse, require, sha
else:
    from r16_freeze import canonical, parse, require, sha

PREFIX = "top.bogey.touch_tool.utils.GeometryConditionsDeviceTest#"
PATHS = ("JAVA", "RUST_FRAMES")


def _pair(sample, answer, evaluations, observed, head=False):
    """3 个条件各占 5 字，前置赋值或裁剪另占 4 字。路径只走两个条件和可选前置动作。"""
    steps = 3 if head else 2
    words = 15 + (4 if head else 0) + 7 * (steps + 1)
    return [dict(kind="geometry", sample=sample, path=path, answer=answer, observed=observed, steps=steps,
                 evaluations=evaluations, jni=steps + 4 if frames else 0, bytes=8 * words if frames else 0)
            for frames, path in enumerate(PATHS)]


def _vision():
    """基于 P13.scene 的固定真值迭代顺时针旋转。未命中只调用短路与。"""
    rows = []
    for suffix in ("hit", "miss", "hit-alpha"):
        w, h = 320, 224
        side = 48
        x, y = (w - side) // 2 + 1, (h - side) // 2 + 1
        hit = suffix != "miss"
        for degrees in range(0, 360, 90):
            sample = f"320x224-48-{suffix}/{degrees}"
            box = f"{x} {y} {x + side} {y + side}" if hit else "miss"
            rows.append(dict(kind="visionGeometry", sample=sample, frame=f"0 0 {w} {h}", box=box))
            center = f"{x + side // 2} {y + side // 2}" if hit else "miss"
            rows.extend(_pair(sample, hit, 3 if hit else 1, center))
            x, y, w, h = h - y - side, x, h, w
    return rows


def _expected():
    """独立列出重要边界结果。设备端另检查节点 ID、输入副本、像素、未释放句柄等。"""
    rows = dict(conversions=[], boundaries=[], intersections=[], colorMetrics=[], croppedOffsets=[],
                rotatedVision=_vision())
    for x in (-43, 0, 9, 10, 11, 12500):
        rows["conversions"].extend(_pair(f"offset/{x}", x > 10, 7, f"{x - 9} {17 - x} 1 -19 26 18"))
    for x, y in ((-8, -6), (5, 3), (0, 0), (-9, -6), (-8, -7), (6, 3), (5, 4)):
        rows["boundaries"].extend(_pair(f"edge/{x}/{y}", -8 <= x < 6 and -6 <= y < 4, 1, "-8 -6 6 4"))
    for i in range(3):
        rows["boundaries"].extend(_pair(f"full/{i}", True, 1, "full"))
    # 关系下标、交集和中心坐标。无交集时设备上核实为当前屏幕，离线用 full 表示。
    for i, observed in enumerate(("0 -11 -7 10 12 -1 2", "0 -6 -5 -1 -2 -4 -4", "1 -11 -7 10 12 -1 2",
                                  "1 9 11 10 12 9 11", "2 full", "2 full", "2 full")):
        rows["intersections"].extend(_pair(f"relation/{i}", i < 4, 4, observed, True))
    for mode, boundary in enumerate((255, 32, 32, 32, 32, 23, 83)):
        for threshold in (-1, boundary - 1, boundary):
            rows["colorMetrics"].extend(_pair(f"color/{mode}/{threshold}", threshold != boundary - 1,
                                              1, "0" if threshold == -1 else "ff202020"))
    for threshold in (0, 1):
        rows["colorMetrics"].extend(_pair(f"hue/{threshold}", threshold == 1, 1, "4"))
    for i, rect in enumerate(("0 8 13 24", "16 0 29 14", "0 0 112 88", "0 0 112 88",
                              "110 86 112 88", "empty", "empty")):
        rows["croppedOffsets"].extend(_pair(f"crop/{i}", rect != "empty", 0, rect, True))
    return rows


def verify_geometry(data):
    """按用例绑定两条路径，先逐字段检查，再汇总。识图与条件计时均为诊断样本。"""
    raw = data if isinstance(data, bytes) else Path(data).read_bytes()
    if raw.startswith(b"\x1f\x8b"):
        raw = gzip.decompress(raw)
    tests = parse(raw, 6, 142)
    expected = _expected()
    require(set(tests) == {PREFIX + key for key in expected}, "几何条件测试身份错误")
    frames, vision = [], []
    for method, refs in expected.items():
        rows = tests[PREFIX + method]
        require(len(rows) == len(refs), "状态行数量不符 " + method)
        for index, (row, ref) in enumerate(zip(rows, refs), 1):
            label = f"{method} 第 {index} 条 {ref['sample']}"
            fields = ("referenceNs", "standardNs") if ref["kind"] == "visionGeometry" else ("conditionNs",)
            times = {key: row.pop(key, None) for key in fields}
            require(all(type(v) is int and 0 <= v < 2 ** 63 for v in times.values()), "耗时无效 " + label)
            if method == "croppedOffsets":
                require(times["conditionNs"] == 0, "裁剪未连接条件输入 " + label)
            else:
                require(all(times.values()), "缺少实测耗时 " + label)
            require(canonical(row) == canonical(ref), "几何结果、求值或控制帧计数不符 " + label)
            if ref["kind"] == "visionGeometry":
                vision.append(dict(sample=ref["sample"], box=ref["box"], **times))
            else:
                if method == "rotatedVision":
                    vision[-1][ref["path"] + "_conditionNs"] = times["conditionNs"]
                if ref["path"] == "RUST_FRAMES":
                    frames.append(row)
    return dict(sha256=sha(raw), methods=len(tests), rows=sum(map(len, tests.values())), pairs=len(frames),
                steps=sum(row["steps"] for row in frames), evaluations=sum(row["evaluations"] for row in frames),
                frameJni=sum(row["jni"] for row in frames), frameBytes=sum(row["bytes"] for row in frames),
                vision=vision)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("geometry", type=Path, help="GeometryConditionsDeviceTest 原始或 gzip 输出")
    args = parser.parse_args()
    print(json.dumps(verify_geometry(args.geometry), ensure_ascii=False, indent=2))
