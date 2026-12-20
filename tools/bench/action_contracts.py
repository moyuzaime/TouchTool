"""R16 离线动作契约。交叉核对已安装包的结构、源码和 R14 路径，不执行 adb。"""
import argparse
import gzip
import hashlib
import json
import re
from functools import cache
from pathlib import Path

import engine_matrix

ACTIONS = engine_matrix.JAVA / "bean/action"
UNGROUPED = {"INNER_START", "GET_VARIABLE", "SET_VARIABLE", "GET_OR_SET_VARIABLE", "EXECUTE_TASK"}
PREFIX = "INSTRUMENTATION_STATUS: r0="
TEST = "top.bogey.touch_tool.bean.action.ActionContractsDeviceTest"
# 静态检索只标源码出现位置，不展开调用图，也不把分支中的调用当作必然执行。
IGNORE = re.compile(r"""//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'""", re.S)
METHOD = re.compile(r"^    (?:(?:public|protected|private) )?\w[^\n{;=]+? (\w+)\(([^;{]*)\)\s*"
                    r"(?:throws [\w, ]+\s*)?\{(?=[^}\n]*\n)(.*?)^    \}", re.M | re.S)
SITE = re.compile(r"\b(getPinValue|inputValue|executeNext|read|number|index|enabled)\((?:runnable|task),\s*(\w+)"
                  r"|\b(\w+)\.getValue\(|\b(inputPins|getDynamicPins)\(")
PERMISSIONS = re.compile(r"\b(?:Manifest\.permission\.\w+|SettingSaver\.PERMISSION_\w+|"
                         r"checkSelfPermission|MainAccessibilityService|Shizuku\w*|SwitchCaptureAction|"
                         r"requireDisplay|acquireVisionFrame|tryGetScreenShot|NodeInfo|FloatWindow|NotificationService)\b")
THREAD = re.compile(r"\b(?:ThreadUtil\.\w+|Looper\.getMainLooper|runOnUiThread|runOnMainThread|"
                    r"new Thread|runTask|[A-Za-z]+Executor\.execute)\b")
STOP = re.compile(r"\b(?:(?:runnable|latch|waiter|cancelled)\.(?:isCurrentInterrupt|isInterrupt|"
                  r"isStopped|getStopSignal|sleep|await|resume|stop|stopCurrent)|Thread\.sleep)\b")


def source(code):
    """字符串和注释替成空白，保留位置与源文件行号。"""
    return IGNORE.sub(lambda m: re.sub(r"[^\n]", " ", m[0]), code)


def catalog():
    """重用原有注册表和适配器校验，另核对分组顺序、例外和枚举完整性。"""
    rows, adapters, titles = engine_matrix.registry()
    cards = dict(re.findall(r"new ActionInfo\(ActionType\.(\w+),[^;]+,\s*(\w+)\.class\);",
                            source(engine_matrix.text("bean/action/ActionInfo.java"))))
    entries = {k: (name, titles[title], cards[k]) for k, name, title in rows}
    entries["INNER_START"] = ("InnerStartAction", "内部并行入口", None)
    enum = source(engine_matrix.text("bean/action/ActionType.java"))
    order = re.findall(r"^    ([A-Z][A-Z_0-9]*)\s*[,;]", enum, re.M)
    if len(order) != len(entries) or set(order) != set(entries):
        raise ValueError("枚举与注册表不符")
    code = source(engine_matrix.text("bean/action/ActionMap.java"))
    groups = {key: [] for key in order}
    blocks = re.findall(r"case (\w+) -> list.addAll\(Arrays.asList\((.*?)\)\);", code, re.S)
    names = re.findall(r"\b[A-Z][A-Z_0-9]*\b", code.split("enum ActionGroupType {")[1].split(";")[0])
    if sorted(names) != sorted(group for group, _ in blocks):
        raise ValueError("ActionMap 分组声明与分支不符")
    for group in names:
        for key in re.findall(r"ActionType\.(\w+)", dict(blocks)[group]):
            if key not in entries or group in groups[key]:
                raise ValueError(f"未知或重复的分组成员 {group} {key}")
            groups[key].append(group)
    if {k for k in groups if not groups[k]} != UNGROUPED:
        raise ValueError("未归组动作发生变化，请核实特殊入口")
    return groups, entries, adapters


