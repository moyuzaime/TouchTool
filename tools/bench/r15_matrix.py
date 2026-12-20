"""R15 A～E。同设备正反两轮，保留全部预热、失败和安装包哈希。"""
import argparse
import collections
import hashlib
import json
import subprocess
import time
from datetime import datetime
from pathlib import Path

import r0
import r15

ORDER = ("ABCDE", "EDCBA")
SUITES = ("runtime", "blueprint")


def packages(root):
    """A、B 必须来自历史应用，C、D、E 在同一个候选构建内切换。"""
    paths = {key: [root / key / name for name in ("app.apk", "test.apk")]
             for key in ("A", "B", "candidate")}
    digest = {key: [hashlib.sha256(p.read_bytes()).hexdigest() for p in pair] for key, pair in paths.items()}
    if len({pair[0] for pair in digest.values()}) != 3:
        raise ValueError("原始 Java、优化 Java 和候选包必须为三个独立应用构建")
    return paths, digest


def hashes(manifest, group):
    """将清单中同一构建的主包和测试包绑定到每个进程。"""
    key = group if group in ("A", "B") else "candidate"
    app, test = manifest["apk"][key]
    return {r0.PKG: app, r0.PKG + ".test": test}


def check_suite(folder, group, suite, manifest):
    """续测、分段验收与离线汇总共用同一套完整性检查。"""
    data = r0.read_suite(folder, suite)
    if not data or (folder / (suite + ".partial")).exists():
        raise ValueError("样本缺失或中断 " + str(folder))
    env, rows = data
    if (not env.get("finished") or env.get("apk") != hashes(manifest, group)
            or env["serial"] != manifest["serial"]):
        raise ValueError("构建、设备或结束状态不符 " + str(folder))
    verify(group, suite, env, rows)
    by_key = collections.defaultdict(list)
    for r in rows:
        by_key[f'{r["case"]}/{r["n"]}'].append(r)
    expected = {k for k in r0.MATRIX if k != "T12/28800"
                and (k.split("/")[0] in r15.SCENES) == (suite == "blueprint")}
    if set(by_key) != expected:
        raise ValueError("短测分组不完整 " + str(folder))
    for key, samples in by_key.items():
        result = r0.group_result(samples)
        if not result["complete"] or result["total"] < manifest["rounds"]:
            raise ValueError("样本量不足 " + key)
    return env, rows


class Sequence:
    """按采集顺序核验已完成进程，阻止拷贝首轮和跨组混用。"""
    def __init__(self):
        self.seen = set()
        self.finished = None
        self.pins = None

    def accept(self, folder, group, suite, manifest):
        env, rows = check_suite(folder, group, suite, manifest)
        start, finish = (datetime.fromisoformat(env[k]) for k in ("started", "finished"))
        if env["sha256"] in self.seen or finish < start or (self.finished and start < self.finished):
            raise ValueError("原始样本重复或采集顺序异常 " + str(folder))
        pins = {k: env[k] for k in r15.PINS}
        if self.pins is not None and pins != self.pins:
            raise ValueError("设备或显示参数变化 " + str(folder))
        self.seen.add(env["sha256"])
        self.finished, self.pins = finish, pins
        return rows


def run(args):
    if args.serial.startswith("emulator-"):
        raise ValueError("请指定真机")
    adb = ["adb", "-s", args.serial]
    if subprocess.check_output(adb + ["shell", "getprop", "ro.kernel.qemu"]).strip() == b"1":
        raise ValueError("拒绝模拟器")
    paths, digest = packages(args.builds)
    meta = dict(order=list(ORDER), serial=args.serial, apk=digest, rounds=args.rounds)
    out = args.out
    out.mkdir(parents=True, exist_ok=True)
    manifest = out / "manifest.json"
    if manifest.exists() and json.loads(manifest.read_text("utf8")) != meta:
        raise ValueError("续测时设备、顺序或构建不一致")
    if not manifest.exists():
        if any(out.iterdir()):
            raise ValueError("续测缺少原始清单")
        r0.write_json(manifest, meta)
    sequence = Sequence()
    for i, order in enumerate(ORDER):
        for group in order:
            folder = out / str(i) / group
            key = group if group in ("A", "B") else "candidate"
            installed = False
            for suite in SUITES:
                if (folder / (suite + ".partial")).exists():
                    raise ValueError("先保留中断现场并核验 " + str(folder))
                if any((folder / (suite + ext)).exists() for ext in (".jsonl", ".jsonl.gz")):
                    sequence.accept(folder, group, suite, meta)
                    print(i, group, suite, "已校验原始记录", flush=True)
                    continue
                if any((folder / (suite + ext)).exists() for ext in ("-env.json", ".log")):
                    raise ValueError("未完成的样本目录 " + str(folder))
                if not installed:
                    for apk, sha in zip(paths[key], digest[key]):
                        if hashlib.sha256(apk.read_bytes()).hexdigest() != sha:
                            raise ValueError("构建被替换 " + str(apk))
                        subprocess.run(adb + ["install", "-r", str(apk)], check=True)
                    installed = True
                time.sleep(3)
                print(i, group, suite, flush=True)
                r0.run(argparse.Namespace(serial=args.serial, suite=suite, out=folder, rounds=args.rounds,
                                         only="", seconds=0, apk=hashes(meta, group), group=group if key == "candidate" else None))
                sequence.accept(folder, group, suite, meta)
            if args.through == str(i) + group:
                return


