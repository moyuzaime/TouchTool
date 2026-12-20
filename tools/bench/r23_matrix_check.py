"""R23 只读复核。重算五组及可选新旧候选正反序，不使用 matrix.json 等派生数据。"""
import argparse
from collections import Counter
from datetime import datetime
import json
from pathlib import Path
import re

from r15_summary import CASES, PAIRS
import r23_pair as pair
from r23_pair import DEVICE, PACKAGES, REFERENCE, matrix, r0, r15, read, require

STEPS = tuple(str(i) + g for i, order in enumerate(matrix.ORDER) for g in order)
HISTORY = REFERENCE / "matrix"


def metadata(root, legacy, builds=None, frozen=None):
    """区分回放历史与实测，A/B 永远核对原冻结包，当前候选另核对冻结或构建。"""
    info = read(root / "manifest.json")
    old = read(HISTORY / "manifest.json")
    require(info["serial"] == DEVICE[0] and info["order"] == list(matrix.ORDER) and info["rounds"] == 10
            and set(info["apk"]) == {"A", "B", "candidate"}
            and all(info["apk"][g] == old["apk"][g] for g in "AB"), "矩阵设备、顺序或历史包不符")
    if legacy:
        require(root.resolve() == HISTORY.resolve() and info == old and not (builds or frozen), "旧版仅回放原归档")
        return info
    require(builds or frozen, "需要 --builds 或归档 --frozen 核对候选")
    freeze = read(frozen if frozen else builds / "candidate/frozen.json")
    require(re.fullmatch("[0-9a-f]{40}", freeze["commit"])
            and info["apk"]["candidate"] == [freeze["sha256"][name] for name in PACKAGES.values()]
            and all(re.fullmatch("[0-9a-f]{64}", value) for value in info["apk"]["candidate"])
            and info["apk"]["candidate"][0] not in {v[0] for v in old["apk"].values()}, "候选冻结不符")
    if builds:
        require(info["apk"] == matrix.packages(builds)[1] and freeze == read(builds / "candidate/frozen.json"),
                "本地构建与采集哈希不一致")
    return info


def boundary(path):
    """读取每个策略的瞬时频率，缺测保留为空，不能推断单个动作的频率。"""
    source = read(path)
    require(source["serial"] == DEVICE[0] and isinstance(source["battery"], list)
            and source["battery"], "设备或电池边界缺失 " + str(path))
    lines = source["frequency"].splitlines()
    require(lines and len(lines) % 2 == 0, "频率格式错误")
    values = {}
    for name, text in zip(lines[::2], lines[1::2]):
        prefix = "/sys/devices/system/cpu/cpufreq/"
        key = name.removeprefix(prefix).removesuffix("/scaling_cur_freq")
        require(name == prefix + key + "/scaling_cur_freq" and re.fullmatch(r"policy[0-9]+", key)
                and key not in values and (text == "missing" or text.isdigit() and int(text) > 0),
                "策略重复或频率错误 " + str(path))
        values[key] = None if text == "missing" else int(text)
    return dict(time=source["time"], battery=source["battery"], kHz=values)


def interval(bounds, key, result, previous):
    """主机采集时间只保留整秒。边界可有微秒，按同精度比较。"""
    result["boundary"] = {k: boundary(bounds / f"{key}-{k}.json") for k in ("start", "end")}
    start, end = (datetime.fromisoformat(p["time"]) for p in result["boundary"].values())
    require((not previous or previous <= start) and start <= end
            and start.replace(microsecond=0) <= datetime.fromisoformat(result["env"]["runtime"]["started"])
            and end >= datetime.fromisoformat(result["env"]["blueprint"]["finished"]), "边界顺序不符 " + key)
    return end


def collect(root, info, bounds, through=None):
    """独立核对每个进程、实际路径及原始回执，保留全部失败与温差。"""
    sequence = matrix.Sequence()
    samples, comparisons = {}, {}
    previous = None
    for key in STEPS:
        batch, group = key
        folder = root / batch / group
        suites = {}
        for suite in matrix.SUITES:
            rows = sequence.accept(folder, group, suite, info)
            env = pair.validate_source(folder, suite, rows)
            require(env["flags"] == pair.flags(suite, group) and env["model"] == DEVICE[1]
                    and env["fixture"] == "R0.1", "套件参数不符 " + key)
            if group in "AB":
                require(all(not r.get("group") and not r.get("rustEnabled") and not r.get("nativeRuns")
                            for r in rows), "历史包不应调度原生引擎")
            if bounds is not None:
                pair.receipt(folder / (suite + ".log"), suite, len(rows) + 1)
            suites[suite] = rows
        result = pair.distribution(folder, suites["runtime"], native=group in "CDE")
        samples[key] = result
        if bounds is not None:
            previous = interval(bounds, key, result, previous)
        for label in PAIRS:
            a, b = (batch + g for g in label.split("-"))
            if a in samples and b in samples and batch + label not in comparisons:
                comparisons[batch + label] = pair.compare(samples[a], samples[b])
        if key == through:
            break
    return dict(manifest=info, samples=samples, comparisons=comparisons)


