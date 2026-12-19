"""P13 发布复核。重读真机原始数据，校验同一构建、历史对照、标注误差和全矩阵覆盖。"""
import hashlib
import json
import re
from pathlib import Path

from vision import DIR, report, verify
from vision_grid import run
from vision_review import read_json, review

BASE = Path(__file__).resolve().parents[2] / "docs/reports/vision"
SUITES = ("generated", "corpus", "holdout", "icons", "patterns", "repeat100", "perfect",
          "perfectBalanced", "matrix", "bench", "full", "threads", "cards", "batch",
          "matrixAll", "main", "virtual", "release")


def device_tests():
    """只认逐项成功的原始 instrumentation 输出，拒绝忽略和假设跳过。"""
    results = {}
    for group, count in (("core", 31), ("click", 1), ("overlay", 6)):
        raw = (DIR / ("p13" + group + ".log")).read_bytes()
        text = raw.decode("utf-16" if raw.startswith(b"\xff\xfe") else "utf-8")
        status = re.findall(r"INSTRUMENTATION_STATUS_CODE: (-?[0-9]+)", text)
        names = re.findall(r"INSTRUMENTATION_STATUS: test=([^\r\n]+)", text)
        if (status != ["1", "0"] * count or len(names) != 2*count or names[::2] != names[1::2]
                or len(set(names)) != count or f"OK ({count} test" not in text):
            raise ValueError("实操测试失败或缺项 " + group)
        results[group] = dict(names=names[::2], rawSha256=hashlib.sha256(raw).hexdigest())
    return results


def check_accuracy(added, summaries):
    """精确档不允许新增错误。按各组查询数分别限制均衡档的新增误检和漏检。"""
    for suite, modes in added.items():
        n = summaries[suite]["samples"]
        for kind in ("fp", "fn"):
            if modes["standard"][kind] or modes["balanced"][kind]*1000 > n:
                raise ValueError(f"新增错误超限 {suite} {kind}")
    for suite in ("main", "virtual"):
        timing = summaries[suite]["timing"]
        if len(timing) != 1 or not timing[0]["n"] == timing[0]["hits"] == timing[0]["controlHits"] == 300:
            raise ValueError("取帧命中不完整 " + suite)


def verify_all():
    """每次从原始文件重建报告。任一前置检查失败时不留下本轮通过标志。"""
    target = DIR / "final-checks.json"
    target.unlink(missing_ok=True)
    tests = device_tests()
    baseline = dict(P0=("generated", "corpus", "bench", "full"), P11=("main", "virtual"),
                    P12=("generated", "corpus", "cards"),
                    P13=tuple(name for name in SUITES if name not in ("release", "virtual")))
    summaries = {name: report(name) for name in SUITES}
    for stage, suites in baseline.items():
        for name in suites:
            verify(summaries[name], read_json(BASE / stage / (name + "-summary.json")))
    records = review(("release",))
    check_accuracy(records["added"], summaries)
    run()
    grid = read_json(DIR / "grid-summary.json")
    builds = {(e[2], e[9]) for data in summaries.values() for e in data["env"]}
    builds.update((s["model"], s["build"]) for s in grid["shards"])
    for name, item in records["endurance"].items():
        if not item["complete"] or item["missingPolls"]:
            raise ValueError("长测缺少完整记录 " + name)
        record = read_json(DIR / "endurance" / (name + ".json"))
        builds.add((record["model"], item["build"].removeprefix("versionName=")))
    if len(builds) != 1 or grid["combinations"] != 460800 or grid["batches"] != 921600:
        raise ValueError("构建、设备或覆盖不符")
    model, build = builds.pop()
    checks = dict(model=model, build=build, comparisons=baseline, device=tests,
                  suites={k: v["rawSha256"] for k, v in summaries.items()},
                  grid=hashlib.sha256((DIR/"grid-summary.json").read_bytes()).hexdigest(),
                  endurance={name: read_json(DIR / "endurance" / (name+".json"))["rawSha256"]
                             for name in records["endurance"]})
    target.write_bytes(json.dumps(checks, indent=2).encode())


if __name__ == "__main__":
    verify_all()
