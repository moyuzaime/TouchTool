"""R23 新旧候选 E 组交错对照。指定 K70 和单组目标才会安装、采集，默认只读已保存证据。"""
import argparse
from collections import Counter, defaultdict
import gzip
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time

import r0
import r15
import r15_matrix as matrix
from r16_freeze import DEVICE, canonical, manifest, require, sha, unique

REFERENCE = r0.ROOT / "docs/reports/performance/R15/v31"
ORDER = ("0v31", "0candidate", "1candidate", "1v31")
PACKAGES = {r0.PKG: "app.apk", r0.PKG + ".test": "test.apk"}


def read(path):
    return json.loads(path.read_bytes(), object_pairs_hook=unique)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def builds(root):
    """旧包绑定 V3.1 冻结提交，候选绑定实际安装清单和冻结文件，拒绝同包自比。"""
    old = read(REFERENCE / "frozen.json")["candidate"]
    new = read(root / "candidate/frozen.json")
    installed = manifest((root / "candidate/manifest.json").read_bytes())
    apk = {version: {key: digest(root / version / name) for key, name in PACKAGES.items()}
           for version in ("v31", "candidate")}
    require(list(apk["v31"].values()) == [old["apk"]["sha256"], old["testSha256"]], "旧版与冻结包不一致")
    require(apk["candidate"] == installed["sha256"] ==
            {key: new["sha256"][name] for key, name in PACKAGES.items()}, "候选与冻结或安装清单不符")
    require(apk["candidate"][r0.PKG] != apk["v31"][r0.PKG], "禁止同一应用自比")
    return dict(order=list(ORDER), serial=DEVICE[0], model=DEVICE[1], rounds=10, group="E", apk=apk,
                revisions={"v31": old["revision"], "candidate": new["commit"]})


def check_manifest(info):
    """验证归档信息，离线不要求保存 APK 本身。"""
    old = read(REFERENCE / "frozen.json")["candidate"]
    require(info["order"] == list(ORDER) and (info["serial"], info["model"]) == DEVICE
            and info["rounds"] == 10 and info["group"] == "E", "配对清单错误")
    require(info["revisions"]["v31"] == old["revision"] and re.fullmatch("[0-9a-f]{40}", info["revisions"]["candidate"])
            and info["apk"]["v31"] == {r0.PKG: old["apk"]["sha256"], r0.PKG + ".test": old["testSha256"]},
            "缺少冻结版本")
    apk = info["apk"]["candidate"]
    require(set(apk) == set(PACKAGES) and len(set(apk.values())) == 2 and
            all(re.fullmatch("[0-9a-f]{64}", value) for value in apk.values())
            and apk[r0.PKG] != info["apk"]["v31"][r0.PKG], "候选摘要错误")


def frequency():
    """只在计时区间外记录各调频策略的瞬时值。不可读时保留缺测，不能证明持续频率。"""
    try:
        raw = subprocess.check_output(["adb", "-s", DEVICE[0], "shell", "cat",
                                       "/sys/devices/system/cpu/cpufreq/policy*/scaling_cur_freq"],
                                      stderr=subprocess.DEVNULL, timeout=10)
        values = [int(value) for value in raw.split()]
        return values if values and all(n > 0 for n in values) else None
    except (ValueError, OSError, subprocess.SubprocessError):
        return None


def receipt(path, suite, count):
    """核对主机诊断原文中的起止测试、每行回执和成功退出。"""
    data = path.read_bytes()
    lines = [line.strip() for line in data.splitlines() if line.strip()]
    codes = [line for line in lines if line.startswith((b"INSTRUMENTATION_STATUS_CODE:",
             b"INSTRUMENTATION_CODE:", b"INSTRUMENTATION_FAILED", b"INSTRUMENTATION_ABORTED",
             b"INSTRUMENTATION_RESULT: shortMsg", b"INSTRUMENTATION_STATUS: stack=", b"FAILURES!!!", b"OK ("))]
    expected = [b"INSTRUMENTATION_STATUS_CODE: 1", *([b"INSTRUMENTATION_STATUS_CODE: 2"] * count),
                b"INSTRUMENTATION_STATUS_CODE: 0", b"OK (1 test)", b"INSTRUMENTATION_CODE: -1"]
    require(codes == expected and lines[-1] == expected[-1], "测试回执不完整 " + str(path))
    fields = dict(test=suite, current="1", numtests="1", id="AndroidJUnitRunner")
    fields["class"] = "top.bogey.touch_tool." + r0.SUITES[suite]
    for key, value in fields.items():
        prefix = b"INSTRUMENTATION_STATUS: " + key.encode() + b"="
        require([line[len(prefix):] for line in lines if line.startswith(prefix)] == [value.encode()] * 2,
                "测试入口不符 " + key)
    return sha(data)


def flags(suite, group):
    result = ["-e", "suite", suite, "-e", "class", "top.bogey.touch_tool." + r0.SUITES[suite],
              "-e", "rounds", "10", "-e", "seconds", "0"]
    return result + (["-e", "group", group] if group in "CDE" else [])


