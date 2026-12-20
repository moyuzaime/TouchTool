"""R23 固定候选的兼容短测。--plan 只打印命令，传目录时只读原文或 gzip 归档。"""
import argparse
from datetime import datetime
import gzip
import json
from pathlib import Path
import re
import struct
import zipfile

import action_contracts
import apk_probe
import engine_accept
import r16_freeze as freeze
import r22_adapters
import r22_boundaries
import r22_network
import r22_pressure
from r16_freeze import canonical, require, sha

REPORT = freeze.ROOT / "docs/reports/performance"
PREFIX = "top.bogey.touch_tool."
REFERENCE = {
    "baseline": ("R19/coll5", "baseline", 4, 17),
    "replay": ("R19/coll5", "replay", 7, 21),
    "edits": ("R16/layout2", "engineEdits", 2, 2),
    "settings": ("R16/layout2", "settings", 2, 9),
    "regression": ("R22/sys4", "engine", 92, 44),
}
SYSTEM = {
    "boundary": ("r22", "runtime.engine.SystemBoundaryDeviceTest", 3, 14),
    "windows": ("r22", "utils.float_window_manager.LogWindowBoundaryDeviceTest", 3, 3),
    "matrix": ("r22", "runtime.engine.AdapterMatrixDeviceTest", 3, 234),
    "pressure": ("r22", "bean.save.log.DetailPressureDeviceTest", 3, 8),
    "scalar": ("r22", "bean.save.log.DetailScalarDeviceTest", 3, 0),
    "detailFailure": ("detailFailure", "bean.save.log.DetailFailureDeviceTest", 7, 0),
    "contracts": ("contracts", "bean.action.ActionContractsDeviceTest", 1, 245),
    "probe": ("apkProbe", "perf.ApkProbeDeviceTest,bean.action.logic.ScriptActionDeviceTest", 6, 3),
    "trim": ("blueprintTrim", "ui.blueprint.BlueprintTrimDeviceTest#offscreen", 1, 2),
    "persist": ("persistence", "runtime.engine.EngineAcceptanceDeviceTest#persistence", 1, 5),
    "switches": ("switches", "runtime.engine.EngineAcceptanceDeviceTest#switches", 1, 102),
}
NETWORK = {"queued": 9, "triggers": 10, "network": 15, "ws": 13, "waits": 6}
DETAIL = "bean.save.log.DetailLogDeviceTest#"
PAGES = "ui.EditorUiDeviceTest#"
PICKER = "ui.blueprint.picker."
CANVAS = "ui.blueprint.CanvasSpecialDeviceTest#"
EXTRA = {"trim": "-e group E", "switches": "-e rounds 100", "waits": "-e rounds 1",
         "editorPagesLand": "-e editorLand 1"}
ERRORS = (b"INSTRUMENTATION_FAILED", b"INSTRUMENTATION_ABORTED", b"INSTRUMENTATION_RESULT: shortMsg",
          b"FAILURES!!!", b"INSTRUMENTATION_STATUS: stack=", b"Process crashed.")


def file_bytes(folder, filename):
    """同名文件和压缩归档不得同时存在，不使用未完的采集。"""
    paths = [folder / (filename + ext) for ext in ("", ".gz") if (folder / (filename + ext)).is_file()]
    require(len(paths) == 1 and not any((folder / (name + ".partial")).exists()
            for name in (Path(filename).stem, filename)), "缺少唯一完整文件 " + filename)
    path = paths[0]
    with (gzip.open if path.suffix == ".gz" else open)(path, "rb") as stream:
        data = stream.read(16 * 1024**2 + 1)
    require(0 < len(data) <= 16 * 1024**2, "长度异常 " + filename)
    return data


def parse(data, count, rows=0):
    """历史日志里 JUnit OK 可能含跳过项，本轮只接受逐条成功。"""
    require(not any(error in data for error in ERRORS), "异常或中断")
    require(sum(s.startswith(b"OK (") for s in data.splitlines()) == 1, "缺少唯一测试结束行")
    return freeze.parse(data, count, rows)


