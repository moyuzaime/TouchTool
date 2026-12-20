"""R16 固定输入的离线复核。按图和固定输入独立推导基准，不从运行结果生成预期。"""
from collections import Counter
import gzip
import hashlib
import json
from pathlib import Path
import re
import unittest
import zlib


ARCHIVE = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16/baseline"
PREFIX = "INSTRUMENTATION_STATUS: r0="


def trace(events):
    """用与测试端相同的换行编码核对摘要，短序列另做逐事件检查。"""
    return dict(eventCount=len(events), eventCrc32=zlib.crc32("\n".join(events).encode("utf-8")))


def expected():
    """每个场景都包括 Java 和对应的实际候选路径。"""
    result = []
    arithmetic = ["exec/FOR_LOGIC"] + [
        "exec/SET_VARIABLE", "eval/FOR_LOGIC", "exec/SET_VARIABLE",
        "eval/GET_VARIABLE", "eval/GET_VARIABLE", "eval/NUMBER_ADD",
    ] * 300
    for path in ("JAVA", "RUST_COMPUTE"):
        result.append(dict(kind="baseline", case="numeric", path=path, steps=601,
                           writes=600, sum=3 + sum(i + 2 for i in range(1, 301)), **trace(arithmetic)))

    # java.util.Random(16001) 前 8 个 nextInt(1000)，只在条件确实求值时消耗。
    samples = [886, 854, 256, 391, 948, 618, 988, 876]
    for short in (False, True):
        epoch = 1700000000400
        reads = 0
        events = ["loop"]
        for i in range(1, 9):
            events.extend(("if", "FOR_LOGIC", "first"))
            passed = False
            if not short or i > 2:
                time = epoch + reads * 1000
                draw = samples[reads]
                events.extend((f"draw/{draw}", f"time/{time}", "second"))
                passed = i > 2 and draw > time % 1000
                reads += 1
            events.extend(("BOOLEAN_AND", "yes" if passed else "no"))
        for path in ("JAVA", "RUST_FRAMES"):
            result.append(dict(kind="baseline", case="seeded", path=path, steps=17, shortCircuit=short,
                               seed=16001, epoch=epoch, reads=reads, events=events, **trace(events)))

    events = ["start", "returned", "peer-start", "peer-returned", "isolated"]
    for collection in ("map", "list"):
        for write in (False, True):
            for path in ("JAVA", "JAVA_FALLBACK" if write else "RUST_FRAMES"):
                result.append(dict(kind="baseline", case="overlap", path=path, collection=collection,
                                   steps=5 if write else 4, childWrite=write, roots=2, aliases=4,
                                   events=events, **trace(events)))

    for mode, path in (("original", "JAVA"), ("candidate", "JAVA_FALLBACK"), ("reopened", "JAVA")):
        result.append({"kind": "baseline", "case": "legacy", "pass": mode, "path": path,
                       "steps": 3, "pins": 29, "rejected": "OPEN_APP" if mode == "candidate" else "",
                       "requests": ["start", "open", "wait-20000", "toast"]})
    return result


def verify(data):
    """一次完整运行必须恰好包含四项测试和 17 条不重复的结果。"""
    text = data.decode("utf-8-sig")
    statuses = re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", text, re.M)
    if (not text or text.strip().splitlines()[-1] != "INSTRUMENTATION_CODE: -1"
            or text.count("OK (4 tests)") != 1 or Counter(statuses) != {"1": 4, "0": 4, "2": 17}):
        raise ValueError("测试未完成、存在跳过或计数不符")
    pending = expected()
    batches = None
    for line in text.splitlines():
        if not line.startswith(PREFIX):
            continue
        row = json.loads(line[len(PREFIX):])
        if row.get("case") == "numeric":
            lengths = row.pop("batches", None)
            if row.get("path") == "RUST_COMPUTE":
                if (not isinstance(lengths, list) or not 1 < len(lengths) < 300
                        or not all(type(n) is int and n > 0 for n in lengths) or sum(lengths) != 601):
                    raise ValueError("跨批步数错误")
                batches = lengths
            elif lengths != []:
                raise ValueError("Java 不能标记原生批次")
        if row not in pending:
            raise ValueError("事件顺序、结果或路径错误，或有重复样本 " + str(row.get("case")))
        pending.remove(row)
    if pending:
        raise ValueError("缺少样本")
    return batches


class BaselineTest(unittest.TestCase):
    def test_device_evidence(self):
        """核对完整归档、每一条状态记录及两份安装包来源。"""
        manifest = json.loads((ARCHIVE / "manifest.json").read_bytes())
        self.assertEqual(manifest["model"], "23113RKC6C")
        self.assertEqual(set(manifest["sha256"]), {"top.bogey.touch_tool.r0", "top.bogey.touch_tool.r0.test"})
        for sha in manifest["sha256"].values():
            self.assertRegex(sha, "^[0-9a-f]{64}$")
        data = gzip.decompress((ARCHIVE / "baseline.log.gz").read_bytes())
        self.assertEqual(hashlib.sha256(data).hexdigest(), "b8b049b9f1074e58c403cf87f66f0049220254b277cebe19498e4148044be295")
        self.assertEqual([512, 89], verify(data))

    def test_repeat(self):
        """复用第一轮已独立推导的七组样本，核对同包重跑的全部事件、步数和路径。"""
        before = gzip.decompress((ARCHIVE.parent / "replay/replay.log.gz").read_bytes())
        repeat = gzip.decompress((ARCHIVE / "replay.log.gz").read_bytes())
        self.assertEqual(hashlib.sha256(repeat).hexdigest(), "ee393e7205834901357f62d289bf9ce6c3093f8a7c26d71e443ccb6bff18fcba")
        text = repeat.decode("utf-8-sig")
        self.assertEqual(text.strip().splitlines()[-1], "INSTRUMENTATION_CODE: -1")
        self.assertEqual(text.count("OK (7 tests)"), 1)
        self.assertEqual(re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", text, re.M), ["1", "2", "2", "2", "0"] * 7)
        original = [json.loads(line[len(PREFIX):]) for line in before.decode("utf-8").splitlines() if line.startswith(PREFIX)]
        actual = [json.loads(line[len(PREFIX):]) for line in text.splitlines() if line.startswith(PREFIX)]
        self.assertEqual(21, len(actual))
        self.assertEqual(original, actual)

    def test_invalid_replay(self):
        """拒绝重复、缺失、次数不符、步数不符及提前退出。"""
        data = gzip.decompress((ARCHIVE / "baseline.log.gz").read_bytes())
        first = next(line for line in data.splitlines(keepends=True) if line.startswith(PREFIX.encode()))
        for damaged in (data + data, data.replace(first, b"", 1), data.replace(first, first + first, 1),
                        data.replace(b'"writes":600', b'"writes":599', 1),
                        data.replace(b'"steps":601', b'"steps":600', 1),
                        data.replace(b'INSTRUMENTATION_STATUS_CODE: 0', b'INSTRUMENTATION_STATUS_CODE: -2', 1)):
            with self.assertRaises(ValueError):
                verify(damaged)


if __name__ == "__main__":
    unittest.main()
