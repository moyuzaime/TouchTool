"""脱机复核 R16 固定值样本。事件期望按输入和任务连线独立推导。"""
import gzip
import hashlib
import json
from pathlib import Path
import re
import unittest


ARCHIVE = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16/replay"
PREFIX = "INSTRUMENTATION_STATUS: r0="


def expected():
    """按 Java 约定先记入栈，按需求值，返回时以当下步号记出栈。"""
    start = ["0/MANUAL_START/1", "0/MANUAL_START/-1"]
    cases = {}
    for name, values in [("filter", [-1, 2, 1, 3, 2]), ("filter-empty", [])]:
        result, events = [], start + ["1/LIST_FOREACH/1", "1/GET_VARIABLE/0"]
        step = 1
        for value in values:
            step += 1
            events += [f"{step}/{op}" for op in ("IF_LOGIC/1", "LIST_FOREACH/0", "NUMBER_GREATER/0", "IF_LOGIC/-1")]
            if value > 1:
                step += 1
                result.append(value)
                events += [f"{step}/{op}" for op in ("LIST_ADD/1", "GET_VARIABLE/0", "LIST_FOREACH/0", "LIST_ADD/-1")]
        events.append(f"{step}/LIST_FOREACH/-1")
        cases[name] = ("JAVA_FALLBACK", step, str(result), events)
    cases["text-json"] = ("JAVA_FALLBACK", 1, "色红🚀!", start + [
        "1/SET_VARIABLE/1", "1/PARSE_JSON/0", "1/MAP_GET/0", "1/STRING_SUBSTRING/0",
        "1/STRING_APPEND/0", "1/SET_VARIABLE/-1"])
    for kind, writer, before, after in (("map", "MAP_SET", "k=7", "k=9"), ("list", "LIST_ADD", "[7]", "[7, 9]")):
        for write in (False, True):
            events = start + ["1/EXECUTE_TASK/1", "1/GET_VARIABLE/0", "1/GET_VARIABLE/0",
                              "2/CUSTOM_START/1", "2/CUSTOM_START/-1"]
            if write:
                events += [f"3/{writer}/1", "3/CUSTOM_START/0", f"3/{writer}/-1"]
            end = 4 if write else 3
            events += [f"{end}/{op}" for op in ("CUSTOM_END/1", "CUSTOM_START/0", "CUSTOM_START/0",
                                                 "CUSTOM_END/-1", "EXECUTE_TASK/-1")]
            events += [f"{end + 1}/DELAY/1", f"{end + 1}/DELAY/-1"]
            cases[kind + ("-child-write" if write else "-child-return")] = (
                "JAVA_FALLBACK" if write else "RUST_FRAMES", end + 1, after if write else before, events)
    return cases


class EngineReplayTest(unittest.TestCase):
    def test_archive(self):
        """检查完整运行状态、归档来源与七组基准，禁止漏测或重复行。"""
        manifest = json.loads((ARCHIVE / "manifest.json").read_bytes())
        self.assertEqual(manifest["model"], "23113RKC6C")
        self.assertEqual(set(manifest["sha256"]), {"top.bogey.touch_tool.r0", "top.bogey.touch_tool.r0.test"})
        for sha in manifest["sha256"].values():
            self.assertRegex(sha, "^[0-9a-f]{64}$")
        raw = gzip.decompress((ARCHIVE / "replay.log.gz").read_bytes())
        self.assertEqual(hashlib.sha256(raw).hexdigest(), "d722785a21bbcd4ad9e3d89c3a9313fe0e1b323ac7fc14b9eb7bd3247a8ef512")
        text = raw.decode("utf-8")
        self.assertEqual(text.strip().splitlines()[-1], "INSTRUMENTATION_CODE: -1")
        self.assertEqual(text.count("OK (7 tests)"), 1)
        self.assertEqual(re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", text, re.M), ["1", "2", "2", "2", "0"] * 7)
        pending = {}
        for case, (candidate, steps, result, events) in expected().items():
            for mode in ("java", "reload", "candidate"):
                pending[case, mode] = dict(kind="replay", case=case, **{"pass": mode},
                                           path=candidate if mode == "candidate" else "JAVA",
                                           steps=steps, events=events, result=result)
        for line in text.splitlines():
            if line.startswith(PREFIX):
                row = json.loads(line[len(PREFIX):])
                self.assertEqual(row, pending.pop((row["case"], row["pass"])))
        self.assertFalse(pending)


if __name__ == "__main__":
    unittest.main()