def historical(name, count):
    """取 R15 S4 的方法集合，仅允许明确保留到长测的 continuousCanvas 在旧记录跳过。"""
    raw = file_bytes(REPORT / "R15/v31", "s4-" + name + ".log")
    if name != "special":
        return set(parse(raw, count))
    passed, skipped = [], []
    for line in raw.decode("utf-8-sig").splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: class="):
            cls = line.split("=", 1)[1]
        if line.startswith("INSTRUMENTATION_STATUS: test="):
            method = cls + "#" + line.split("=", 1)[1]
        if line == "INSTRUMENTATION_STATUS_CODE: 0":
            passed.append(method)
        if line == "INSTRUMENTATION_STATUS_CODE: -4":
            skipped.append(method)
    require(len(set(passed)) == len(passed) == count and skipped == [PREFIX + CANVAS + "continuousCanvas"],
            "S4 历史跳过项异常")
    return set(passed)


def ui_cases():
    """列出无需改动外部权限的编辑、动态针脚、取色与日志用例。"""
    def cases(prefix, methods):
        return {PREFIX + prefix + method for method in methods.split()}

    picker = (cases(PICKER + "ImagePickerPreviewDeviceTest#", "modeVisibilityAndPreview "
                    "previewSettingsFollowModeAndStayLocal previewCropsAndRestoresScreenCoordinates "
                    "repeatedAndComparedPreview emptyTemplateDisablesActions")
              | cases(PICKER + "ImagePreviewSaveDeviceTest#", "saveUndoReload optionsAndLinks "
                      "batchImageAndSettingsUndoTogether cancelAndPlainPicker")
              | cases(PICKER + "ColorPickerPreviewDeviceTest#", "editRgbWithDynamicColors")
              | cases(PICKER + "PickerTargetDeviceTest#", "ocrQueryUsesFirstEligibleItem ocrFrameMapsSourceToScreen"))
    extra = cases(PICKER + "PickerTargetDeviceTest#", "tapWrappedOcrTextSelectsWholeResult ordinaryAndTestLayouts")
    require(len(picker | extra) == 14 and (picker | extra) <= historical("picker", 40), "取色或预览不在 S4")
    pages = cases(PAGES, "scriptRunsAndSavesOnlyOnConfirmation actionListSearchAndPick "
                         "formulaInsertionAtCursor codeCloseDiscardsChanges")
    canvas = cases("ui.blueprint.", "CanvasEntryDeviceTest#searchLogBadgeAndCode "
                                   "PinSelectionUndoDeviceTest#regularAndDropdownKeepSelection")
    return dict(special=historical("special", 29), themes=historical("theme", 13), picker=picker, pickerExtra=extra,
                editor=canvas | pages, editorPagesLand=pages,
                texture=cases("ui.blueprint.CanvasTextureDeviceTest#", "poolBoundAndDrop overlappingRow "
                              "editDuringPan editDuringPanWithoutReuse pixelCopyAfterTrim"),
                detailWait=cases(DETAIL, "jsonRoundTripAndRawBounds clearWhilePendingAndSwitch lateBranch "
                                        "duringWaitAndPause concurrentMapSnapshots"),
                **{name: cases(DETAIL, "acrossProcesses") for name in ("writeReceipt", "readReceipt")})


def reference(name):
    folder, _, count, rows = REFERENCE[name]
    return parse(file_bytes(REPORT / folder, name + ".log"), count, rows)


def commands():
    """生成 PowerShell 模板供主调度核查。依次独占 K70，每对落盘日志共用一次新令牌。"""
    cases = {}
    for name, (_, suite, _, _) in REFERENCE.items():
        cases[name] = suite, sorted(set(m.split("#")[0] for m in reference(name)))
    for name, (suite, classes, _, _) in SYSTEM.items():
        cases[name] = suite, [PREFIX + key for key in classes.split(",")]
    for name in NETWORK:
        cases[name] = name if name in ("triggers", "waits") else "r22", [r22_network.METHOD[name]]
    for name, methods in ui_cases().items():
        suite = "detailWait" if name == "detailWait" else "r23"
        if name.startswith(("write", "read")):
            suite = "detailDisk"
        # 编辑页与画布同组时，先走主 Activity 的画布入口。
        cases[name] = suite, sorted(methods, key=lambda m: (m.startswith(PREFIX + PAGES), m))
    for name, (suite, tests) in cases.items():
        extra = EXTRA.get(name, "")
        if suite == "detailDisk":
            phase = name.removesuffix("Receipt")
            if phase == "write":
                yield "$token = [guid]::NewGuid().ToString('N')"
            extra = f"-e phase {phase} -e token $token"
        yield (f"adb -s {freeze.DEVICE[0]} shell am instrument -w -r -e suite {suite} "
               f"-e class '{','.join(tests)}' {extra} {freeze.RUNNER}  # {name}.log")


