"""T11 日志优化专项。对照原始与优化两种关闭路径，按相同分位数计算附加开销。"""
import argparse
import gzip
import hashlib
import json
import time
from pathlib import Path

import r0

MODES = ("oldOff", "oldOn", "fastOn", "fastOff")


def analyze(folder, rounds, rust=False, short_rounds=None):
    """确认样本顺序、读回、资源释放和失败记录。关闭路径单独作退化检查。"""
    result = {}
    pids = set()
    for order in range(2):
        root = folder / str(order)
        path = root / "detail.jsonl"
        data = path.read_bytes() if path.is_file() else gzip.decompress(path.with_suffix(".jsonl.gz").read_bytes())
        env = json.loads((root / "detail-env.json").read_text("utf8"))
        if hashlib.sha256(data).hexdigest() != env["sha256"]:
            raise ValueError("原始记录哈希不符")
        rows = [json.loads(line) for line in data.splitlines()]
        if rows.pop(0)["kind"] != "env":
            raise ValueError("环境缺失")
        if [r["case"] for r in rows if r["kind"] == "fixture"] != ["loop", "mutable-image", "child", "parallel"]:
            raise ValueError("扩展夹具不完整")
        main = [r for r in rows if r["kind"] == "detail" and not r["probe"]]
        seen = {r["pid"] for r in main}
        if len(seen) != 1 or seen & pids:
            raise ValueError("应使用两个独立进程")
        pids.update(seen)
        for r in main:
            if r["engine"] != ("RUST_VM" if rust else "JAVA"):
                raise ValueError("实际引擎与采样配置不符")
            on = r["case"] == "original"
            r["mode"] = ("fast" if r["fast"] else "old") + ("On" if on else "Off")
            n = r["n"]
            if (r["logs"] != (n + 2 if on else 0) or r["live"] or r["committedNs"] <= 0
                    or r["writeErrors"] or r["lost"] or r["alloc"] < 0 or r["gc"] < 0
                    or (r["mode"] == "fastOn" and r["unchanged"] < n)):
                raise ValueError("日志校验失败")
        expected = [(n, i, MODES[(i + (j if order == 0 else 3 - j)) % 4])
                    for n in (50, 1000) for i in range(-2, (short_rounds or rounds) if n == 50 else rounds) for j in range(4)]
        if [(r["n"], r["round"], r["mode"]) for r in main] != expected:
            raise ValueError("采样顺序不完整")
        for n in (50, 1000):
            stats = {}
            for m in MODES:
                samples = [r for r in main if r["round"] >= 0 and r["n"] == n and r["mode"] == m]
                stats[m] = {k: r0.quantiles(r[k] for r in samples)
                            for k in ("committedNs", "returnNs", "readableNs", "alloc", "gc", "drainNs",
                                      "bytesPeak", "queuePeak", "unchanged")}
            delta = {}
            for metric, q in (("committedNs", "p50"), ("committedNs", "p95"), ("alloc", "p50")):
                def additional(prefix):
                    return stats[prefix + "On"][metric][q] - stats[prefix + "Off"][metric][q]
                old, fast = additional("old"), additional("fast")
                noise = 100000 if metric == "committedNs" else 4096
                change = round(100 * (1 - fast / old), 2) if old > noise else None
                off = round(100 * (stats["fastOff"][metric][q] / stats["oldOff"][metric][q] - 1), 2)
                delta[metric + q] = dict(old=old, fast=fast, reductionPct=change, disabledPct=off)
            result[f"{order}/{n}"] = dict(stats=stats, delta=delta)
            print(order, n, delta)
    r0.write_json(folder / "summary.json", result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--rounds", type=int, default=30)
    parser.add_argument("--rust", action="store_true")
    parser.add_argument("--short-rounds", type=int)
    opt = parser.parse_args()
    if opt.rounds < 1 or (opt.short_rounds is not None and opt.short_rounds < opt.rounds):
        parser.error("短链次数不可低于长链，均应为正数")
    if opt.serial:
        r0.SUITES["detail"] = "perf.DetailLogBenchTest"
        for i in range(2):
            time.sleep(3)
            r0.run(argparse.Namespace(serial=opt.serial, suite="detail", rounds=opt.rounds,
                                      seconds=0, short_rounds=opt.short_rounds,
                                      only=("rust" if opt.rust else "fast") + str(i), out=opt.out / str(i)))
    analyze(opt.out, opt.rounds, opt.rust, opt.short_rounds)
