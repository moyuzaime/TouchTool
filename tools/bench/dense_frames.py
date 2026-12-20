"""对照同包密集平移的原始测试日志，检查有效帧后按规模统计。"""
import argparse
import gzip
import json
from pathlib import Path

import r15


def analyze(path):
    """不把缺少某一档样本或低刷新率的组归为 120 Hz 通过。"""
    data = path.read_bytes()
    if path.suffix == ".gz":
        data = gzip.decompress(data)
    lines = data.decode("utf-8-sig").splitlines()
    if "OK (1 test)" not in lines or "INSTRUMENTATION_CODE: -1" not in lines:
        raise ValueError("测试未完成")
    env, *rows = [json.loads(line.split("=", 1)[1]) for line in lines
                  if line.startswith("INSTRUMENTATION_STATUS: r0=")]
    if env["kind"] != "env" or env["group"] != "C" or not 119 <= env["refreshHz"] <= 121:
        raise ValueError("需要 120 Hz 的 C 组")
    sizes = (1000, 5000, 10000)
    if [(r["n"], r["round"]) for r in rows] != [(n, i) for n in sizes for i in range(-1, 10)]:
        raise ValueError("规模或轮次不完整")
    mode = rows[0]["coverage"]
    for r in rows:
        if (mode not in ("R7i", "R7j", "R7m", "R7n") or r["coverage"] != mode or r["case"] != "T10"
                or r["group"] != "C" or not r["canvas"] or r["rustEnabled"] or r.get("error")
                or r["actual"] != r["expected"] or r["ns"] <= 0):
            raise ValueError("测试路径或工作量异常")
        if mode == "R7m" and (not r.get("focusLayer") or not r.get("focusAnimation")
                               or not 0 < r["focusPixels"] <= 1024 * 1024):
            raise ValueError("聚焦卡片图层没有激活")
        if mode == "R7n" and (r.get("maskFrames", 0) < 1 or r.get("linksTested", 0) < 1
                               or not 0 <= r["linksSkipped"] <= r["linksTested"]):
            raise ValueError("平移遮挡统计无效")
        for motion in r15.MOTIONS:
            if (len(r[motion+"FramesNs"]) != 12 or
                    any(not 119 <= r[motion+k+"Hz"] <= 121 for k in ("Start", "End"))):
                raise ValueError(f"{motion} 刷新率或帧数异常 {r['n']} 第{r['round']}轮")
    return dict(env=env, mode=mode, groups={
        str(n): r15.frames([r for r in rows if r["n"] == n and r["round"] >= 0], env["refreshHz"])
        for n in sizes})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    print(json.dumps([analyze(p) for p in parser.parse_args().logs], indent=2))