def read_log(data, apks=None):
    """只接受一次成功运行的完整状态流，防止跳过、混包和重复拼接。"""
    lines = data.decode("utf-8-sig").strip().splitlines()
    codes = [s.split(": ")[1] for s in lines if s.startswith("INSTRUMENTATION_STATUS_CODE: ")]
    if (not lines or lines[-1] != "INSTRUMENTATION_CODE: -1" or lines.count("OK (1 test)") != 1
            or "INSTRUMENTATION_STATUS: class=" + TEST not in lines
            or "INSTRUMENTATION_STATUS: test=exportContracts" not in lines
            or codes[:1] != ["1"] or codes[-1:] != ["0"] or set(codes[1:-1]) != {"2"}):
        raise ValueError("动作清单未完整执行或测试被跳过")
    payload = [json.loads(line[len(PREFIX):]) for line in lines if line.startswith(PREFIX)]
    if len(payload) < 3 or len(payload) != len(codes) - 2:
        raise ValueError("状态行与回传数不符")
    header, *rows, end = payload
    if (set(header) != {"kind", "schema", "model", "sdk", "package", "apk", "testApk"}
            or header.get("kind") != "contracts" or header.get("schema") != 1
            or header.get("model") != "23113RKC6C"
            or header.get("package") not in ("top.bogey.touch_tool.debug", "top.bogey.touch_tool.r0")
            or not isinstance(header.get("sdk"), int)):
        raise ValueError("设备、应用或契约版本不符")
    for field in ("apk", "testApk"):
        if not re.fullmatch("[0-9a-f]{64}", header.get(field, "")) or (apks and header[field] != apks[field]):
            raise ValueError("安装包摘要不符 " + field)
    if end != {"kind": "contractsEnd", "count": len(rows)}:
        raise ValueError("结束行不完整")
    return header, rows


@cache
def pin_names(name):
    """仅接受已有类型和子类型，具体注册组合由真机构造时核实。"""
    code = source(engine_matrix.text(f"bean/pin/pin_objects/{name}.java"))
    return set(re.findall(r"\b[A-Z][A-Z_0-9]*\b", code.split("{")[1].split(";")[0]))


def validate_port(pin, at):
    """禁止夹带用户值，动态模板按组递归检查。"""
    booleans = {"out", "removable", "hidden", "link"}
    if (not isinstance(pin, dict) or set(pin) - booleans - {"field", "type", "sub", "add"}
            or any(type(pin.get(k)) is not bool for k in booleans)
            or pin.get("type") not in pin_names("PinType") or pin.get("sub") not in pin_names("PinSubType")
            or not re.fullmatch(r"\w+", pin.get("field", "_"))
            or (pin["type"] == "ADD") != ("add" in pin) or not isinstance(pin.get("add", []), list)):
        raise ValueError("针脚结构不符 " + at)
    for template in pin.get("add", []):
        validate_port(template, at + ".add")


def validate(rows, groups, entries):
    """按真实枚举顺序检查唯一性、归属和参与计算的动态下标。"""
    if [row.get("type") for row in rows] != list(groups):
        raise ValueError("动作缺失、重复或枚举顺序不符")
    for row in rows:
        key = row["type"]
        allowed = {"kind", "type", "implementation", "groups", "pins", "card", "execute", "calculate",
                   "resetReturnValue", "dynamic", "types", "keys", "values"}
        if (set(row) - allowed or row.get("kind") != "action" or row.get("implementation") != entries[key][0]
                or row.get("groups") != groups[key] or not isinstance(row.get("pins"), list)
                or ("card" in row) != (key != "INNER_START")
                or row.get("card") != entries[key][2]
                or (not row["pins"] and key != "SHOW_TEXT")):
            raise ValueError("注册、类型或分组不符 " + key)
        for i, pin in enumerate(row["pins"]):
            validate_port(pin, f"{key}[{i}]")
        for k in ("dynamic", "types", "keys", "values"):
            indices = row.get(k, [])
            if (not isinstance(indices, list) or any(type(i) is not int or not 0 <= i < len(row["pins"]) for i in indices)
                    or len(set(indices)) != len(indices)):
                raise ValueError("动态针脚索引不符 " + key + " " + k)
        if not set(row.get("keys", []) + row.get("values", [])).issubset(row.get("types", [])):
            raise ValueError("键值联动针脚未加入类型组 " + key)


