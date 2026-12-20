"""K70 隔离包最小兼容性检查。默认只读归档，显式指定两份已装包时仅派发三组短测。"""
import argparse
from datetime import datetime
import gzip
import hashlib
import json
from pathlib import Path
import shutil
import subprocess

import action_contracts
import cold_start
import r0

SERIAL = "dae279cb"
MODEL = "23113RKC6C"
PREFIX = "top.bogey.touch_tool."
PROBE = PREFIX + "perf.ApkProbeDeviceTest"
SCRIPT = PREFIX + "bean.action.logic.ScriptActionDeviceTest"
LEGACY = PREFIX + "runtime.engine.LegacyReplayDeviceTest"
REFERENCE = r0.ROOT / "docs/reports/performance/R16/contracts.log.gz"
CASES = {
    (PROBE, "reflectionAndResources"): [dict(kind="apkReflection", actions=242, pins=42, widgets=36)],
    (PROBE, "scriptSurface"): [dict(kind="apkSandbox", exposed=10, hiddenGenerated=0, logs=4)],
    (PROBE, "nativeRoundTrip"): [dict(kind="apkNative", rust=1, handles=0, color=True)],
    (SCRIPT, "scriptResultIsWrittenOnDevice"): [],
    (SCRIPT, "scriptErrorIsWrittenOnDevice"): [],
    (SCRIPT, "stoppedTaskSkipsResultPins"): []
}
HISTORY = {(LEGACY, "oldPackage"): [
    {"kind": "baseline", "case": "legacy", "pass": name, "path": path,
     "steps": 3, "pins": 29, "rejected": "OPEN_APP" if path == "JAVA_FALLBACK" else "",
     "requests": ["start", "open", "wait-20000", "toast"]}
    for name, path in (("original", "JAVA"), ("candidate", "JAVA_FALLBACK"), ("reopened", "JAVA"))
]}


def read_json(path):
    return json.loads(path.read_text("utf-8-sig"))


def check_device(info):
    """只核验登记的 K70，不从其他机型补齐轮次。"""
    if (info.get("serial"), info.get("model")) != (SERIAL, MODEL):
        raise ValueError("设备不符")


def collect_installed(folder, app, test, *, history=True):
    """主调度仅在 K70 已装隔离包上执行固定短测，不安装、不重试、不覆盖旧记录。"""
    def prop(name):
        return subprocess.check_output(["adb", "-s", SERIAL, "shell", "getprop", name],
                                       timeout=30, encoding="utf8").strip()

    checks = (("contracts", "contracts", action_contracts.TEST),
              ("probe", "apkProbe", PROBE + "," + SCRIPT))
    if history:
        checks += (("legacy", "baseline", LEGACY),)
    with r0.device_guard(SERIAL):
        model = prop("ro.product.model")
        if model != MODEL or prop("ro.kernel.qemu") == "1":
            raise ValueError("只接受 K70 真机")
        files = {r0.PKG: app, r0.PKG + ".test": test}
        digests = {package: hashlib.sha256(path.read_bytes()).hexdigest() for package, path in files.items()}
        if digests != r0.installed_apks(SERIAL):
            raise ValueError("已安装包与短测目标不一致")
        folder.mkdir(parents=True, exist_ok=False)
        for name, path in (("app.apk", app), ("test.apk", test)):
            shutil.copyfile(path, folder / name)
        r0.write_json(folder / "manifest.json", dict(sha256=digests, model=model, serial=SERIAL,
                      system=prop("ro.build.fingerprint"), time=datetime.now().astimezone().isoformat()))
        for name, suite, tests in checks:
            r0.require_idle(SERIAL)
            if digests != r0.installed_apks(SERIAL):
                raise ValueError("短测中途换包")
            partial = folder / (name + ".partial")
            with partial.open("xb") as fp:
                subprocess.run(["adb", "-s", SERIAL, "shell", "am", "instrument", "-w", "-r",
                                "-e", "suite", suite, "-e", "class", tests, r0.RUNNER],
                               stdout=fp, stderr=subprocess.STDOUT, timeout=240, check=True)
            raw = partial.read_bytes()
            if name == "contracts":
                action_contracts.read_log(raw, dict(apk=digests[r0.PKG], testApk=digests[r0.PKG + ".test"]))
            else:
                verify_stream(raw, CASES if name == "probe" else HISTORY)
            partial.rename(folder / (name + ".log"))


