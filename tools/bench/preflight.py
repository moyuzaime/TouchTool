"""核验 R16 编译预检、协议与 A6 运行中变更的设备原始输出。"""
import argparse
import json
from pathlib import Path

from engine_report import require
from frame_plan import read_run


PHASES = dict(unchanged=[1, 2], edit=[1, 5], undo=[1, 2], redo=[1, 5],
              secondEntry=[8], sameEntry=[8], afterTrim=[1, 5], disabled=[1, 5])
CASES = {f"{case}/{switch}" for case in ("missingEntry", "otherEntry", "danglingFrame", "wrongDirection", "depth65")
         for switch in ("true", "false")} | {"danglingChain", "unsupportedAction"}


def verify(rows):
    """不沿用设备自身填报的预期值，独立核对八次启动和十二项拒绝。"""
    def single(kind):
        selected = [r for r in rows if r.get("kind") == kind]
        require(len(selected) == 1 and not selected[0].get("error"), kind + " 缺失、重复或失败")
        return selected[0]

    wire = single("r16Wire")
    require(wire["frame"] == 382 and wire["payload"] == 366 and wire["resources"] == 1
            and wire["faults"] == 757 and wire["handlesBefore"] == wire["handlesAfter"] >= 0, "协议或资源计数异常")
    failures = single("r16Preflight")["cases"]
    require(len(failures) == len(CASES) and {case["case"] for case in failures} == CASES, "拒绝场景缺失或重复")
    for case in failures:
        require(case["path"] == "JAVA_FALLBACK" and case["expected"] and case["expected"] in case["reason"]
                and case["callbacks"] == 0 and case["handles"] >= 0, "拒绝路径异常 " + case["case"])
    run = single("r16A6")
    require(run["oldPath"] == "RUST_FRAMES" and run["oldExpected"] == run["oldActual"] == [1, 2]
            and run["oldCallbacks"] == 1 and run["oldBytes"] > 0 and run["leasedAfter"] == 0
            and run["handlesBefore"] == run["handlesAfter"] >= 0, "旧实例执行或资源释放异常")
    events = run["events"]
    require([r["phase"] for r in events] == list(PHASES), "编辑、撤销与重新启动顺序异常")
    for r in events:
        phase = r["phase"]
        native = phase != "disabled"
        hit = phase in {"unchanged", "sameEntry"}
        require(r["path"] == ("RUST_FRAMES" if native else "JAVA")
                and r["expected"] == r["actual"] == PHASES[phase], "执行轨迹异常 " + phase)
        require(r["hits"] == int(hit) and r["compiles"] == int(native and not hit)
                and 0 <= r["cachedBytes"] <= 16 * 1024**2 and (r["cachedBytes"] > 0) == native
                and r["leasedBytes"] == (0 if phase == "unchanged" else run["oldBytes"]), "缓存与租约异常 " + phase)
    return dict(wire=wire, rejected=len(failures), a6=run)


def analyze(paths):
    """允许独立进程分开运行，禁止重复采集混合挑选。"""
    runs = [read_run(path) for path in paths]
    return dict(tests=[n for n, _ in runs], **verify([r for _, rows in runs for r in rows]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="+", type=Path)
    print(json.dumps(analyze(parser.parse_args().logs), indent=2))