def risk(key, groups):
    """副作用复核范围。没有列出的间接影响仍按未知处理，不作为原生化许可。"""
    conditions = {
        "局部或全局变量读取": "GET_VARIABLE GET_OR_SET_VARIABLE",
        "屏幕变化与等待": "WAIT_SCREEN_CHANGE",
        "变量写入、通知或持久化": "SET_VARIABLE GET_OR_SET_VARIABLE ATOMIC_ADD",
        "集合原位修改": "LIST_ADD LIST_SET LIST_REMOVE LIST_REMOVE_OBJECT LIST_CLEAR LIST_SORT LIST_REVERSE "
                     "MAP_SET MAP_REMOVE MAP_CLEAR",
        "蓝图备注": "SHOW_TEXT",
        "代码或外部命令": "SHELL",
        "控制流": "WAIT_IF_LOGIC FOR_LOGIC WHILE_LOGIC IF_LOGIC SWITCH_LOGIC SEQUENCE_LOGIC WAIT_NODE",
        "交互或悬浮窗": "CHOICE_LOGIC LIST_CHOICE SELECTION_DIALOG INPUT_CONFIG PICK_NODE PICK_AREA MARK_AREA "
                  "STICK CLOSE_STICK",
        "文件写入": "WRITE_FILE WRITE_FILE_LINE CREATE_FILE DELETE_FILE COPY_FILE ZIP_ARCHIVE SAVE_IMAGE",
        "外部输入": "NODE_TOUCH EDITTEXT_INPUT EDITTEXT_PASTE SCROLL_CONTAINER TOUCH_NODE_FIND SYSTEM_KEY "
                "SEND_GAMEPAD_INPUT",
        "时钟或随机": "DELAY GET_CURRENT_TIME GET_CURRENT_DATE GET_AREA_RANDOM NUMBER_RANDOM RANDOM_LOGIC",
        "任务调度": "INNER_START CUSTOM_START CUSTOM_END EXECUTE_TASK PARALLEL_LOGIC",
        "运行日志": "LOG",
        "脚本调用": "SCRIPT",
    }
    categories = {"APP": "应用与屏幕", "SYSTEM": "系统服务", "NETWORK": "网络或连接",
                  "MESSAGE": "通知或广播", "MEDIA": "媒体或振动", "FILE": "文件系统",
                  "CLIPBOARD": "剪贴板", "NODE": "无障碍节点", "NODE_OPERATE": "无障碍节点",
                  "CLICK": "外部输入", "GESTURE": "外部输入", "THREAD": "并发与同步",
                  "TASK": "任务状态", "EVENT": "事件入口", "START": "开始或子任务",
                  "IMAGE": "图像资源", "RECOGNIZE": "识别服务", "COLOR": "颜色与图像",
                  "QRCODE": "二维码和图像", "LIST": "列表引用", "MAP": "字典引用",
                  "NUMBER": "数值求值", "STRING": "文本或转换", "BOOLEAN": "条件求值",
                  "POINT": "位置或手势数据", "AREA": "区域数据"}
    tags = [tag for tag, keys in conditions.items() if key in keys.split()]
    tags.extend(categories[g] for g in groups if g in categories and categories[g] not in tags)
    return tags or ["仅核对本地求值点，间接影响未验证"]