def isolate(matrix_data, paired):
    """相同候选、设备与显示环境，不可将矩阵 E 拿来冒充配对，也不能交叠采集。"""
    require(matrix.hashes(matrix_data["manifest"], "E") == paired["manifest"]["apk"]["candidate"],
            "配对与矩阵候选不一致")
    hashes, sessions, pins = set(), [], None
    for data in (matrix_data, paired):
        for sample in data["samples"].values():
            for env in sample["env"].values():
                current = {k: env[k] for k in r15.PINS}
                require(pins is None or current == pins, "配对环境与矩阵不符")
                pins = current
                require(env["sha256"] not in hashes, "跨实验样本重复")
                hashes.add(env["sha256"])
                sessions.append(tuple(datetime.fromisoformat(env[k]) for k in ("started", "finished")))
    sessions.sort()
    require(all(a[1] <= b[0] for a, b in zip(sessions, sessions[1:])), "跨实验采集重叠")


def repeated(comparisons, labels):
    """列出两方向都可比且同一项两次退化超过 5% 的记录，不自动据此修改启用状态。"""
    keys = {"ns": ("p50", "p95"), "toStackNs": ("p50", "p95"), "delta_alloc": ("p50",),
            "interactiveNs": ("p50",), "fillNs": ("p50",), "window_pssKiB": ("p50",),
            "panFramesNs": ("p95",), "zoomFramesNs": ("p95",), "dragFramesNs": ("p95",)}
    output = []
    for label in labels:
        if not all(i + label in comparisons for i in ("0", "1")):
            continue
        for case in CASES:
            rows = [comparisons[i + label][case] for i in ("0", "1")]
            if any(r["state"] != "comparable" for r in rows):
                continue
            for metric, qs in keys.items():
                for q in qs:
                    reductions = [r.get(metric, {}).get(q, {}).get("reduction") for r in rows]
                    if all(v is not None and v < -0.05 for v in reductions):
                        output.append(dict(pair=label or "v31-candidate", case=case, metric=metric, quantile=q,
                                           increased=[-v for v in reductions]))
    return output


def summarize(data, labels):
    """温差与热状态不可比项逐一列出，结果故障仍按原分类保留。"""
    comparisons = data["comparisons"]
    data["states"] = Counter(r["state"] for group in comparisons.values() for r in group.values())
    data["excluded"] = [dict(pair=key, case=case, state=row["state"], mismatch=row.get("mismatch", []))
                        for key, results in comparisons.items() for case, row in results.items()
                        if row["state"] != "comparable"]
    data["repeatedOver5Pct"] = repeated(comparisons, labels)
    for key, sample in data["samples"].items():
        groups = sample["groups"].values()
        print(key, sum(r["passed"] for r in groups), "/", sum(r["total"] for r in groups),
              "warmups", sum(r["warmups"] for r in groups))
    print(dict(data["states"]), "repeatedOver5Pct", len(data["repeatedOver5Pct"]))


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    target = cli.add_mutually_exclusive_group(required=True)
    target.add_argument("--legacy", action="store_true", help="仅读 V3.1 历史归档，不能作当前实测")
    target.add_argument("--out", type=Path, help="当前五组原始目录")
    cli.add_argument("--boundaries", type=Path, help="每组的 start/end JSON，默认在同级 目录名-env")
    cli.add_argument("--through", choices=STEPS)
    cli.add_argument("--builds", type=Path)
    cli.add_argument("--frozen", type=Path, help="归档候选 frozen.json")
    cli.add_argument("--pair", type=Path, help="同时交叉验证完整新旧候选对照目录")
    cli.add_argument("--json", type=Path, help="写入新文件，不能覆盖已有报告")
    args = cli.parse_args()
    root = HISTORY if args.legacy else args.out
    if args.legacy and (args.boundaries or args.pair):
        cli.error("历史模式不能混入本次采集")
    if args.pair and args.through:
        cli.error("跨实验核验须覆盖完整矩阵")
    bounds = None if args.legacy else args.boundaries or root.with_name(root.name + "-env")
    result = collect(root, metadata(root, args.legacy, args.builds, args.frozen), bounds, args.through)
    result["legacy"] = args.legacy
    summarize(result, PAIRS)
    if args.pair:
        paired = pair.analyze(args.pair, source=args.builds)
        isolate(result, paired)
        if args.frozen:
            require(read(args.frozen)["commit"] == paired["manifest"]["revisions"]["candidate"],
                    "归档配对与候选版本不符")
        summarize(paired, ("",))
        result["pair"] = paired
    if args.json:
        with args.json.open("x", encoding="utf8") as out:
            json.dump(result, out, ensure_ascii=False, allow_nan=False)