def compare(name, data):
    """R19 的别名传播和 R22 的引擎回退为当前语义，计时仅核形状和合法范围。"""
    _, _, count, rows = REFERENCE[name]
    actual, expected = parse(data, count, rows), reference(name)
    require(set(actual) == set(expected), "测试方法漂移 " + name)
    if name == "regression":
        require(historical("action", 4) <= set(actual), "S4 业务动作缺失")
        r22_adapters.verify_engine_samples(data)
        for table in (actual, expected):
            freeze.check_layout(table)
            freeze.check_extension("engine", table)
    for method in actual:
        freeze.check_fields(expected[method], actual[method])
        require(freeze.semantic(actual[method]) == freeze.semantic(expected[method]), "样本语义不符 " + method)


def check_disk(receipt, logs, installed):
    """设备断言核对进程不同和 100 对父子日志。主机回执核对同一轮令牌、顺序和原文摘要。"""
    items = [json.loads(line, object_pairs_hook=freeze.unique) for line in receipt.splitlines()]
    require(len(items) == 2, "缺少跨进程回执")
    last = datetime.fromisoformat(installed)
    for phase, item in zip(("write", "read"), items):
        name = phase + "Receipt"
        start, end = map(datetime.fromisoformat, (item["started"], item["ended"]))
        require(item["command"] == ["build/v40/short.py", "reference/candidate", "detailDisk",
                                    DETAIL + "acrossProcesses", name, phase] and last <= start < end
                and item["sha256"] == sha(logs[name]), "跨进程调用或时间不符 " + name)
        require(re.fullmatch("[a-f0-9]{64}", item["tokenSha256"])
                and item["tokenSha256"] == items[0]["tokenSha256"], "跨进程令牌不符")
        last = end
    require(logs["writeReceipt"] != logs["readReceipt"], "跨进程日志重复")
    return dict(receiptSha256=sha(receipt), paired=True)


def build_id(data):
    """读取 arm64 ELF 的 GNU Build ID，原始库和 APK 中的剥离库应一致。"""
    require(len(data) >= 64 and data[:6] == b"\x7fELF\x02\x01" and data[18:20] == b"\xb7\x00", "目标不是 arm64 ELF")
    start, = struct.unpack_from("<Q", data, 32)
    step, count = struct.unpack_from("<HH", data, 54)
    require(step == 56 and start + count * step <= len(data), "ELF 程序头截断")
    ids = []
    for i in range(count):
        kind, _, pos, _, _, size = struct.unpack_from("<IIQQQQ", data, start + i * step)
        if kind != 4:  # PT_NOTE
            continue
        end = pos + size
        require(end <= len(data), "ELF 注释越界")
        while pos + 12 <= end:
            names, desc, typ = struct.unpack_from("<III", data, pos)
            pos += 12
            payload = pos + ((names + 3) & ~3)
            require(payload + desc <= end, "ELF 注释截断")
            if typ == 3 and data[pos:pos + names] == b"GNU\x00":
                ids.append(data[payload:payload + desc].hex())
            pos = payload + ((desc + 3) & ~3)
    require(len(ids) == 1 and len(ids[0]) == 40, "需唯一 SHA-1 GNU Build ID")
    return ids[0]


