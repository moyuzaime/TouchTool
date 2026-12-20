"""离线核对隔离包的逐分支因果事件，仅接受完整的 EngineCausalDeviceTest 记录。"""
import argparse
import gzip
import json
from pathlib import Path


PREFIX = "INSTRUMENTATION_STATUS: r0="


def expected():
    """依据固定图手工推导动作槽位、求值顺序和因果边，不以两次结果相同替代正确性。"""
    rows = {}

    def add(case, path, lane, progress, events, writes=None, **evidence):
        seq = [f"{i}/{event}" for i, event in enumerate(events, 1)]
        rows[case, path, lane] = dict(kind="causal", case=case, lane=lane, path=path,
                                      progress=progress, events=seq, writes=writes or [], evidence=evidence)

    start = ["0/start/0"]
    manual = start + ["0/enter/0", "0/exit/0"]

    def delay(step, slot, ms):
        return [f"{step}/{op}" for op in (
            f"step/{slot}", f"enter/{slot}", f"wait/{ms}", f"reply/{ms}", f"exit/{slot}")]

    writes = ["0=1", "1=4", "0=2", "1=6", "0=3", "1=9"]
    compute = start + ["1/step/1"]
    for step in (2, 4, 6):
        compute.extend(f"{step}/{op}" for op in ("step/2", "eval/1", "write/0"))
        compute.extend(f"{step + 1}/{op}" for op in ("step/3", "eval/5", "eval/4", "eval/6", "write/1"))
    debug = manual + [e for i in (1, 2, 3) for e in delay(i, i, 0)]
    parent = manual + ["1/step/1", "1/enter/1", "1/fork/1", "1/fork/2",
                       "1/exit/1", "1/join/2"] + delay(2, 4, 3)
    for native in (False, True):
        add("compute", "RUST_COMPUTE" if native else "JAVA", 0, 7, compute, writes, received=writes.copy())
        for case in ("debug", "observer"):
            add(case, "RUST_VM" if native else "JAVA", 0, 3, debug, pauses=[True, False],
                steps=[1, 2, 3], delivered=8, rejected=8 if case == "observer" else 0, roots=4, lost=0)
        path = "RUST_FRAMES" if native else "JAVA"
        add("parallel", path, 0, 2, parent, exits=[2, 1] if native else [1, 2], branches=2, roots=3, lost=0)
        for lane in (1, 2):
            add("parallel", path, lane, 1, delay(1, lane + 1, lane))
    return rows


def unique(pairs):
    """拒绝重复 JSON 字段，避免后值掩盖前一条故障证据。"""
    values = dict(pairs)
    if len(values) != len(pairs):
        raise ValueError("样本字段重复")
    return values


def verify(text):
    """按组、路径和分支定位首个差异。允许独立分支的归档顺序变化，拒绝部分运行。"""
    if not text.rstrip().endswith("INSTRUMENTATION_CODE: -1") or text.count("OK (3 tests)") != 1:
        raise ValueError("缺少完整测试结束标志")
    pending = expected()
    count, events = len(pending), 0
    pending_status = False
    group = None
    completed = set()
    for line in text.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            code = line.split(":", 1)[1].strip()
            if code == "1" and group is None:
                group = []
            elif code == "2" and pending_status:
                pending_status = False
            elif code == "0" and group and not pending_status:
                kind = group[0]
                if kind in completed or group != [kind] * {"compute": 2, "debug": 4, "parallel": 6}[kind]:
                    raise ValueError("分组或样本数量错误")
                completed.add(kind)
                group = None
            else:
                raise ValueError("测试被跳过、失败或运行状态不完整")
            continue
        if not line.startswith(PREFIX):
            continue
        if group is None or pending_status:
            raise ValueError("样本与运行状态不匹配")
        row = json.loads(line[len(PREFIX):], object_pairs_hook=unique)
        if not isinstance(row, dict):
            raise ValueError("样本结构错误")
        key = row.get("case"), row.get("path"), row.get("lane")
        if not isinstance(key[0], str) or not isinstance(key[1], str) or type(key[2]) is not int:
            raise ValueError("样本定位字段类型错误")
        target = pending.pop(key, None)
        if target is None:
            raise ValueError("重复或未知样本")
        if set(target) != set(row):
            raise ValueError(f"{key} 字段不一致")
        for field, value in target.items():
            actual = row[field]
            if json.dumps(actual, sort_keys=True) != json.dumps(value, sort_keys=True):
                if isinstance(value, list) and isinstance(actual, list):
                    diff = next((i for i, pair in enumerate(zip(value, actual), 1) if pair[0] != pair[1]),
                                min(len(value), len(actual)) + 1)
                    raise ValueError(f"{key} {field} 第 {diff} 项差异")
                raise ValueError(f"{key} {field} 差异")
        events += len(target["events"])
        group.append("debug" if key[0] == "observer" else key[0])
        pending_status = True
    if group is not None or pending_status or len(completed) != 3:
        raise ValueError("测试分组未完整收尾")
    if pending:
        raise ValueError(f"缺失样本 {list(pending)}")
    return dict(rows=count, events=events)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path, help="instrumentation 原始输出，支持 gzip")
    path = parser.parse_args().log
    data = path.read_bytes()
    if path.suffix == ".gz":
        data = gzip.decompress(data)
    print(json.dumps(verify(data.decode("utf-8-sig"))))
