"""按 APK 实际 ZIP 占用拆分，并用本地 SDK/NDK 核对当前源码的反射与 JNI 入口。"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

import engine_matrix
import rust_symbols

PREFIX = "Ltop/bogey/touch_tool/"
ABI = "lib/arm64-v8a/"
OWN = ("libnative.so", "libtouch_core.so")
DEX = re.compile(r"classes(?:[2-9]|[1-9]\d+)?\.dex")
GROUPS = ("dex", "native", "resources", "res", "assets", "manifest", "metadata", "other")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def group(path):
    """DEX、资源表及 ZIP 容器分别计量，不能用解压大小充当下载体积。"""
    if DEX.fullmatch(path):
        return "dex"
    if path.startswith("lib/") and path.endswith(".so"):
        return "native"
    return {"AndroidManifest.xml": "manifest", "resources.arsc": "resources",
            "res": "res", "assets": "assets", "META-INF": "metadata"}.get(path.split("/")[0], "other")


def sizes(path):
    """保留每个 ABI 库和离线模型的实际内容摘要，并检查归档 CRC。"""
    groups = {key: dict(count=0, packed=0, unpacked=0) for key in GROUPS}
    members = {}
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)) or archive.testzip() is not None:
            raise ValueError("重复成员或 ZIP 损坏")
        for info in archive.infolist():
            name = info.filename
            totals = groups[group(name)]
            totals["count"] += 1
            totals["packed"] += info.compress_size
            totals["unpacked"] += info.file_size
            if group(name) == "native" or name.startswith("assets/mlkit_barcode_models/"):
                members[name] = dict(packed=info.compress_size, unpacked=info.file_size,
                                     method=info.compress_type, sha256=sha(archive.read(info)))
    total = path.stat().st_size
    return dict(bytes=total, sha256=sha(path.read_bytes()), groups=groups, members=members,
                containerBytes=total - sum(x["packed"] for x in groups.values()))


def signatures(lines):
    """只保留本项目和脚本接口的实际 DEX 声明，字段类型、构造器参数均按描述符匹配。"""
    declarations = {}
    owner = None
    for line in lines:
        line = line.strip()
        if line.startswith("Class descriptor "):
            owner = line.split("'")[1]
            if owner.startswith((PREFIX, "Lcom/google/android/accessibility/selecttospeak/")):
                if owner in declarations:
                    raise ValueError("重复类 " + owner)
                declarations[owner] = {}
            else:
                owner = None
        elif owner and line.startswith("name "):
            name = line.split("'")[1]
        elif owner and line.startswith("type "):
            descriptor = line.split("'")[1]
        elif owner and line.startswith("access "):
            declarations[owner][name, descriptor] = set(line.split("(", 1)[1].rstrip(")").split())
    return declarations


def contracts(classes, symbols, benchmark=True):
    """检查动作、针脚、JNI 构造器，生成静态数据模型字段及脚本方法的差分摘要。"""
    failures, native, fields, script = [], [], [], []
    generated, probes = [], []

    def constructor(owner, signature):
        if "PUBLIC" not in classes.get(owner, {}).get(("<init>", signature), set()):
            failures.append(owner + " " + signature)

    def imports(source):
        return {name.split(".")[-1]: "L" + name.replace(".", "/") + ";"
                for name in re.findall(r"import ([.\w]+);", source)}

    actions = engine_matrix.text("bean/action/ActionInfo.java")
    owners = imports(actions)
    registered = re.findall(r"new ActionInfo\(ActionType\.\w+,\s*(\w+)\.class,", actions)
    json_ctor = "(Lcom/google/gson/JsonObject;)V"
    for name in registered:
        constructor(owners[name], json_ctor)
        if name in {"GetVariableAction", "SetVariableAction", "GetOrSetVariableAction"}:
            constructor(owners[name], f"({PREFIX}bean/task/Variable;)V")
        else:
            constructor(owners[name], "()V")

    pins = engine_matrix.text("bean/pin/PinInfo.java")
    owners = imports(pins)
    registered_pins = re.findall(r"new PinInfo\((.*?)\);", pins, re.S)
    context = "Landroid/content/Context;"
    for row in registered_pins:
        args = [s.strip().removesuffix(".class") for s in row.split(",")]
        value, slot, widget = owners[args[2]], owners[args[3]], args[7]
        constructor(value, json_ctor)
        # 添加针脚与旧式多选由动作传入模板，不走自定义针脚的无参入口。
        if args[2] == "PinAdd":
            constructor(value, f"({PREFIX}bean/pin/Pin;)V")
            constructor(value, "(Ljava/util/List;)V")
        elif args[2] == "PinMultiSelect":
            constructor(value, f"({owners['PinObject']})V")
        else:
            constructor(value, "()V")
        constructor(slot, f"({context}{PREFIX}bean/pin/Pin;)V")
        if widget != "null":
            constructor(owners[widget], f"({context}{PREFIX}ui/blueprint/card/ActionCard;"
                                      f"{PREFIX}ui/blueprint/pin/PinView;{value}Z)V")

    if ("subType", owners["PinSubType"]) not in classes.get(owners["PinBase"], {}):
        failures.append("PinBase.subType")
    if "Lcom/google/android/accessibility/selecttospeak/SelectToSpeakService;" not in classes:
        failures.append("SelectToSpeakService")
    for signature in ("(DIIII)V", "(DIIIIF)V"):
        constructor(PREFIX + "utils/MatchResult;", signature)
    for owner, declarations in classes.items():
        for (name, descriptor), flags in declarations.items():
            key = " ".join((owner, name, descriptor))
            if "NATIVE" in flags:
                native.append(key)
                prefix = owner[1:-1].replace("_", "_1").replace("/", "_")
                symbol = "Java_" + prefix + "_" + name.replace("_", "_1")
                # 只有隔离包编入 bench，普通包不提供计量与 R9 对照探针。
                if not benchmark and owner == PREFIX + "runtime/nativecore/RustBridge;" and name in ("allocations", "measure"):
                    if symbol not in symbols:
                        probes.append(name)
                    else:
                        failures.append("正式包包含探针 " + name)
                elif symbol not in symbols:
                    failures.append(symbol)
            if (owner.startswith(PREFIX + "bean/") and not descriptor.startswith("(")
                    and not flags.intersection({"STATIC", "TRANSIENT", "SYNTHETIC"})):
                fields.append(key)
            if owner.startswith(PREFIX + "script/api/") and descriptor.startswith("(") and "PUBLIC" in flags:
                if "SYNTHETIC" in flags or "$$ExternalSynthetic" in owner:
                    generated.append(key)
                else:
                    script.append(key)

    def summary(keys):
        return dict(count=len(keys), sha256=sha("\n".join(sorted(keys)).encode()))

    if not all((registered, registered_pins, native, fields, script)):
        raise ValueError("缺少注册项或 DEX 声明")
    return dict(actions=len(registered), pins=len(registered_pins), modelFields=summary(fields),
                scriptMethods=summary(script), generatedPublic=sorted(generated), nativeMethods=summary(native),
                omittedBenchProbes=sorted(probes), missing=sorted(failures))


def inspect(path, sdk, llvm):
    """用 SDK 和 NDK 的正式工具检查分包、声明、装载方式和 ZIP 对齐。"""
    result = sizes(path)
    xml = rust_symbols.run(sdk, "aapt2", "dump", "xmltree", path, "--file", "AndroidManifest.xml")
    result["package"] = re.search(r'A: package="([^"]+)"', xml)[1]
    result["version"] = re.search(r':versionName\([^)]+\)="([^"]+)"', xml)[1]
    result["extractNativeLibs"] = re.search(r":extractNativeLibs\([^)]+\)=(true|false)", xml)[1] == "true"
    rust_symbols.run(sdk, "zipalign", "-c", "-P", "16", "4", path)
    result["zipAligned16k"] = True
    result["buildIds"] = {}
    symbols = set()
    with zipfile.ZipFile(path) as archive, tempfile.TemporaryDirectory() as tmp:
        for name in OWN:
            file = Path(tmp) / name
            file.write_bytes(archive.read(ABI + name))
            elf = rust_symbols.run(llvm, "llvm-readelf", "-n", file)
            identity = re.search(r"Build ID: ([0-9a-f]+)", elf)
            result["buildIds"][name] = identity[1] if identity else None
            nm = rust_symbols.run(llvm, "llvm-nm", "-D", "--defined-only", file)
            symbols.update(re.findall(r"\bJava_\w+", nm))
        # Windows dexdump 无法直接映射压缩 DEX。逐个提取到受控文件名，再以流式方式解析。
        with tempfile.TemporaryFile("w+b", dir=tmp) as stream:
            for name in sorted(archive.namelist()):
                if DEX.fullmatch(name):
                    file = Path(tmp) / name
                    file.write_bytes(archive.read(name))
                    subprocess.run([str(sdk / "dexdump"), "-n", str(file)], stdout=stream, timeout=120, check=True)
            stream.seek(0)
            classes = signatures(line.decode("utf8", "replace") for line in stream)
    result["contracts"] = contracts(classes, symbols, result["package"] == "top.bogey.touch_tool.r0")
    return result


def comparison(base, candidate):
    """对照完整 APK、压缩前后成员和依赖装载约束，静态检查不能替代真机兼容性测试。"""
    def content(item):
        return {name: row["sha256"] for name, row in item["members"].items()}

    old, new = base["contracts"], candidate["contracts"]
    contract_keys = ("actions", "pins", "modelFields", "scriptMethods", "nativeMethods")
    return dict(bytes=candidate["bytes"] - base["bytes"],
                containerBytes=candidate["containerBytes"] - base["containerBytes"],
                groups={k: candidate["groups"][k]["packed"] - base["groups"][k]["packed"] for k in GROUPS},
                samePackage=candidate["package"] == base["package"],
                sameLibrariesAndModels=content(candidate) == content(base),
                sameDeclaredContracts=all(new[k] == old[k] for k in contract_keys)
                and not old["missing"] and not new["missing"],
                sameGeneratedPublic=new["generatedPublic"] == old["generatedPublic"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--llvm", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("apk", nargs="+", metavar="标签=APK")
    args = parser.parse_args()
    results = {}
    for item in args.apk:
        label, path = item.split("=", 1)
        if not label or label in results:
            parser.error("标签为空或重复")
        results[label] = inspect(Path(path), args.build_tools, args.llvm)
        print(label, results[label]["bytes"], results[label]["contracts"]["missing"], flush=True)
    first = next(iter(results))
    compare = {k: comparison(results[first], v) for k, v in results.items() if k != first}
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(dict(reference=first, packages=results, deltas=compare), indent=2) + "\n", "utf8")
    if any(item["contracts"]["missing"] for item in results.values()):
        parser.error("存在缺失或非预期入口，详见报告")