def audit(row, files, adapters):
    """沿继承链列出各方法内的取值和出口调用，隐式权限与分支次数另做动态验证。"""
    cls = row["implementation"]
    key = row["type"]
    methods, classes, sites = {}, [], {}
    inputs = {pin["field"] for pin in row["pins"] if not pin["out"] and "field" in pin}
    owners = []
    while cls != "Action":
        owners.append(cls)
        cls = re.search(r"\bclass \w+ extends (\w+)", files[cls])[1]
    inheritance = "\n".join(files[owner] for owner in owners)
    if (("DynamicPinsAction" in inheritance) != ("dynamic" in row)
            or any(("DynamicTypePinsAction" in inheritance) != (k in row) for k in ("types", "keys", "values"))):
        raise ValueError("动态针脚声明不符 " + key)
    if "ImageMatchPins.Owner" in files[owners[0]]:
        owners.append("ImageMatchPins")
    for cls in owners:
        body = files[cls]
        classes.append(body)
        for match in METHOD.finditer(body):
            name, params, code = match.groups()
            if "TaskRunnable" in params:
                methods.setdefault(name, cls)
            elif not name.startswith(("get", "is", "ready")):
                continue
            calls = []
            for site in SITE.finditer(code):
                op, arg, direct, dynamic = site.groups()
                if direct and direct not in inputs:
                    continue
                call = f"{op}({arg})" if op else f"{direct}.getValue" if direct else dynamic
                line = body.count("\n", 0, match.start(3) + site.start()) + 1
                calls.append(f"{line} {call}")
            if calls:
                sites[cls + "." + name] = calls
    for name in ("execute", "calculate", "resetReturnValue"):
        if row.get(name) != methods.get(name, "Action"):
            raise ValueError(f"执行入口不符 {key}.{name}")
    chain = "\n".join(classes)
    if key == "INNER_START":
        path, scope = "parent", "跟随父任务，不独立选择执行器"
    else:
        path, scope, _, _ = engine_matrix.classify(key, adapters)
    rules = {
        "BOOLEAN_AND": "本地模式和短路开关，再按动态顺序读取条件，命中短路停止",
        "FOR_LOGIC": "主入口读取起止和步长，跳出入口只设置标记",
        "WHILE_LOGIC": "主入口读取条件，分支执行后重读，跳出入口只设置标记",
        "EXECUTE_TASK": "首次同步后按动态顺序读取非执行输入，按 UID 传参",
        "LIST_SORT": "按比较次数调用出口，返回后读取比较值",
        "INNER_START": "执行父分支给定的起点",
        "SHOW_TEXT": "无执行或数据针脚",
    }
    if "FindExecuteAction" in owners:
        evaluation = "读取超时与间隔，再调用 find，未命中按间隔重试"
    elif "ExecuteOrCalculateAction" in owners and row["execute"] == "ExecuteOrCalculateAction":
        evaluation = "非实时执行，实时按需计算，业务入口 doAction"
    elif "dynamic" in row:
        evaluation = "按当前动态组顺序及选中分支读取"
    else:
        evaluation = "按 Java 方法及分支求值，不预读连线"
    return dict(path=path, scope=scope, evaluation=rules.get(key, evaluation), inputAndExitSites=sites,
                outputs=[i for i, p in enumerate(row["pins"]) if p["out"] and p["type"] not in ("EXECUTE", "ADD")],
                effects=risk(key, row["groups"]), directPermissionsAndServices=sorted(set(PERMISSIONS.findall(chain))),
                threads=["TaskRunnable", *sorted(set(THREAD.findall(chain)))],
                pauseAndStopCalls=sorted(set(STOP.findall(chain))))


def build(data, apks=None):
    """以一行元数据和逐动作 JSONL 归档，源文件改动或样本损坏时复核失败。"""
    header, rows = read_log(data, apks)
    groups, entries, adapters = catalog()
    validate(rows, groups, entries)
    paths = sorted([*ACTIONS.rglob("*.java"), *(ACTIONS.parent / "pin").rglob("*.java")],
                   key=lambda path: path.relative_to(engine_matrix.JAVA).as_posix())
    files = {path.stem: path.read_text(encoding="utf-8") for path in paths}
    sha = hashlib.sha256()
    for path in paths:
        sha.update(path.relative_to(engine_matrix.JAVA).as_posix().encode() + b"\0")
        sha.update(files[path.stem].encode() + b"\0")
    if len(files) != len(paths):
        raise ValueError("同名源码文件，请改用完整包名")
    code = {name: source(body) for name, body in files.items()}
    header.update(registrySha256=sha.hexdigest(), logSha256=hashlib.sha256(data).hexdigest(),
                  registered=len(rows) - 1, internal=1,
                  fallback="默认 Java。候选需整图预检，未通过在首次业务之前回退，业务开始后不重放",
                  pause="Java 执行进度检查暂停，执行出口检查中断。卡内等待和停止调用另列，空表不保证可中断",
                  evidence="真实构造器与顶层标识往返。源码按方法标出调用点，分支、间接权限与副作用未逐卡执行")
    for row in rows:
        row["title"] = entries[row["type"]][1]
        row["audit"] = audit(row, code, adapters)
    return "".join(json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n" for row in [header, *rows])


def main():
    """读取主调度保存的原始 instrumentation 日志，生成或精确复算。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--test-apk", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if bool(args.apk) != bool(args.test_apk):
        parser.error("同时指定主包和测试包")
    apks = None
    if args.apk:
        apks = dict(apk=hashlib.sha256(args.apk.read_bytes()).hexdigest(),
                    testApk=hashlib.sha256(args.test_apk.read_bytes()).hexdigest())
    data = args.log.read_bytes()
    manifest = build(gzip.decompress(data) if args.log.suffix == ".gz" else data, apks)
    if args.check:
        if args.out.read_text(encoding="utf-8") != manifest:
            raise SystemExit("R16 动作清单与设备记录或当前源码不一致")
    else:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(manifest, encoding="utf-8", newline="\n")
    header = json.loads(manifest.splitlines()[0])
    print(f"R16 registered={header['registered']} internal={header['internal']} logSha256={header['logSha256']}")


if __name__ == "__main__":
    main()