def verify(group, suite, env, rows):
    """核对期望开关与实际执行，Java 直接业务不会被算成 Rust 样本。"""
    if group in "AB":
        if env.get("group"):
            raise ValueError("历史包不应支持候选开关")
        return
    for r in [env, *rows]:
        if (r.get("group") != group or r.get("canvas") != (group != "D")
                or r.get("rustEnabled") != (group != "C")):
            raise ValueError("应用开关与分组不一致 " + group)
    if suite == "runtime":
        for r in rows:
            if r.get("error"):
                continue
            if r.get("engine") not in {"java", "java-direct", "rust", "mixed"} or r["nativeErrors"]:
                raise ValueError("实际执行路径或错误数异常")
            if group == "C" and (r["nativeRuns"] or r["jniCalls"]):
                raise ValueError("关闭原生引擎后仍有原生任务")
            if group in "DE" and r["case"] in {"T01", "T13"} and not r["nativeRuns"]:
                raise ValueError("目标链意外回退 " + str(r["n"]))


def native_metrics(rows):
    """按实际执行取样。JNI 时间包含计算，用它作传输时间上界。"""
    samples = collections.defaultdict(list)
    for r in rows:
        if r["round"] >= 0 and not r.get("error") and r.get("actual") == r["expected"] and r.get("ns", 0) > 0:
            samples[f'{r["case"]}/{r["n"]}'].append(r)
    output = {}
    for key, group in samples.items():
        values = {name: r0.quantiles(r[name] for r in group if name in r)
                  for name in ("jniCalls", "jniBytes", "jniNs", "handleStart", "handleEnd", "cachedBytes",
                               "rustLiveBytes", "rustPeakBytes", "rustAllocBytes", "rustFreeBytes",
                               "rustAllocations", "planNs", "prepareTotalNs", "active")}
        values["jniTimePct"] = r0.quantiles(100 * r["jniNs"] / r["ns"] for r in group)
        values["totals"] = {name: sum(r[name] for r in group) for name in
                            ("hits", "compiles", "javaRuns", "nativeRuns", "fallbacks", "nativeErrors")}
        output[key] = values
    return output


def report(root, through=None):
    """每轮输出独立对照，原始失败由基线差异表保留。"""
    manifest = json.loads((root / "manifest.json").read_text("utf8"))
    if (manifest["order"] != list(ORDER) or manifest["rounds"] < 10 or
            len({hashes(manifest, g)[r0.PKG] for g in "ABC"}) != 3):
        raise ValueError("顺序异常")
    sequence = Sequence()
    for i, order in enumerate(ORDER):
        sets = {}
        for group in order:
            folder = root / str(i) / group
            result = r0.analyze(folder)
            if result["incomplete"] or result["missing"] != ["T12/28800"]:
                raise ValueError("短测缺组 " + str(folder))
            if not all(r["complete"] for r in result["groups"].values()):
                raise ValueError("短测样本量不足 " + str(folder))
            for suite in SUITES:
                rows = sequence.accept(folder, group, suite, manifest)
                if suite == "runtime":
                    paths = collections.defaultdict(collections.Counter)
                    for r in rows:
                        if r["round"] >= 0:
                            key = f'{r["case"]}/{r["n"]}'
                            failed = r.get("error") or r.get("actual") != r["expected"] or r.get("ns", 0) <= 0
                            paths[key]["failed" if failed else r.get("engine", "java")] += 1
                    result["paths"] = dict(paths)
                    if group in ("C", "D", "E"):
                        result["diagnostics"] = native_metrics(rows)
            r15.table(folder, folder)
            r0.write_json(folder / "matrix.json", result)
            sets[group] = result
            if through == str(i) + group and group != order[-1]:
                return
        compare = {a + "-" + b: r0.difference(sets[a], sets[b])
                   for a, b in ("AB", "BC", "BD", "CE", "AE")}
        r0.write_json(root / str(i) / "comparison.json", compare)
        if through == str(i) + order[-1]:
            return


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--builds", type=Path)
    parser.add_argument("--through", choices=[str(i) + g for i, order in enumerate(ORDER) for g in order])
    parser.add_argument("--rounds", type=int, default=10)
    options = parser.parse_args()
    if options.serial:
        if not options.builds or options.rounds < 10:
            parser.error("请指定构建根目录，短测至少 10 轮")
        with r0.device_guard(options.serial):
            run(options)
    report(options.out, options.through)
