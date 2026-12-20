"""R15 串行长测。设备须已安装候选隔离包，重入时只复用校验通过的同一构建。"""
import argparse
import hashlib
import json
import subprocess
import time
from pathlib import Path

import detail_soak
import engine_soak
import r0

PHASES = ("canvas7", "logsoak", *engine_soak.DURATION, "soak")
TESTS = {"canvas7": "ui.blueprint.CanvasSpecialDeviceTest#continuousCanvas",
         "logsoak": "perf.DetailStabilityTest#continuous"}


def identify(serial, candidate):
    """核对安装主包和测试包，长测中途不覆盖安装。"""
    def shell(*args):
        return subprocess.check_output(["adb", "-s", serial, "shell", *args], text=True, timeout=45).strip()

    if serial.startswith("emulator-") or shell("getprop", "ro.kernel.qemu") == "1":
        raise ValueError("只允许真机")
    hashes = r0.installed_apks(serial)
    for package, apk in [(r0.PKG, "app.apk"), (r0.PKG + ".test", "test.apk")]:
        if hashes[package] != hashlib.sha256((candidate / apk).read_bytes()).hexdigest():
            raise ValueError("设备或候选包已变化 " + package)
    return dict(serial=serial, apk=hashes, phases=list(PHASES))


def canvas(rows):
    """应连续 30 分钟都有操作，每分钟卸载并核对一张画布。"""
    if len(rows) != 30:
        raise ValueError("缺少画布样本")
    previous = 0
    for i, row in enumerate(rows, 1):
        if not (i * 60000 <= row["elapsedMs"] < i * 60000 + 5000 and row["released"] == i
                and 0 <= row["live"] <= 2 and row["cycles"] > previous):
            raise ValueError("画布工作量、操作时间或释放数不符 " + str(i))
        previous = row["cycles"]
    return dict(cycles=previous, durationMs=rows[-1]["elapsedMs"], peakLive=max(x["live"] for x in rows))


def verify(root, name, manifest, *, publish=True):
    """离线复核可禁止改写既有报告。"""
    if name in engine_soak.DURATION:
        folder = root / "engine"
        meta = json.loads((folder / (name + "-env.json")).read_text("utf8"))
        if (not meta.get("finished") or meta["apk"] != manifest["apk"]
                or meta["serial"] != manifest["serial"] or meta["smoke"]):
            raise ValueError("非正式长测或构建不同")
        engine_soak.validate(folder, name)
        return
    folder = root / name
    loaded = r0.read_suite(folder, name)
    if not loaded or (folder / (name + ".partial")).exists():
        raise ValueError("长测样本缺失或中断 " + name)
    env, rows = loaded
    if not env.get("finished") or env.get("apk") != manifest["apk"]:
        raise ValueError("长测未结束或构建不同 " + name)
    if env["serial"] != manifest["serial"]:
        raise ValueError("设备不一致")
    if name == "canvas7":
        result = canvas(rows)
    elif name == "logsoak":
        result = detail_soak.analyze(folder, name, 1800)
    elif name == "soak":
        if not r0.verify_soak(rows):
            raise ValueError("八小时工作量不足")
        result = r0.analyze(folder)["groups"]["T12/28800"]
    else:
        raise ValueError("无效长测阶段")
    if publish:
        r0.write_json(folder / "summary.json", result)


def run(args):
    root = args.out
    if args.serial:
        root.mkdir(exist_ok=True, parents=True)
    path = root / "manifest.json"
    if not path.exists():
        if not args.serial:
            raise FileNotFoundError(path)
        if any(root.iterdir()):
            raise ValueError("长测目录非空但原始清单缺失")
        r0.write_json(path, identify(args.serial, args.candidate))
    manifest = json.loads(path.read_text("utf8"))
    if manifest["phases"] != list(PHASES) or set(manifest["apk"]) != {r0.PKG, r0.PKG + ".test"}:
        raise ValueError("长测清单不完整")
    for name in PHASES:
        if args.serial:
            if identify(args.serial, args.candidate) != manifest:
                raise ValueError("长测设备或构建不一致")
            print(time.strftime("%Y-%m-%d %H:%M:%S"), name, flush=True)
            if name in engine_soak.DURATION:
                folder = root / "engine"
                if not (folder / (name + ".jsonl.gz")).exists():
                    engine_soak.collect(argparse.Namespace(serial=args.serial, out=folder), name, False)
            elif not r0.read_suite(root / name, name):
                if any((root / name / (name + ext)).exists() for ext in (".partial", "-env.json", ".log")):
                    raise ValueError("请先保留中断记录 " + name)
                if name in TESTS:
                    r0.SUITES[name] = TESTS[name]
                r0.run(argparse.Namespace(serial=args.serial, suite=name, out=root / name, rounds=1, apk=manifest["apk"],
                                          seconds=28800 if name == "soak" else 1800, only=None))
            time.sleep(3)
        verify(root, name, manifest)
        print("通过", name, flush=True)
        if args.through == name and name != PHASES[-1]:
            return
    engine_soak.report(root / "engine", require_all=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--candidate", type=Path)
    parser.add_argument("--through", choices=PHASES, help="按顺序执行并校验到指定阶段")
    parser.add_argument("--out", type=Path, required=True)
    options = parser.parse_args()
    if options.serial and not options.candidate:
        parser.error("请指定候选包目录")
    if options.serial:
        with r0.device_guard(options.serial):
            run(options)
    else:
        run(options)
