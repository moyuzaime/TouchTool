"""日志可见性及连续写入验证。短跑数据只能用作冒烟。"""
import argparse
from pathlib import Path

import r0


def analyze(root, suite, seconds):
    _, rows = r0.read_suite(root, suite)
    if suite == "visibility":
        if [r["round"] for r in rows] != list(range(-2, 60)):
            raise ValueError("实时刷新样本不全")
        result = r0.quantiles(r["ns"] for r in rows if r["round"] >= 0)
        result["target"] = result["p95"] <= 100_000_000
        return result
    expected = list(range(0, seconds, 60)) + [seconds]
    if expected != [r["targetSec"] for r in rows]:
        raise ValueError("分钟序列异常")
    for r in rows:
        sec = r["targetSec"]
        if (not sec*1000 <= r["elapsedMs"] < sec*1000+5000 or r["runs"] != sec
                or r["pending"] or r["errors"] or r["lost"] or r["records"] != sec * 52 + sec // 10 * 950
                or r["highCount"] > 64 or r["highBytes"] > 262144):
            raise ValueError("时间、队列或读回数不符 " + str(r))
    return dict(full=seconds >= 1800, seconds=seconds, runs=rows[-1]["runs"], records=rows[-1]["records"],
                activeNs=rows[-1]["activeNs"], waitNs=rows[-1]["waitNs"], drainNs=rows[-1]["drainNs"],
                metrics={key:r0.quantiles(r[key] for r in rows)
                         for key in ("highCount", "highBytes", "threads", "pssKiB", "javaBytes", "nativeBytes")})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=("visibility", "logsoak"))
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--seconds", type=int, default=1800)
    args = parser.parse_args()
    if args.serial:
        method = "visibility" if args.suite == "visibility" else "continuous"
        r0.SUITES[args.suite] = "perf.DetailStabilityTest#" + method
        args.rounds, args.only = 1, None
        r0.run(args)
    summary = analyze(args.out, args.suite, args.seconds)
    r0.write_json(args.out / (args.suite + "-summary.json"), summary)
    print(summary)
