"""R17 条件和直写的短测验收。只读原始或 gzip 仪器日志，不访问设备。"""
import argparse
import gzip
from itertools import product
import json
from pathlib import Path

if __package__:
    from .r16_freeze import canonical, parse, require, sha
else:
    from r16_freeze import canonical, parse, require, sha

ENGINE = "top.bogey.touch_tool.runtime.engine."
SEED = 17031
DEPTHS = (10, 50, 100)


def nested(depth):
    """每个深度重启相同 java.util.Random。按六种比较、与或和短路条件推导第二项读数。"""
    state = (SEED ^ 0x5DEECE66D) & ((1 << 48) - 1)

    def bits(width):
        nonlocal state
        state = (state * 0x5DEECE66D + 11) & ((1 << 48) - 1)
        return state >> (48 - width)

    def operand():
        # nextInt(5) 会丢弃不足一个完整桶的尾值。
        while True:
            value = bits(31)
            if value < (1 << 31) // 5 * 5:
                return value % 5 - 2

    reads = 0
    for index in range(depth):
        a, b = operand(), operand()
        # 首项在消费随机序列后覆盖为 -0.0 和 +0.0，Double.compare 的结果为负。
        comparison = -1 if index == 0 else (a > b) - (a < b)
        first = (comparison > 0, comparison < 0, comparison == 0, comparison >= 0,
                 comparison <= 0, comparison != 0)[index % 6]
        is_or, stop = bool(bits(1)), bool(bits(1))
        reads += not stop or first != is_or
    # 每层比较与组合各一次。第二项每次增加时钟、范围、随机、判断与反转五次求值。
    return dict(depth=depth, steps=depth + 1, reads=reads, evaluations=2 * depth + 5 * reads)


def reordered():
    """按真实动态输入次序逐项模拟。两次空输入只读取组合卡本身。"""
    evaluations = 2
    for reverse, is_or, stop in product((False, True), repeat=3):
        values = [(is_or, 0), (False, 4), (True, 5)]
        evaluations += 1
        for value, cost in reversed(values) if reverse else values:
            evaluations += cost
            if stop and value == is_or:
                break
    return evaluations


def _check(data, name, expected):
    """方法绑定和结束状态沿用冻结基准。状态数组严格按类型、字段、顺序比较。"""
    raw = data if isinstance(data, bytes) else Path(data).read_bytes()
    if raw.startswith(b"\x1f\x8b"):
        raw = gzip.decompress(raw)
    size = sum(map(len, expected.values()))
    tests = parse(raw, len(expected), size)
    prefix = ENGINE + name + "#"
    require(set(tests) == {prefix + key for key in expected}, "测试类或方法不符 " + name)
    for method, rows in expected.items():
        require(canonical(tests[prefix + method]) == canonical(rows), "状态与预期不符 " + method)
    return dict(sha256=sha(raw), methods=len(tests), rows=size)


def verify_conditions(data):
    """核对每种入口、预期错误、读取次数和 JNI 计数。仅对照给定形状，不推断其他卡片。"""
    layers = [nested(n) for n in DEPTHS]

    def evidence(case, pairs, steps, evaluations, errors=0):
        # 每次运行在控制步之外还有四次边界调用，结果复制异常会少一次终态轮询。
        return [dict(kind="conditions", case=case, pairs=pairs, steps=steps, evaluations=evaluations,
                     expectedErrors=errors, frameJni=steps + pairs * 4 - errors, seed=SEED)]

    expected = {
        "rangeEndpoints": evidence("endpoints", 26, 52, 5 * 5 * 2 + 3),
        "reorderedSideEffects": evidence("reorder", 10, 20, reordered()),
        "skippedInvalidInput": evidence("invalid", 6, 9, 6, 3),
        "nestedBranches": evidence("nested", len(layers), sum(v["steps"] for v in layers),
                                   sum(v["evaluations"] for v in layers)),
    }
    result = _check(data, "EngineConditionsDeviceTest", expected)
    totals = {key: sum(rows[0][key] for rows in expected.values())
              for key in ("pairs", "steps", "evaluations", "expectedErrors", "frameJni")}
    return dict(**result, **totals, seed=SEED, nested=layers)


def verify_writes(data):
    """交叉核验调试、停止和路径；仅两项 JUnit 用例没有额外状态数据。"""
    rows = []
    for stopped, debug, native in product((False, True), repeat=3):
        steps, reads = (2, 3) if stopped else (4, 7)
        # 手动入口进出各一次，每步进入、赋值、退出，加上按需读取的子节点。
        rows.append(dict(kind="conditionWrites", path="RUST_FRAMES" if native else "JAVA",
                         stopped=stopped, debug=debug, steps=steps, events=2 + steps * 3 + reads,
                         jni=(steps + 4 - int(stopped)) if native else 0))
    expected = {"writesAndStop": rows, "comparisonAndGate": [], "rejectedBeforeEffects": []}
    result = _check(data, "ConditionWriteDeviceTest", expected)
    return dict(**result, tracePairs=len(rows) // 2, steps=sum(r["steps"] for r in rows[::2]),
                events=sum(r["events"] for r in rows[::2]), frameJni=sum(r["jni"] for r in rows),
                junitOnly=[name for name, records in expected.items() if not records])


def verify(conditions, writes):
    """两个批次独立核验，允许分别来自不同构建。设备和安装包来源另按各自 manifest 复核。"""
    return dict(conditions=verify_conditions(conditions), writes=verify_writes(writes))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("conditions", type=Path, help="EngineConditionsDeviceTest 原始或 gzip 输出")
    parser.add_argument("writes", type=Path, help="ConditionWriteDeviceTest 原始或 gzip 输出")
    args = parser.parse_args()
    print(json.dumps(verify(args.conditions, args.writes), ensure_ascii=False, indent=2))
