"""从同一 K70 隔离包归档复核模式切换、公式结果、整任务及局部成本。"""
import gzip
import json
import math
import statistics
import sys
from pathlib import Path

from r16_freeze import manifest, parse, require


def methods(data, group, counts):
    tests = parse(data, len(counts), sum(counts.values()))
    prefix = "top.bogey.touch_tool." + group + "#"
    require({prefix + name: n for name, n in counts.items()} ==
            {key: len(rows) for key, rows in tests.items()}, "用例或采集行不符")
    return {key[len(prefix):]: rows for key, rows in tests.items()}


def rounding(data):
    cases = methods(data, "runtime.engine.RoundingModeDeviceTest",
                    {"modeChangesInvalidateSameTask": 11, "linkedModeEvaluatesBeforeWriteOnJava": 2})

    def mode(i, path, hit=False, evaluations=1):
        return dict(kind="roundMode", index=i, path=path, value=(-2, -1, -2)[i],
                    hit=hit, evaluations=evaluations)

    expected = [mode(i, "JAVA") for i in range(3)]
    expected += [mode(i, "RUST_COMPUTE", hit) for i in (0, 1, 2, 0) for hit in (False, True)]
    require(cases["modeChangesInvalidateSameTask"] == expected, "同任务取整模式或冷热命中错误")
    require(cases["linkedModeEvaluatesBeforeWriteOnJava"] ==
            [mode(1, path, evaluations=2) for path in ("JAVA", "JAVA_FALLBACK")], "动态模式求值错误")


def costs(rows, expected):
    groups = {}
    for row, spec in zip(rows, expected, strict=True):
        elapsed, alloc = row.pop("elapsedNs"), row.pop("alloc")
        require(row == spec and all(type(v) is int and v > 0 for v in (elapsed, alloc)), "采样顺序、数值或成本错误")
        label = row.get("path", str(row.get("reuse")))
        groups.setdefault(label, []).append((elapsed, alloc))
    result = {}
    for key, values in groups.items():
        ns, allocated = zip(*values)
        result[key] = dict(n=len(ns), medianMs=statistics.median(ns) / 1e6,
                           p95Ms=sorted(ns)[math.ceil(.95 * len(ns)) - 1] / 1e6,
                           medianBytes=statistics.median(allocated))
    return result


def expression(data):
    cases = methods(data, "bean.action.number.ExpressionModeDeviceTest",
                    {"bindingAndInvalidation": 0, "parseCost": 4, "taskAndVariableChanges": 8, "completeCost": 20})
    paths = ["JAVA", "RUST_FRAMES"]
    require(cases["taskAndVariableChanges"] ==
            [dict(kind="expTask", path=p, invalid=x == 0, steps=7, result=x)
             for x in (5, -1, 0, 5) for p in paths], "公式切换、错误或重入结果不一致")
    return {"parse": costs(cases["parseCost"],
                           [dict(kind="expParse", block=i, reuse=i in (1, 2), count=10000, result=249975000)
                            for i in range(4)]),
            "task": costs(cases["completeCost"],
                          [dict(kind="expComplete", block=i, path=paths[int(i % 2 == j)],
                                steps=1001, result=math.sqrt(250016)) for i in range(10) for j in range(2)])}


def verify(folder):
    manifest((folder / "manifest.json").read_bytes())
    rounding(gzip.decompress((folder / "round.log.gz").read_bytes()))
    return expression(gzip.decompress((folder / "expression.log.gz").read_bytes()))


if __name__ == "__main__":
    print(json.dumps(verify(Path(sys.argv[1])), ensure_ascii=False, indent=2))
