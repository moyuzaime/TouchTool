"""从 ActionInfo 和系统业务适配登记表核对每个动作的可选路径。"""
from argparse import ArgumentParser
from collections import Counter
from pathlib import Path
import json
import re
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "app/src/main/java/top/bogey/touch_tool"
REPORT = ROOT / "docs/reports/performance/R22/actions.md"
FORMULAS = {"NUMBER_TO_INT", "NUMBER_ABS", "NUMBER_ADD", "NUMBER_SUB", "NUMBER_MUL", "NUMBER_DIV", "NUMBER_MOD"}
COLLECTION_READS = {
    "LIST_SIZE", "LIST_IS_EMPTY", "LIST_CONTAIN", "LIST_INDEX_OF", "LIST_GET", "LIST_SUBLIST", "LIST_MAKE",
    "MAP_SIZE", "MAP_IS_EMPTY", "MAP_CONTAIN_KEY", "MAP_CONTAIN_VALUE", "MAP_GET", "MAP_KEYS", "MAP_VALUES", "MAP_MAKE",
}
COLLECTION_WRITES = {
    "LIST_ADD", "LIST_REMOVE", "LIST_REMOVE_OBJECT", "LIST_APPEND", "LIST_CLEAR", "LIST_SET", "LIST_REVERSE",
    "MAP_REMOVE", "MAP_APPEND", "MAP_CLEAR", "MAP_SET",
}
GEOMETRY = {
    "POINT_FROM_INT", "POINT_TO_INT", "POINT_OFFSET", "AREA_FROM_INT", "AREA_TO_INT", "AREA_OFFSET",
    "CHECK_AREA_CONTAIN_POS", "CHECK_AREA_RELATION", "GET_AREA_CENTER", "GET_AREA_INTERSECTION", "COLOR_EQUAL",
}
TEXT_VALUES = {
    "STRING_APPEND", "STRING_SUBSTRING", "STRING_SPLIT", "STRING_REPLACE", "STRING_EQUAL",
    "STRING_TO_NUMBER", "STRING_FROM_OBJECT", "PARSE_JSON",
}
FRAME_LEAVES = {
    **dict.fromkeys(TEXT_VALUES, "保留 Java UTF-16、正则、数字和 Gson 类型规则"),
    **dict.fromkeys(GEOMETRY, "坐标变换、边界和颜色对照"),
    **dict.fromkeys(COLLECTION_READS, "Java 保持集合引用、索引与空值语义"),
    "BOOLEAN_AND": "与、或、短路开启及关闭",
    "BOOLEAN_NOT": "否定结果及真假分支选择",
    "NUMBER_GREATER": "六种比较与双精度带符号零",
    "NUMBER_RANDOM": "按需求值次数、取值范围和顺序",
    "GET_CURRENT_TIME": "按需读取时间戳，短路时不读取",
    "MATH_EXPRESSION": "Java exp4j 按需读取动态变量，固定公式仅复用未绑定模板",
    "NUMBER_TO_VALUE_AREA": "端点整数转换与逆序范围",
    "CHECK_NUMBER_IN_VALUE_AREA": "闭区间、边界与反向端点",
}


def text(path):
    return (JAVA / path).read_text(encoding="utf-8")