def workload(rows):
    """只比较负载定义和顺序，保留全部失败。动作耗时、执行路径和结果单独核对。"""
    return sha(canonical([[r["case"], r["n"], r["round"], r["expected"],
                           r.get("cards"), r.get("lines"), r.get("bytes"),
                           *(len(r.get(m + "FramesNs", [])) for m in r15.MOTIONS)] for r in rows]))


def validate_source(folder, suite, rows):
    """复算数据行，拒绝重复键、采样头改写主机元数据、预热标记或工作量变动。"""
    raw = folder / (suite + ".jsonl")
    data = raw.read_bytes() if raw.exists() else gzip.decompress(raw.with_suffix(".jsonl.gz").read_bytes())
    header, *body = [json.loads(line, object_pairs_hook=unique) for line in data.splitlines()]
    env = read(folder / (suite + "-env.json"))
    require(set(header).intersection(env) <= {"density", "model"} and env["sha256"] == sha(data)
            and body == rows, "采样头覆盖宿主或采样内容发生变化 " + str(folder))
    require(workload(rows) == workload(r0.read_suite(REFERENCE / "matrix/0/E", suite)[1]),
            "工作量或样本顺序与 V3.1 不符 " + suite)
    return env


def verify_suite(folder, suite, version, info, sequence):
    """复用五组原始序列、设备与实际路径检查，额外核对前后包、回执和 V3.1 工作量。"""
    apk = info["apk"][version]
    meta = dict(serial=info["serial"], rounds=10, apk={"candidate": [apk[k] for k in PACKAGES]})
    rows = sequence.accept(folder, "E", suite, meta)
    env = validate_source(folder, suite, rows)
    proof = read(folder / (suite + "-boundary.json"))
    require(env["flags"] == flags(suite, "E") and env["model"] == DEVICE[1] and env["fixture"] == "R0.1"
            and proof["before"] == apk == proof["after"] == env["apk"] and proof["sha256"] == env["sha256"]
            and proof["logSha256"] == receipt(folder / (suite + ".log"), suite, len(rows) + 1),
            "套件参数、构建或回执摘要错误 " + str(folder))
    for key in ("beforeKHz", "afterKHz"):
        values = proof[key]
        require(values is None or isinstance(values, list) and values and all(type(v) is int and v > 0 for v in values),
                "频率记录异常")
    return rows


def collect_one(folder, suite, apk):
    """一次派发一套测试。任意步骤中断都保留原始记录，禁止自动重试或补造边界。"""
    serial = DEVICE[0]
    time.sleep(3)
    r0.require_idle(serial)
    before = r0.installed_apks(serial)
    require(before == apk, "当前安装包不符")
    start = frequency()
    r0.run(argparse.Namespace(serial=serial, suite=suite, out=folder, rounds=10,
                              only=None, seconds=0, apk=apk, group="E"))
    end = frequency()
    after = r0.installed_apks(serial)
    env, rows = r0.read_suite(folder, suite)
    proof = dict(before=before, after=after, beforeKHz=start, afterKHz=end, sha256=env["sha256"],
                 logSha256=receipt(folder / (suite + ".log"), suite, len(rows) + 1))
    with (folder / (suite + "-boundary.json")).open("x", encoding="utf8") as out:
        json.dump(proof, out, indent=2)
    require(after == before, "采集期间构建变化")


def run(root, source, serial, through):
    """显式执行一个目标。先复核所有前置组，不补跑前序缺项，不覆盖失败现场。"""
    require(serial == DEVICE[0] and through in ORDER, "只允许指定 K70 和单个目标")
    info = builds(source)
    check_manifest(info)
    with r0.device_guard(serial):
        adb = ["adb", "-s", serial]
        for prop, value in (("ro.kernel.qemu", "1"), ("ro.product.model", DEVICE[1])):
            actual = subprocess.check_output([*adb, "shell", "getprop", prop], timeout=30, encoding="utf8").strip()
            require(actual != value if prop == "ro.kernel.qemu" else actual == value, "仅允许 K70")
        root.mkdir(parents=True, exist_ok=True)
        path = root / "manifest.json"
        if path.exists():
            require(read(path) == info, "构建、设备或协议变化")
        else:
            require(through == ORDER[0] and not any(root.iterdir()), "首组须从全新目录开始")
            with path.open("x", encoding="utf8") as out:
                json.dump(info, out, indent=2)
        gap = False
        for step in ORDER:
            for process in matrix.SUITES:
                present = any((root / step[0] / step[1:]).glob(process + "*"))
                require(not gap or not present, "检测到跨组缺项，保留现场 " + step)
                gap |= not present
        sequence = matrix.Sequence()
        for key in ORDER:
            version = key[1:]
            folder = root / key[0] / version
            installed = False
            for suite in matrix.SUITES:
                if not any(folder.glob(suite + "*")):
                    require(key == through, "先完成前置组 " + key)
                    apk = info["apk"][version]
                    if not installed:
                        r0.require_idle(serial)
                        for package, name in PACKAGES.items():
                            file = source / version / name
                            require(digest(file) == apk[package], "构建已变化 " + name)
                            subprocess.run([*adb, "install", "-r", str(file)], check=True, timeout=180)
                        installed = True
                    print(key, suite, "开始", flush=True)
                    collect_one(folder, suite, apk)
                verify_suite(folder, suite, version, info, sequence)
                print(key, suite, "已核对", flush=True)
            if key == through:
                return


