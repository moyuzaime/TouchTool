"""日志可见性及连续写入验证。短跑数据只能用作冒烟。"""
import argparse
from pathlib import Path

import r0
from r22_pressure import load_install, verify_install


def analyze(root, suite, seconds, install=None):
    """先拒绝残缺与混合采样，再计算最近秩分位数。"""
    data = r0.read_suite(root, suite)
    if not data or (root is not None and (root / (suite + ".partial")).exists()):
        raise ValueError("采样缺失或中断")
    env, rows = data
    verify_install(env, install)
    if suite == "visibility":
        if (len(rows) != 62 or any(r.get("case") != "visible" or type(r.get("round")) is not int
                                  or r["round"] != i or type(r.get("ns")) is not int or r["ns"] <= 0
                                  for i, r in enumerate(rows, -2))):
            raise ValueError("实时刷新样本不全或耗时无效")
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
    parser.add_argument("--manifest", type=Path, help="核对其他 R22 套件共用的 K70 安装清单")
    args = parser.parse_args()
    install = load_install(args.manifest) if args.manifest else None
    if args.serial:
        method = "visibility" if args.suite == "visibility" else "continuous"
        r0.SUITES[args.suite] = "perf.DetailStabilityTest#" + method
        args.rounds, args.only = 1, None
        if install and args.serial != install["serial"]:
            parser.error("设备与安装清单不符")
        with r0.device_guard(args.serial):
            args.apk = install["sha256"] if install else r0.installed_apks(args.serial)
            r0.run(args)
    summary = analyze(args.out, args.suite, args.seconds, install)
    r0.write_json(args.out / (args.suite + "-summary.json"), summary)
    print(summary)