def verify_stream(data, expected):
    """核对每个用例的起止、状态与回传所属方法，拒绝拼接或跳过。"""
    lines = data.decode("utf-8-sig").strip().splitlines()
    count = len(expected)
    ok = f"OK ({count} test{'s' if count != 1 else ''})"
    if (not lines or lines[-1] != "INSTRUMENTATION_CODE: -1" or
            [line for line in lines if line.startswith("OK (")] != [ok] or
            sum(line.startswith("INSTRUMENTATION_CODE:") for line in lines) != 1):
        raise ValueError("缺失唯一成功结束行")
    current, batch, done = None, {}, {}
    for line in lines:
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            if key in batch:
                raise ValueError("重复状态字段")
            batch[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = line.split(": ", 1)[1]
            method = (batch.get("class"), batch.get("test"))
            if code == "2" and current and set(batch) == {"r0"}:
                done[current].append(json.loads(batch["r0"]))
            elif ("r0" not in batch and method in expected and
                  batch.get("id") == "AndroidJUnitRunner" and batch.get("numtests") == str(count)):
                if code == "1" and current is None and method not in done and batch.get("current") == str(len(done) + 1):
                    current = method
                    done[method] = []
                elif code == "0" and method == current and batch.get("current") == str(len(done)):
                    current = None
                else:
                    raise ValueError("用例次序或状态异常")
            else:
                raise ValueError("未知用例或无所属方法的回传")
            batch = {}
        elif line.startswith(("INSTRUMENTATION_FAILED", "INSTRUMENTATION_RESULT: shortMsg")):
            raise ValueError("测试执行异常")
    if (batch or current or set(done) != set(expected) or
            any(json.dumps(done[key], sort_keys=True) != json.dumps(expected[key], sort_keys=True)
                for key in done)):
        raise ValueError("用例缺失或结果不符")
    return count


def verify_suite(folder, *, history=True, evidence=None):
    """验证 APK 哈希、真实动作表与历史任务，安装摘要须和设备测试回报一致。"""
    manifest = read_json(folder / "manifest.json")
    check_device(manifest)
    def read_log(name):
        """本机核验原包配原日志，压缩归档仅核对登记摘要和设备回报。"""
        if evidence is None:
            return (folder / (name + ".log")).read_bytes()
        return gzip.decompress((folder / (name + ".log.gz")).read_bytes())

    if evidence is None:
        digests = {r0.PKG + suffix: hashlib.sha256((folder / file).read_bytes()).hexdigest()
                   for suffix, file in (("", "app.apk"), (".test", "test.apk"))}
        if manifest["sha256"] != digests:
            raise ValueError("归档包与安装记录不符")
    else:
        digests = manifest["sha256"]
        pairs = read_json(evidence)["digests"].values()
        if not any(digests == {r0.PKG: pair["app.apk"], r0.PKG + ".test": pair["test.apk"]}
                   for pair in pairs if "test.apk" in pair):
            raise ValueError("归档摘要未匹配登记的两份 APK")
    header, actions = action_contracts.read_log(read_log("contracts"),
                                               dict(apk=digests[r0.PKG], testApk=digests[r0.PKG + ".test"]))
    _, reference = action_contracts.read_log(gzip.decompress(REFERENCE.read_bytes()))
    groups, entries, _ = action_contracts.catalog()
    action_contracts.validate(actions, groups, entries)
    if header["package"] != r0.PKG or actions != reference:
        raise ValueError("非隔离包或实测动作结构漂移")
    probe = verify_stream(read_log("probe"), CASES)
    if not history and any((folder / name).exists() for name in ("legacy.log", "legacy.log.gz", "legacy.partial")):
        raise ValueError("已有旧任务记录，不能跳过")
    legacy = verify_stream(read_log("legacy"), HISTORY) if history else 0
    return dict(sha256=digests, apkFilesChecked=evidence is None, actions=len(actions), tests=1 + probe + legacy,
                legacy="passed" if history else "not_run")


def compare_cold(folder, baseline, candidate):
    """只读复核正反交错的原始轮次，预热不计入分位数。"""
    env = read_json(folder / "env.json")
    check_device(env)
    builds = {"baseline": cold_start.package(baseline), "candidate": cold_start.package(candidate)}
    repeats = env["repeats"]
    if (env["builds"] != builds or list(env["builds"]) != list(builds) or
            builds["baseline"]["sha256"] == builds["candidate"]["sha256"] or
            type(repeats) is not int or repeats < 2 or repeats % 2 or (folder / "cold.partial").exists()):
        raise ValueError("冷启动构建或轮数不符")
    rows = [json.loads(line) for line in (folder / "cold.jsonl").read_text("utf8").splitlines()]
    expected = [(name, batch, i) for batch, order in enumerate((builds, reversed(builds)))
                for name in order for i in range(-1, repeats // 2)]
    keys = ("TotalTime", "WaitTime", "temperature")
    if ([(r["group"], r["batch"], r["index"]) for r in rows] != expected or
            any(type(r[k]) is not int or r[k] <= 0 for r in rows for k in keys)):
        raise ValueError("冷启动样本或温度缺失")
    samples = {name: {key: r0.quantiles(r[key] for r in rows if r["group"] == name and r["index"] >= 0)
                      for key in keys} for name in builds}
    deltas = {p: round((samples["candidate"]["TotalTime"][p] /
                       samples["baseline"]["TotalTime"][p] - 1) * 100, 3) for p in ("p50", "p95")}
    within = samples["candidate"]["TotalTime"]["p95"] * 100 <= samples["baseline"]["TotalTime"]["p95"] * 105
    return dict(repeats=repeats, samples=samples, totalTimeDeltaPct=deltas, p95Within5Pct=within)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path)
    parser.add_argument("--installed", type=Path, nargs=2, metavar=("APP", "TEST"))
    parser.add_argument("--without-legacy", action="store_true", help="仅供未编入旧任务用例的试验包，明确标为未测")
    parser.add_argument("--archive", type=Path, metavar="EVIDENCE", help="按登记摘要复核压缩日志，不能代替原包校验")
    parser.add_argument("--cold", type=Path)
    parser.add_argument("--baseline", type=Path)
    args = parser.parse_args()
    if bool(args.cold) != bool(args.baseline):
        parser.error("冷启动记录与基线包必须同时提供")
    if args.archive and (args.installed or args.cold):
        parser.error("压缩归档复算不安装、调度或读取冷启动包")
    if args.installed:
        collect_installed(args.run, *args.installed, history=not args.without_legacy)
    result = verify_suite(args.run, history=not args.without_legacy, evidence=args.archive)
    result["cold"] = compare_cold(args.cold, args.baseline, args.run / "app.apk") if args.cold else None
    print(json.dumps(result, indent=2))