def registry():
    """校验枚举、卡片反射类与业务注册项的对应关系。"""
    enum = re.sub(r"//.*", "", text("bean/action/ActionType.java"))
    names = set(re.findall(r"\b[A-Z][A-Z0-9_]+\b", enum))
    pattern = r"new ActionInfo\(ActionType\.(\w+),\s*(\w+)\.class,\s*[^,]+,\s*R.string\.(\w+),"
    rows = re.findall(pattern, text("bean/action/ActionInfo.java"))
    classes = {key: cls for key, cls, _ in rows}
    if set(classes) != names - {"INNER_START"} or len(classes) != len(rows):
        raise ValueError("枚举与注册表发生变化，请核对例外和重复项")
    adapters = dict(re.findall(r"\(ActionType\.(\w+),\s*(\w+)\.class,\s*\d+\)",
                               text("runtime/adapter/ActionAdapters.java")))
    if any(classes.get(key) != cls for key, cls in adapters.items()):
        raise ValueError("业务适配类与卡片注册表不一致")
    leaves = FORMULAS | FRAME_LEAVES.keys() | COLLECTION_WRITES
    if not leaves.issubset(classes):
        raise ValueError("控制帧能力缺少对应注册动作")
    # 校验两端的业务形状与公式种类。业务实现和注册须同时存在。
    rust = ROOT / "rust/touch-compiler/src"
    formula = (rust / "compute.rs").read_text(encoding="utf8")
    operations = formula.split("let op = match kind {", 1)[1].split("bindings.bind_formula", 1)[0]
    if set(re.findall(r'"(\w+)" => (?:Operation::|\{)', operations)) != FORMULAS:
        raise ValueError("原生公式与动作清单不一致")
    table = (rust / "lib.rs").read_text(encoding="utf8").split("fn adapter_pins(", 1)[1].split("_ => None", 1)[0]
    native = {key: count for group, count in re.findall(r'([A-Z_ "|0-9]+)=> Some\((\d+)\)', table)
              for key in re.findall(r'"(\w+)"', group)}
    java = dict(re.findall(r'\(ActionType\.(\w+),\s*\w+\.class,\s*(\d+)\)', text("runtime/adapter/ActionAdapters.java")))
    if native != java or not native:
        raise ValueError("原生与 Java 业务针脚数不一致")
    titles = {}
    for path in sorted((ROOT / "app/src/main/res/values").glob("*.xml")):
        for item in ElementTree.parse(path).getroot().findall("string"):
            titles[item.get("name")] = "".join(item.itertext()).replace("|", "\\|").strip()
    return rows, adapters, titles


