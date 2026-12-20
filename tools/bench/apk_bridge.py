"""隔离包跨 DEX 检查。以未压缩 .r0 的主包和配套测试包为所有权基线。"""
import argparse
import json
from pathlib import Path
import struct
import zipfile

import apk_size

# 与隔离 Release 的合并清单对齐。Room 和 InputMerger 由 WorkManager 在运行期按类名创建。
STARTUP = (
    "Landroidx/emoji2/text/EmojiCompatInitializer;",
    "Landroidx/work/WorkManagerInitializer;",
    "Landroidx/lifecycle/ProcessLifecycleInitializer;",
    "Lcom/king/logx/initialize/LogXInitializer;",
    "Landroidx/profileinstaller/ProfileInstallerInitializer;",
    "Landroidx/work/impl/WorkDatabase_Impl;",
    "Landroidx/camera/camera2/Camera2Config$DefaultProvider;",
    "Landroidx/work/OverwritingInputMerger;",
    "Landroidx/work/ArrayCreatingInputMerger;",
    "Landroidx/startup/InitializationProvider;",
    "Lcom/google/mlkit/common/internal/MlKitInitProvider;",
    "Landroidx/core/content/FileProvider;",
    "Lrikka/shizuku/ShizukuProvider;",
    "Ltop/bogey/touch_tool/MainApplication;",
)


def declared_registration(data, cursor, u32, label, types):
    """遍历 class_data 的真实方法定义。Firebase 按类名反射创建实例，类型引用不足以证明可构造。"""
    def value():
        nonlocal cursor
        result = 0
        for shift in range(0, 35, 7):
            byte = data[cursor]
            cursor += 1
            result |= (byte & 127) << shift
            if byte < 128:
                return result
        raise ValueError("DEX ULEB128 越界")

    methods = set()
    if not cursor:
        return methods
    static, instance, direct, virtual = (value() for _ in range(4))
    for _ in range(static + instance):
        value()
        value()
    for count in (direct, virtual):
        index = 0
        for _ in range(count):
            index += value()
            access, code = value(), value()
            _, proto, name = struct.unpack_from("<HHI", data, u32(92) + index * 8)
            pos = u32(76) + 12 * proto
            if access & 1 and not access & 8 and code and not u32(pos + 8):
                methods.add(label(name) + "()" + types[u32(pos + 4)])
    return methods


def missing_startup(host):
    """逐一检查合并清单及 WorkManager 运行时依赖的实例化入口。"""
    return [name + " <init>()V" for name in STARTUP if "<init>()V" not in host.get(name, ())]


def missing_registrars(host, tests):
    """同一注册器只应归属于指定 APK，并提供可调用的无参构造器和组件清单。"""
    entries = ("common/internal/CommonComponentRegistrar", "vision/barcode/internal/BarcodeRegistrar",
               "vision/common/internal/VisionCommonRegistrar", "vision/text/internal/TextRegistrar")
    errors = []
    for entry in entries:
        owner = "Lcom/google/mlkit/" + entry + ";"
        expected, other = (tests, host) if entry.startswith("vision/text") else (host, tests)
        if owner in other:
            errors.append(owner + " 归属错误")
        for method in ("<init>()V", "getComponents()Ljava/util/List;"):
            if method not in expected.get(owner, ()):
                errors.append(owner + " " + method)
    return errors


def inventory(path, registrars=None):
    """只读 DEX 类型、字段和类定义表。数组按元素类型归属，字符串中的类名不算定义。"""
    defined, references, fields = set(), set(), {}
    with zipfile.ZipFile(path) as archive:
        for name in archive.namelist():
            if not apk_size.DEX.fullmatch(name):
                continue
            data = archive.read(name)
            if not data.startswith(b"dex\n") or struct.unpack_from("<I", data, 32)[0] != len(data):
                raise ValueError("DEX 头不完整")

            def u32(offset):
                return struct.unpack_from("<I", data, offset)[0]

            def label(index):
                offset = u32(u32(60) + 4 * index)
                while data[offset] & 128:
                    offset += 1
                start = offset + 1
                return data[start:data.index(0, start)].decode("utf8", "replace")

            types = [label(u32(u32(68) + i * 4)) for i in range(u32(64))]
            references.update(t.lstrip("[") for t in types if t.lstrip("[").startswith("L"))
            for i in range(u32(96)):
                owner = types[u32(u32(100) + i * 32)]
                if owner in defined:
                    raise ValueError("DEX 重复类 " + owner)
                defined.add(owner)
                if registrars is not None and (owner in STARTUP or
                                               owner.startswith("Lcom/google/mlkit/") and owner.endswith("Registrar;")):
                    pointer = u32(u32(100) + i * 32 + 24)
                    registrars[owner] = declared_registration(data, pointer, u32, label, types)
            for i in range(u32(80)):
                index, _, field = struct.unpack_from("<HHI", data, u32(84) + i * 8)
                owner = types[index]
                if "/R$" in owner:
                    fields.setdefault(owner, set()).add(label(field))
    if not defined:
        raise ValueError("缺少 DEX 类定义")
    return defined, references, fields


def keep(app, test):
    """保留测试 APK 从宿主调用的外部类。资源仅保留实际读取项。"""
    host, _, _ = app
    own, references, fields = test
    lines = ["# .r0 的 androidTest 与主包分开压缩，宿主必须保留测试依赖的公共类型和成员。",
             "# 由 tools/bench/apk_bridge.py 根据隔离基线的两份 DEX 生成，修改测试依赖后复核。"]
    for owner in sorted((references & host) - own):
        name = owner[1:-1].replace("/", ".")
        if "/R$" in owner:
            body = " ".join("*** " + field + ";" for field in sorted(fields.get(owner, ())))
        elif name.startswith(("top.bogey.", "com.google.gson.", "org.mozilla.javascript.")):
            continue
        else:
            body = "!private <methods>; !private <fields>;"
        lines.append("-keep class " + name + " { " + body + " }")
    return "\n".join(lines) + "\n"


def compare(base, app, test):
    """只报告未压缩宿主确实定义的跨包依赖，避免把系统 API 当成被裁剪项。"""
    owners = base[0]
    classes, _, app_fields = app
    own, references, fields = test
    missing = sorted((references & owners) - classes - own)
    absent = sorted(f"{name} {key}" for name in fields.keys() & owners
                    for key in fields[name] - app_fields.get(name, set()))
    return dict(host=len(classes), test=len(own), missing=missing, missingResourceFields=absent)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("--rules", type=Path)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--candidate", type=Path)
    args = parser.parse_args()
    base = inventory(args.baseline / "app.apk")
    if args.rules:
        rules = keep(base, inventory(args.baseline / "test.apk"))
        if args.check:
            if args.rules.read_text(encoding="utf8") != rules:
                parser.error("跨包保留表与基线不符")
        else:
            args.rules.write_text(rules, encoding="utf8", newline="\n")
    if args.candidate:
        host, tests = {}, {}
        report = compare(base, inventory(args.candidate / "app.apk", host), inventory(args.candidate / "test.apk", tests))
        report["missingRegistrars"] = missing_registrars(host, tests)
        report["missingStartup"] = missing_startup(host)
        print(json.dumps(report))
        if any(report[key] for key in ("missing", "missingResourceFields", "missingRegistrars", "missingStartup")):
            parser.error("跨包或启动入口缺失")