def distribution(folder, runtime, native=True):
    """对每组保留实际路径、分配、JNI 上界和蓝图的有符号增量。"""
    result = r0.analyze(folder)
    require(not result["incomplete"] and result["missing"] == ["T12/28800"], "短测不完整")
    paths = defaultdict(Counter)
    for row in runtime:
        if row["round"] >= 0:
            failed = row.get("error") or row.get("actual") != row["expected"] or row.get("ns", 0) <= 0
            route = row.get("engine", "java")
            if native and not failed:
                java, rust = row["javaRuns"], row["nativeRuns"]
                require(min(java, rust) >= 0 and route == (("mixed" if java else "rust") if rust else
                        ("java" if java else "java-direct")), "执行路径与计数矛盾 " + row["case"])
            paths[f'{row["case"]}/{row["n"]}']["failed" if failed else route] += 1
    for suite in matrix.SUITES:
        for row in r0.read_suite(folder, suite)[1]:
            if row["round"] < 0 and not row.get("error") and (
                    row.get("actual") != row["expected"] or row.get("ns", 0) <= 0):
                result["groups"][f'{row["case"]}/{row["n"]}']["warmupErrors"].append("校验不符或缺少计时")
    result.update(paths=dict(paths), diagnostics=matrix.native_metrics(runtime) if native else {}, windows=r15.details(folder))
    return result


def compare(old, new):
    """只对工作量、环境及结果都合格的组合计算增益，禁止把缺测或失败换算成收益。"""
    delta = r0.difference(old, new)
    for case, row in delta.items():
        if row["state"] != "comparable":
            continue
        for result in (old, new):
            group = result["groups"][case]
            if group["warmupErrors"] or any(group["metrics"].get(k, {}).get("count") != group["total"]
                                            for k in ("thermal", "tempTenthsC")):
                delta[case] = dict(state="incompatible", mismatch=["warmupOrThermal"])
                break
        if delta[case]["state"] == "comparable" and case in old["windows"]:
            for metric in ("pssKiB", "javaBytes", "nativeBytes", "alloc", "gcMs", "cpuMs"):
                windows = [r["windows"][case].get(metric) for r in (old, new)]
                if all(windows):
                    changes = {}
                    for q in ("p50", "p95", "p99"):
                        a, b = (w[q] for w in windows)
                        changes[q] = dict(absolute=b - a, **({"reduction": (a - b) / a} if a > 0 else {}))
                    row["window_" + metric] = changes
    return delta


def analyze(root, through=None, source=None):
    """按正向、反向独立复核。只读原始数据，不依赖上次生成的摘要。"""
    info = read(root / "manifest.json")
    check_manifest(info)
    if source is not None:
        require(info == builds(source), "构建与采集不符")
    sequence = matrix.Sequence()
    samples, comparisons = {}, {}
    for key in ORDER:
        version = key[1:]
        folder = root / key[0] / version
        rows = {suite: verify_suite(folder, suite, version, info, sequence) for suite in matrix.SUITES}
        samples[key] = distribution(folder, rows["runtime"])
        samples[key]["boundary"] = {s: read(folder / (s + "-boundary.json")) for s in matrix.SUITES}
        if key in ("0candidate", "1v31"):
            comparisons[key[0]] = compare(samples[key[0] + "v31"], samples[key[0] + "candidate"])
        if through == key:
            break
    return dict(manifest=info, samples=samples, comparisons=comparisons)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--builds", type=Path, help="v31 和 candidate 构建根目录")
    parser.add_argument("--through", choices=ORDER, help="单次只采集指定组，之前的组必须已完成")
    parser.add_argument("--json", type=Path, help="仅写入指定的新报告文件，已有文件不覆盖")
    args = parser.parse_args()
    if args.serial:
        if not args.builds or not args.through:
            parser.error("在线采集须指定 --builds 和 --through")
        run(args.out, args.builds, args.serial, args.through)
    data = analyze(args.out, args.through, args.builds)
    for label, sample in data["samples"].items():
        groups = list(sample["groups"].values())
        print(label, sum(g["passed"] for g in groups), "/", sum(g["total"] for g in groups))
    for label, comparison in data["comparisons"].items():
        print(label, Counter(r["state"] for r in comparison.values()))
    if args.json:
        with args.json.open("x", encoding="utf8") as stream:
            json.dump(data, stream, ensure_ascii=False, indent=2, allow_nan=False)