def classify(key, adapters):
    """标记允许尝试的路径，不能据此推断该卡的全部配置已支持。"""
    if key in adapters:
        path = "C" if key in {"CROP_IMAGE", "READ_SCREEN_TEXT"} else "B"
        checks = {
            "MOVE_APP_DISPLAY": "主出口、失败出口、异常替身",
            "TOUCH": "屏幕不可用替身，未注入手势",
            "LOG": "关闭悬浮提示，逐次核对记录",
            "WRITE_FILE": "私有目录覆盖、追加、停止与失败出口",
            "COPY_FILE": "私有目录复制和源文件缺失",
            "HTTP_REQUEST": "本地请求、等待、停止与回执",
            "HTTP_SERVER_RESPONSE": "单出口请求与响应，数据连线回退",
            "SEND_BROADCAST": "包内广播与停止，保留动态接收入口",
            "WS_CLOSE": "关闭不存在的连接，无网络流量",
            "SWITCH_TASK": "目标任务不存在，无存档改动",
            "CROP_IMAGE": "合成图片裁剪、颜色、偏移",
            "READ_SCREEN_TEXT": "服务未连接时返回空文本",
        }
        if key == "WRITE_FILE":
            return path, "仅执行连线，固定针脚", "Pilot", checks[key]
        fixture = "Adapter / Business" if key in checks and key != "MOVE_APP_DISPLAY" else "Adapter"
        return path, "仅执行连线，固定针脚", fixture, checks.get(key, "请求与出口协议")
    if key == "MANUAL_START":
        return "B", "单入口，无数据连线", "Sequence", "启动、停止、记录定位"
    if key == "DELAY":
        return "B", "固定范围或帧内 Java 延时", "Sequence", "等待、暂停、超限、错误"
    if key in {"CUSTOM_START", "CUSTOM_END", "EXECUTE_TASK", "PARALLEL_LOGIC"}:
        checks = "完成数、超时、拒绝、早停、父级停止、异常收尾" if key == "PARALLEL_LOGIC" else "嵌套、传参、返回出口和作用域"
        return "B", "子任务或分支帧通过预检", "Frames", checks
    if key in {"GET_VARIABLE", "SET_VARIABLE"}:
        return "A/B", "局部数值闭环或帧内 Java 变量", "Compute / Scope / LocalVariable", "局部同型读写、作用域、通知顺序与持久化回退"
    if key == "WAIT_IF_LOGIC":
        return "B", "混合帧中沿用 Java 轮询", "WaitCondition", "成功、超时、停止和间隔"
    if key in {"IF_LOGIC", "SEQUENCE_LOGIC"}:
        return "B", "控制帧，Java 按需取值", "Frames", "顺序与分支、嵌套与短路"
    if key in COLLECTION_WRITES:
        return "B", "混合帧内 Java 单出口修改", "CollectionWrite", "共享、顺序、停止与修改传播"
    if key in TEXT_VALUES:
        return "B", "控制帧内 Java 文本求值", "JsonReuse" if key == "PARSE_JSON" else "TextValues", FRAME_LEAVES[key]
    if key in GEOMETRY:
        return "B", "控制帧内 Java 几何和颜色求值", "GeometryConditions", FRAME_LEAVES[key]
    if key in COLLECTION_READS:
        return "B", "混合帧内 Java 按需读取", "CollectionRead", FRAME_LEAVES[key]
    if key in FRAME_LEAVES:
        suite = {"NUMBER_TO_VALUE_AREA": "Conditions / ConditionWrite",
                 "CHECK_NUMBER_IN_VALUE_AREA": "Conditions / ConditionWrite",
                 "MATH_EXPRESSION": "ExpressionMode"}.get(key, "Leaves")
        return "B", "控制帧内 Java 按需求值", suite, FRAME_LEAVES[key]
    if key == "NUMBER_TO_INT":
        return "A/B", "数值闭环固定选择写整数，或帧内 Java 求值", "R17", "取整模式、越界、缓存失效与动态回退"
    if key == "NUMBER_ABS":
        return "A/B", "闭合数值循环或帧内 Java 求值", "Pilot", "一元绝对值及负零"
    if key == "FOR_LOGIC" or key in FORMULAS:
        return "A/B", "闭合数值循环或帧内 Java 求值", "Compute / Frames", "正倒序、零步长、算术结果"
    return "D", "完整 Java 任务", "注册表", "未迁移，未逐卡真机操作"


CAPABILITIES = JAVA / "runtime/engine/ExecutionCapability.java"


def generate_capabilities():
    """由注册的实现类生成精确匹配分支，任务线程不实例化全量卡片。"""
    rows, adapters, _ = registry()
    types = {p.stem: ".".join(p.relative_to(JAVA.parent.parent.parent).with_suffix("").parts)
             for p in (JAVA / "bean/action").rglob("*.java")}
    cases = []
    for key, cls, _ in rows:
        if classify(key, adapters)[0] == "D":
            continue
        route = ("HOST" if key in adapters else "FORMULA" if key in FORMULAS else
                 "VALUE" if key in FRAME_LEAVES else "CONTROL")
        cases.append(f"            case {key} -> actual == {types[cls]}.class ? {route} : JAVA;")
    return """package top.bogey.touch_tool.runtime.engine;

import top.bogey.touch_tool.bean.action.Action;

// 由 tools/bench/engine_matrix.py 从 ActionInfo 生成。只有声明的业务类可以进入后续图预检。
public enum ExecutionCapability {
    JAVA, CONTROL, FORMULA, VALUE, HOST;

    // 未声明动作和派生实现均在产生外部效果前选择 Java。
    public static ExecutionCapability of(Action action) {
        Class<?> actual = action.getClass();
        return switch (action.getType()) {
""" + "\n".join(cases) + """
            default -> JAVA;
        };
    }
}
"""