def install(folder, frozen_path=None):
    """原件在场时复算四个文件和两组 Build ID。归档只能核对冻结记录、安装清单和实测包摘要。"""
    info = freeze.manifest(file_bytes(folder, "manifest.json"))
    data = frozen_path.read_bytes() if frozen_path else file_bytes(folder, "frozen.json")
    frozen = json.loads(data, object_pairs_hook=freeze.unique)
    if frozen_path and any((folder / name).exists() for name in ("frozen.json", "frozen.json.gz")):
        local = json.loads(file_bytes(folder, "frozen.json"), object_pairs_hook=freeze.unique)
        require(canonical(frozen) == canonical(local), "两份候选记录不一致")
    libraries = {"libtouch_core.so", "libnative.so"}
    require(all(re.fullmatch("[0-9a-f]{40}", frozen.get(k, "")) for k in ("commit", "tree"))
            and {"-PrustCore=true", "-Pr0Benchmark=true", ":app:assembleRelease",
                 ":app:assembleReleaseAndroidTest"} <= set(frozen.get("args", "").split()),
            "候选源码标识或构建参数不完整")
    hashes, ids = frozen["sha256"], frozen["ids"]
    require(set(hashes) == libraries | {"app.apk", "test.apk"} and set(ids) == libraries
            and len(set(hashes.values())) == 4 and len(set(ids.values())) == 2
            and all(re.fullmatch("[0-9a-f]{64}", digest) for digest in hashes.values())
            and all(re.fullmatch("[0-9a-f]{40}", ident) for ident in ids.values()), "候选文件摘要或 Build ID 不完整")
    require(info["sha256"] == {freeze.PKG: hashes["app.apk"], freeze.PKG + ".test": hashes["test.apk"]},
            "安装记录不属于冻结候选")
    present = any((folder / name).exists() for name in hashes)
    if present:
        for name, digest in hashes.items():
            require(sha((folder / name).read_bytes()) == digest, "原始文件摘要不符 " + name)
        with zipfile.ZipFile(folder / "app.apk") as apk:
            for name in libraries:
                entry = "lib/arm64-v8a/" + name
                require(apk.namelist().count(entry) == 1 and build_id(apk.read(entry)) == ids[name]
                        == build_id((folder / name).read_bytes()), "APK 与原始符号不匹配 " + name)
    return info, dict(commit=frozen["commit"], tree=frozen["tree"], frozenSha256=sha(canonical(frozen)),
                      originalFilesChecked=present, serial=info["serial"], model=info["model"], sha256=info["sha256"])


def check_trim(env, record):
    """按原有蓝图回收门槛检查离屏缓存、平移重建、回编辑与解绑。"""
    samples = record["samples"]
    require(env.get("group") == record["group"] == "E" and env["canvas"] is record["canvas"] is True
            and env["rustEnabled"] is record["rustEnabled"] is True and record["kind"] == "r16Trim"
            and [s["phase"] for s in samples] == "edit fit pan trim idle return focus detached".split(),
            "蓝图回收场景不全")
    for sample in samples:
        require(0 <= sample["offscreenBytes"] <= sample["bitmapBytes"] <= 32 * 1024**2
                and 0 <= sample["jobs"] <= 2 and 0 <= sample["pool"] <= 12
                and all(sample["resources"][k] > 0 for k in ("javaBytes", "nativeBytes", "pssKiB")),
                "缓存上限或内存采样异常")
    _, _, pan, trim, idle, back, focus, end = samples
    require(pan["offscreenBytes"] > 0 and trim["removed"] > 0 and trim["visibleBefore"] == trim["bitmapBytes"]
            and trim["offscreenBytes"] == idle["offscreenBytes"] == record["retainedAfterTrim"] == 0
            and back["tiles"] > trim["tiles"] and focus["scale"] >= .2 and focus["children"] > 0
            and end["bound"] is False and all(end[k] == 0 for k in ("children", "tiles", "jobs", "scenes",
                                                                    "pool", "bitmapBytes")), "离屏回收或解绑异常")
    return dict(removed=trim["removed"], retained=record["retainedAfterTrim"])