def fallback_reason(row):
    """从真机模板与已复核的调用位置解释未放行项，不将替身误记为成功调用。"""
    routes = set(row["audit"]["routes"])
    key = row["type"]
    if key in {"NOTIFICATION_START", "BROADCAST_START", "HTTP_SERVER_START", "TIME_START"}:
        return "Trigger", "事件入口由 Java 筛选并捕获输入，不转移外部事件所有权"
    if "trigger" in routes:
        return "注册表", "依赖入口事件、重入策略和任务生命周期"
    if "websocket" in routes:
        return "WebSocketAdapter", "连接状态与双出口由 Java 保持，整图回退"
    if key in {"LIST_FOREACH", "MAP_FOREACH", "LIST_SORT"}:
        return "Collection", "遍历顺序、回调和可变引用跨越多次求值"
    if key == "SHOW_TEXT":
        return "注册表", "仅用于展示，没有业务执行入口"
    if key in {"SWITCH_LOGIC", "WHILE_LOGIC", "RANDOM_LOGIC"}:
        return "注册表", "控制出口或循环语义未编码到帧表"
    if "script" in routes:
        return "ScriptAction", "保留 Rhino 上下文、宿主接口与停止检查"
    if routes & {"gesture", "node", "capture", "model", "display", "overlay", "window"}:
        return "注册表", "需保持显示目标、Android 对象和回调生命周期"
    if routes & {"pause", "async", "mutex", "eventWait", "branch"}:
        return "注册表", "等待、取消或跨线程交接未由单请求覆盖"
    if routes - {"pull", "session", "owner"}:
        return "注册表", "外部状态或副作用尚无独立提交与收尾协议"
    return "注册表", "未验证该值类型的转换、错误和输出所有权"


def build():
    rows, adapters, titles = registry()
    ledger = REPORT.parent.parent / "R16/contracts.jsonl"
    records = [json.loads(line) for line in ledger.read_bytes().splitlines()[1:]]
    contracts = {row["type"]: row for row in records}
    table = []
    counts = Counter()
    for key, cls, resource in rows:
        path, scope, fixture, checks = classify(key, adapters)
        row = contracts[key]
        if row["implementation"] != cls or row["audit"]["path"] != path:
            raise ValueError("先按当前构建复核动作契约 " + key)
        if path == "D":
            fixture, checks = fallback_reason(row)
            scope = row["audit"]["effects"][0].replace("|", "／")
        counts[path] += 1
        table.append(f"| {titles[resource]} | `{key}` | `{cls}` | {path} | {scope} | {fixture} | {checks} |")
    summary = "、".join(f"{key} {counts[key]} 张" for key in sorted(counts))
    return f"""# R22 动作执行路径

注册表共 {len(rows)} 项，{summary}。内部起点 INNER_START 不在卡片注册表中，只跟随父任务已经确定的路径。任意一项不满足预检，整任务在启动前选择 Java。默认仍关闭 Rust 任务引擎。

A 由 Rust 执行数值或控制指令。B 由 Rust 控制流程并调用 Java 业务。C 沿用 Java 或已有图像能力。D 保持 Java 调度。A/B 表示支持范围随任务形态变化。

表中列出适用范围和用例意图。请求与出口协议只覆盖编译、动作下标、入口针脚、步数、恢复和释放，不执行真实外部操作。测试结果、未覆盖项和真机证据在对应阶段报告中另列。不能据此推断某张卡片在全部设备、针脚配置或异常路径上通过。

| 卡片 | 动作标识 | 业务类 | 路径 | 条件 | 夹具 | 断言或限制 |
|---|---|---|---|---|---|---|
""" + "\n".join(table) + "\n"


if __name__ == "__main__":
    parser = ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    output = build()
    capabilities = generate_capabilities()
    if args.check:
        if capabilities != CAPABILITIES.read_text(encoding="utf-8"):
            raise SystemExit("动作能力与注册表不一致")
        if output != REPORT.read_text(encoding="utf-8"):
            raise SystemExit("R22 动作路径表与注册信息不一致")
    else:
        CAPABILITIES.write_text(capabilities, encoding="utf-8", newline="\n")
        REPORT.parent.mkdir(exist_ok=True, parents=True)
        REPORT.write_text(output, encoding="utf-8", newline="\n")