def check_system(logs, apk, apk_size=None):
    """跨套件对照同一台设备和包体，并核对导入、冻结、释放与 100 次前后台切换。"""
    tables = {name: parse(logs[name], count, rows) for name, (_, _, count, rows) in SYSTEM.items()}
    header, actions = action_contracts.read_log(logs["contracts"], {"apk": apk[freeze.PKG],
                                                                  "testApk": apk[freeze.PKG + ".test"]})
    _, old = action_contracts.read_log(file_bytes(REPORT / "R16", "contracts.log"))
    require(header["package"] == freeze.PKG and canonical(actions) == canonical(old), "隔离包动作结构漂移")
    apk_probe.verify_stream(logs["probe"], apk_probe.CASES)
    r22_adapters.verify_matrix(logs["matrix"])
    boundary = r22_boundaries.verify(logs["boundary"], logs["windows"])
    require(boundary["systemMessages"] == 2, "系统覆盖日志没有真实显示")
    r22_pressure.analyze(logs["pressure"], logs["detailFailure"], logs["scalar"])
    for name, rows in NETWORK.items():
        parse(logs[name], 1, rows)
        tables[name] = r22_network.verify(name, logs[name])
    common = tables["network"]["env"]
    require((apk_size is None or common["apkBytes"] == apk_size)
            and common["api"] == header["sdk"] and all(canonical(tables[k]["env"]) == canonical(common)
                                                      for k in NETWORK), "环境头不一致")
    details = dict(actions=len(actions), boundary=boundary)
    for name in ("persist", "switches", "trim"):
        key = PREFIX + SYSTEM[name][1]
        require(set(tables[name]) == {key}, "设备用例错位 " + name)
        env, *rows = tables[name][key]
        require(canonical({k: env[k] for k in common}) == canonical(common), "设备环境不符 " + name)
        if name == "trim":
            details[name] = check_trim(env, *rows)
            continue
        require(canonical(rows.pop()) == canonical(dict(kind="release", handles=0)), "缺少退出释放 " + name)
        if name == "persist":
            details[name] = engine_accept.persistence(rows)
        else:
            require(all(type(row["sameActivity"]) is bool and type(row["cycle"]) is int
                        and type(row["handles"]) is int for row in rows), "前后台采样类型异常")
            details[name] = engine_accept.switches(rows, 100)
    return details


def analyze(folder, frozen_path=None):
    """只统计完成且逐项复核通过的套件，单独声明 S4 未覆盖项。"""
    folder = Path(folder)
    info, build = install(folder, frozen_path)
    ui = ui_cases()
    logs = {name: file_bytes(folder, name + ".log") for name in (*REFERENCE, *SYSTEM, *NETWORK, *ui)}
    for name in REFERENCE:
        compare(name, logs[name])
    size = (folder / "app.apk").stat().st_size if build["originalFilesChecked"] else None
    result = check_system(logs, info["sha256"], size)
    result["disk"] = check_disk(file_bytes(folder, "diskReceipt.jsonl"), logs, info["time"])
    for name, cases in ui.items():
        require(set(parse(logs[name], len(cases))) == cases, name + " 方法不符")
    summary = {}
    for name, data in logs.items():
        summary[name] = dict(sha256=sha(data), tests=data.splitlines().count(b"INSTRUMENTATION_STATUS_CODE: 1"),
                             rows=data.splitlines().count(b"INSTRUMENTATION_STATUS_CODE: 2"))
    return dict(build=build, passed=summary, details=result,
                tests=sum(t["tests"] for t in summary.values()), rows=sum(t["rows"] for t in summary.values()),
                excluded={"s4Picker": sorted(historical("picker", 40) - ui["picker"] - ui["pickerExtra"]),
                          "s4Special": ["continuousCanvas"], "s4Run": "需要真实无障碍服务"})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, nargs="?")
    parser.add_argument("--plan", action="store_true", help="只打印 K70 隔离包复测模板，不执行")
    parser.add_argument("--frozen", type=Path, help="单独归档的候选 frozen.json，默认与日志同目录")
    args = parser.parse_args()
    if args.plan == bool(args.folder):
        parser.error("须选择 --plan 或一个核验目录")
    if args.plan:
        print("\n".join(commands()))
    else:
        print(json.dumps(analyze(args.folder, args.frozen), ensure_ascii=False, indent=2))
