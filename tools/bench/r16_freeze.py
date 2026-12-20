"""R16.0 语义样本冻结。仅离线读 Git 对象或调度方已保存的输出，不连接设备。"""
import argparse
from collections import Counter
from copy import deepcopy
import gzip
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import tarfile

VERSION = "bb97df4aab2705f3c13039dc7948c1e525ee24ad"
ROOT = Path(__file__).resolve().parents[2]
REPORT = "docs/reports/performance/R16/"
INDEX = ROOT / REPORT / "freeze/index.json"
PKG = "top.bogey.touch_tool.r0"
RUNNER = PKG + ".test/androidx.test.runner.AndroidJUnitRunner"
DEVICE = ("dae279cb", "23113RKC6C")
PLAN = "docs/核心性能架构升级开发方案.md"
SOURCE = "app/src/androidTest/java/"
JAVA = "app/src/main/java/top/bogey/touch_tool/"
ACTION_DIRS = (JAVA + "bean/action/", JAVA + "bean/pin/")
ASSETS = ("docs/examples/virtual-screen-examples.tt", "app/src/androidTest/assets/r16/legacy-open.tt",
          "app/src/androidTest/assets/r16/ttcr-ttd1-v1.bin")
BUDGETS = (PLAN, "tools/bench/R0.md", "tools/bench/R15.md", "tools/bench/r15_matrix.py")
# 标识、相对日志前缀、对应设备记录、运行套件、JUnit 项数、原始状态行数。重启按先后次序分两次启动。
BATCHES = (
    ("contracts", "contracts", "settings1", "contracts", 1, 245),
    ("baseline", "baseline/baseline", "baseline", "baseline", 4, 17),
    ("replay", "baseline/replay", "baseline", "replay", 7, 21),
    ("engine", "settings1/regression", "settings1", "engine", 84, 36),
    ("edits", "edits/before/edits", "edits/before", "engineEdits", 2, 2),
    ("causal", "causal/causal", "causal", "causal", 3, 12),
    ("detail", "detail1/failures", "detail1", "detailFailure", 7, 0),
    ("settings", "settings/settings", "settings", "settings", 2, 9),
    ("native", "pilot1/contract", "pilot1", "", 1, 1),
    ("send", "epoch1/send", "epoch1", "restart", 1, 1),
    ("receive", "epoch1/receive", "epoch1", "restart", 1, 1),
)
# 引用格式为日志名及具体方法。只表示样本覆盖到的路径，不给整族动作判定通过。
SCENARIOS = {
    "registry": "contracts/exportContracts",
    "A1": "baseline/numericBatchAndMessages baseline/seededInputsAndShortCircuit",
    "A2": "engine/sameInstance",
    "A3": "baseline/oldPackage",
    "A4": "baseline/overlappingRoots replay/listReturn replay/mapReturn replay/listWrite replay/mapWrite",
    "A5": "engine/nativeForkTimeoutIsNotSuccess engine/twoBranchesParentFinishesFirst",
    "A6": "engine/editUndoWhileRunning engine/frameEditsAndActiveLease edits/importAndDelete edits/variableEdits",
    "A7": "native/contract engine/unavailableAndDisabled engine/failuresCannotReplay engine/rejectBeforeBusiness "
          "send/send receive/receive",
    "A8": "engine/file engine/unary",
    "filter": "replay/listFilter replay/emptyList",
    "text": "replay/textJson engine/boolJsonListMapCards",
    "stop": "engine/javaBeforeSubmit engine/vmBeforeSubmit engine/framesBeforeSubmit engine/parentStopsPausedBranch",
    "log": "causal/debugAndObserverFailure detail/recoverFailedRootWithoutOverwritingNext "
           "detail/clearWhileWritingAndRejectLateFinish detail/pressureAndOversizeRoundTrip",
    "order": "causal/oppositeSiblingCompletion causal/computeAndNotifications engine/interleavedNotifications",
    "settings": "settings/explicitChannels settings/automaticAndStopped",
    "wire": "engine/sharedContract engine/exactVersionKey",
}
# 交叉复算只比较各批共有的方法，允许早期记录缺少后续新增用例。
REPEATS = (
    ("combined/regression", "engine", 67, 2),
    ("frames/regression", "engine", 70, 8),
    ("async5/regression", "engine", 77, 25),
    ("async5/repeat", "engine", 15, 19),
    ("detail1/regression", "engine", 77, 25),
    ("pilot2/failure", "engine", 10, 21),
    ("preflight/regression", "engine", 83, 34),
    ("epoch1/regression", "engine", 83, 34),
    ("cap1/regression", "engine", 83, 34),
    ("replay/replay", "replay", 7, 21),
    ("detail1/replay", "replay", 7, 21),
)
FAILURES = (("before-stop", "before.json", 3, 3), ("combined/panel", "combined/manifest.json", 1, 1),
            ("async2/async", "async2/manifest.json", 5, 2), ("async3/async", "async3/manifest.json", 6, 1),
            ("async4/regression", "async4/manifest.json", 76, 1))
UUID = re.compile(r"\b[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\b")


def require(ok, message):
    """不得因 python -O 跳过证据检查。"""
    if not ok:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def canonical(x):
    """字典键排序，数组顺序保持不变。"""
    return json.dumps(x, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False).encode()


def unique(items):
    """拒绝同一行重复键造成结果覆盖。"""
    obj = dict(items)
    require(len(items) == len(obj), "JSON 键重复")
    return obj


def snapshot():
    """只读取冻结提交中的证据与数据，不执行快照里的脚本，也不使用正在改动的源码。"""
    paths = [*BUDGETS, *ASSETS, *ACTION_DIRS, SOURCE, REPORT + "contracts.jsonl"]
    for _, log, build, *_ in BATCHES:
        paths.extend((REPORT + log + ".log.gz", REPORT + build + "/manifest.json"))
    for log, *_ in REPEATS:
        paths.extend((REPORT + log + ".log.gz", REPORT + log.split("/")[0] + "/manifest.json"))
    for log, record, *_ in FAILURES:
        paths.extend((REPORT + log + ".log.gz", REPORT + record))
    pack = subprocess.run(["git", "-C", str(ROOT), "-c", "core.autocrlf=false", "archive", "--format=tar",
                           VERSION, "--", *sorted(set(paths))], capture_output=True)
    require(pack.returncode == 0, "缺少冻结提交或证据文件。完整检出后复核 " + VERSION)
    with tarfile.open(fileobj=io.BytesIO(pack.stdout), mode="r:") as tar:
        return {m.name: tar.extractfile(m).read() for m in tar if m.isfile()}


def parse(data, count, rows):
    """逐方法核实起点和终点，记录严格绑定到当前启动的测试，禁止截断、重放和跳过。"""
    text = data.decode("utf-8-sig")
    ok = f"OK ({count} test{'s' if count != 1 else ''})"
    require(text.count(ok) == 1 and text.strip().endswith("INSTRUMENTATION_CODE: -1") and
            text.count("INSTRUMENTATION_CODE:") == 1, "缺少唯一成功尾标")
    tests, fields = {}, {}
    active = None
    for line in text.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, sep, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            require(sep and key not in fields, "状态字段重复或无效")
            fields[key] = value
        if not line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            continue
        code = line.partition(":")[2].strip()
        if code == "2":
            require(active and set(fields) == {"r0"}, "输出没有关联测试")
            result = json.loads(fields["r0"], object_pairs_hook=unique)
            require(isinstance(result, dict) and result.get("kind"), "状态行缺失类型")
            tests[active].append(result)
        else:
            key = fields.get("class", "") + "#" + fields.get("test", "")
            require(re.fullmatch(r"top\.bogey\.touch_tool\.(?:\w+\.)*\w+#\w+", key)
                    and fields.get("numtests") == str(count) and fields.get("id") == "AndroidJUnitRunner"
                    and "r0" not in fields, "测试身份或总数错误")
            if code == "1":
                require(active is None and key not in tests and fields.get("current") == str(len(tests) + 1),
                        "乱序或重复启动 " + key)
                active = key
                tests[active] = []
            else:
                require(code == "0" and key == active and fields.get("current") == str(len(tests)),
                        "未完成、跳过或身份错误 " + key)
                active = None
        fields = {}
    require(not fields and not active and len(tests) == count and sum(map(len, tests.values())) == rows,
            "方法或状态行数量不符")
    return tests


def manifest(data):
    """核实 K70 及唯一一对隔离 APK。"""
    info = json.loads(data, object_pairs_hook=unique)
    require((info.get("serial"), info.get("model")) == DEVICE and info.get("system") and info.get("time"),
            "设备或版本不完整")
    hashes = info["sha256"]
    require(set(hashes) == {PKG, PKG + ".test"} and all(re.fullmatch("[0-9a-f]{64}", v) for v in hashes.values()),
            "两份安装包摘要不完整")
    return info


def comparison(files):
    """直接摘取冻结版本预算，避免重复维护目标与进阶值。"""
    plan, r0, r15, matrix = [files[p].decode("utf8") for p in BUDGETS]
    targets = plan.split('<a id="targets">')[1].split("**回退**")[0]
    goals = [s.strip("| ").split(" | ")[:2] for s in targets.splitlines()
             if s.startswith("| ") and not s.startswith("| 指标")]
    budget = [s.strip("| ").split(" | ") for s in r0.split("## 后续阶段预算")[1].splitlines()
              if s.startswith("| ") and not s.startswith("| 方向")]
    loads = [s.strip("| ").split(" | ") for s in plan.splitlines() if re.match(r"^\| L[1-9] \|", s)]
    require(len(goals) == 22 and len(budget) == 6 and len(loads) == 9, "性能门槛、预算或负载清单不完整")
    require('ORDER = ("ABCDE", "EDCBA")' in matrix and "0A 0B 0C 0D 0E 1E 1D 1C 1B 1A" in r15,
            "五组对照顺序缺失")
    return dict(candidateFrozen=False, formalRuns=0, sources={p: sha(files[p]) for p in BUDGETS},
                order=["ABCDE", "EDCBA"], sameApks="CDE", warmups=1, minRuns=10, minChainSegmentDynamic=30,
                startsAndSwitches=100, detailProcesses=2, detailPerMode=30, maxTempDeltaC=3, p=[50, 95, 99],
                detailVisibleP95ms=100, detailLost=0, investigateRepeatRegressionPct=5,
                basicGoals=goals, budgets=budget, formalLoads=loads)

def registry(data, entries, manifest_sha, log_sha):
    """对齐真实构造器导出的顺序、针脚和方法。权限等未决项在每张卡和汇总中双向核对。"""
    header, *cards = [json.loads(line, object_pairs_hook=unique) for line in data.splitlines()]
    start, *runtime = entries
    require(runtime.pop() == {"kind": "contractsEnd", "count": 243}, "构造器尾标错误")
    require(start["apk"] == manifest_sha[PKG] and start["testApk"] == manifest_sha[PKG + ".test"]
            and header["logSha256"] == log_sha and all(header.get(k) == v for k, v in start.items()), "清单来源不符")
    require(len(cards) == len(runtime) == len({r["type"] for r in cards}) == 243, "注册数量或唯一性错误")
    paths = Counter()
    pending = header["review"]["open"]
    unresolved = {key: [] for key in pending}
    pins = checks = 0
    for row, raw in zip(cards, runtime):
        require({k: v for k, v in row.items() if k not in ("audit", "title")} == raw, "构造器不符 " + row["type"])
        audit = row["audit"]
        require(all(audit.get(k) for k in ("evaluation", "effects", "entrySites", "scope", "stop")),
                "语义字段不完整 " + row["type"])
        paths[audit["path"]] += 1
        pins += len(row["pins"])
        checks += len(audit.get("conditions", []))
        for key in audit["open"]:
            unresolved[key].append(row["type"])
    require(paths == {"A/B": 9, "B": 22, "C": 2, "D": 209, "parent": 1} and pins == 1412,
            "路径、针脚或条件数量漂移")
    require(unresolved == {key: value["actions"] for key, value in pending.items()}, "待核实场景与逐卡清单不一致")
    return dict(sha256=sha(data), registrySha256=header["registrySha256"], pins=pins, paths=dict(paths), structureSha256=sha(canonical(runtime)),
                registered=header["registered"], internal=header["internal"], conditions=checks,
                helpers=len(header["review"]["helpers"]), profiles=len(header["review"]["profiles"]), open=pending)


def semantic(events):
    """只剔除非确定性的计时、资源采样和运行标识。保留分支身份、事件内部顺序及测试时钟。"""
    values = deepcopy(events)
    for row in values:
        kind = row["kind"]
        if kind == "contracts":
            for key in ("apk", "testApk"):
                row.pop(key)
        elif kind == "asyncRequest":
            # 测试线程可能在 await 结束前或之后推进受控时钟。等待耗时与回执归属分开。
            require(row.pop("waitNs") in (0, 15_000_000_000, 16_000_000_000), "未说明的测试时钟值")
        elif kind == "mixedFrame":
            row.pop("hostNs")
            row.pop("waitNs")
        elif kind == "r16Preflight":
            aliases = {}
            for case in row["cases"]:
                for field in ("expected", "reason"):
                    case[field] = UUID.sub(lambda m: str(aliases.setdefault(m[0], len(aliases))), case[field])
        elif kind in ("framePlan", "frameSnapshot", "r16Phase", "r8"):
            for key in list(row):
                if key == "runNs":
                    row["runs"] = len(row[key])
                if key.endswith("Ns") or key in ("before", "after", "alloc", "nativeBefore", "nativeAfter",
                                                   "nativeEnd", "apkBytes"):
                    del row[key]
        elif kind in ("restartSend", "restartReceive"):
            row.pop("pid")
    if values and values[0]["kind"] == "causal":
        # 并行各支的交付顺序无约束，但每支内的轨迹仍逐字比较。
        values.sort(key=lambda row: (row["case"], row["path"], row["lane"]))
    return sha(canonical(values)) if values else None


def pair_checks(runs):
    """独立验证混合链、超时收尾、跨进程标识、两项试点，不以 JUnit 成功行替代所需事件。"""
    def events(name, method):
        matches = [v for k, v in runs[name].items() if k.endswith("#" + method)]
        require(len(matches) == 1, "缺失或重复方法 " + method)
        return matches[0]

    first, second = events("send", "send")[0], events("receive", "receive")[0]
    require(first["pid"] != second["pid"] and min(first["pid"], second["pid"]) > 0 and
            first["sent"] == first["unknown"] == second["discarded"] == second["delivered"] == 1,
            "未形成两个独立进程的投递与拒收")
    mixed = events("engine", "sameInstance")
    require([r["path"] for r in mixed] == ["JAVA", "RUST_FRAMES"] and
            [r["tickets"] for r in mixed] == [[0] * 4, [3, 5, 9, 11]], "同实例链或帧次序错误")
    for row in mixed:
        require(row["actions"] == 11 and row["handles"] == 0 and row["pages"] == 2 and
                row["events"] == ["hit", "tap", "write=1", "wait", "miss", "swipe", "write=2", "wait"],
                "识别、定向输入、变量与等待顺序不符")
    branches = events("engine", "nativeForkTimeoutIsNotSuccess")
    require(len(branches) == 2 and all(r["submitted"] == r["finished"] == 1 for r in branches) and
            sorted((r["completed"], r["applied"], r["unknown"], r["releases"]) for r in branches)
            == [(0, 0, 1, 1), (1, 1, 0, 2)], "超时分支提交、消费或释放错误")
    files = events("engine", "file")
    require([r["path"] for r in files] == ["JAVA", "RUST_VM"] and
            all(r["overwrites"] == r["appends"] == r["ioFailure"] == 1 and r["afterStop"] == 0 for r in files),
            "文件试点未保持单次操作")
    numeric = events("engine", "unary")
    require({(r["path"], r["input"], r["result"]) for r in numeric} ==
            {(p, n, abs(n)) for p in ("JAVA", "RUST_COMPUTE") for n in (0, -1)}, "绝对值试点输入或结果错误")


def result_map(tests):
    """原始方法名作键，不将没有结构化输出的方法误计为已对比事件轨迹。"""
    return {method: dict(rows=len(events), semanticSha256=semantic(events)) if events else dict(rows=0)
            for method, events in tests.items()}



def references(files, runs):
    """将历史短测、预期失败及不同采样口径单列，不与本批累计成新增覆盖。"""
    checks = []
    for path, batch, count, rows in REPEATS:
        raw = gzip.decompress(files[REPORT + path + ".log.gz"])
        info = manifest(files[REPORT + path.split("/")[0] + "/manifest.json"])
        cases = parse(raw, count, rows)
        current = runs[batch]
        diff = []
        ticks = []
        for method, events in cases.items():
            require(method in current, "缺少对应复测 " + method)
            if semantic(events) != semantic(current[method]):
                diff.append(method)
            if method.endswith("#pausedReplyAndDuplicate"):
                ticks = [e["waitNs"] for e in events]
        allowed = ["top.bogey.touch_tool.runtime.adapter.TaskFramesDeviceTest#framePlanReuse"] if path == "combined/regression" else []
        require(diff == allowed, "跨版本差异未说明 " + path)
        checks.append(dict(log=path + ".log.gz", logSha256=sha(raw), apk=info["sha256"], target=batch, methods=count,
                           differentSampling=diff, pausedClockNs=ticks))
    failed = []
    for log, record, total, failures in FAILURES:
        info = manifest(files[REPORT + record])
        raw = gzip.decompress(files[REPORT + log + ".log.gz"])
        text = raw.decode("utf-8-sig")
        counts = Counter(re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", text, re.M))
        require(counts["1"] == total and counts["-2"] == failures and counts["0"] == total - failures
                and f"Tests run: {total},  Failures: {failures}" in text, "历史失败数量错误 " + log)
        failed.append(dict(log=log + ".log.gz", logSha256=sha(raw), apk=info["sha256"], tests=total, failures=failures))
    return dict(repeats=checks, historicalFailures=failed)


def build(files):
    """从同一个 Git 提交内绑定结构、样本、每次实装 APK 及需要复测的项目。"""
    result = dict(schema=1, revision=VERSION, comparison=comparison(files),
                  fixtures={p: sha(files[p]) for p in ASSETS}, sources={}, builds={}, batches={}, scenarios={})
    runs = {}
    for name, log, build_id, suite, count, rows in BATCHES:
        path = build_id + "/manifest.json"
        record = files[REPORT + path]
        info = manifest(record)
        result["builds"][build_id] = dict(manifest=path, manifestSha256=sha(record), **info)
        path = log + ".log.gz"
        data = gzip.decompress(files[REPORT + path])
        tests = runs[name] = parse(data, count, rows)
        selectors = []
        for key in tests:
            cls, method = key.split("#")
            source = SOURCE + cls.replace(".", "/") + ".java"
            body = files[source].decode("utf-8")
            require(re.search(r"\bvoid\s+" + method + r"\s*\(\s*\)", body), "找不到复测方法 " + key)
            result["sources"][cls] = sha(files[source])
            if name in ("send", "receive", "native"):
                selectors.append(key)
            elif cls not in selectors:
                selectors.append(cls)
        args = ("-e suite " + suite if suite else "-e expectRust true") + " -e class " + ",".join(selectors)
        result["batches"][name] = dict(build=build_id, log=path, logSha256=sha(data), args=args, count=count,
                                       rows=rows, tests=result_map(tests))
        if name == "contracts":
            result["registry"] = registry(files[REPORT + "contracts.jsonl"], next(iter(tests.values())),
                                          info["sha256"], sha(data))
    pair_checks(runs)
    result["history"] = references(files, runs)
    for sample, refs in SCENARIOS.items():
        result["scenarios"][sample] = []
        for ref in refs.split():
            batch, method = ref.split("/")
            found = [k for k in runs[batch] if k.endswith("#" + method)]
            require(len(found) == 1, "样本方法重名或缺失 " + ref)
            result["scenarios"][sample].append([batch, found[0]])
    return result

def source_diff(files, root, cards):
    """逐实现类对比换行归一后的源码。父类、工具和针脚源码另列，避免把摘要变化误计为设备结果。"""
    frozen = {path[len(JAVA):]: body.decode("utf-8").replace("\r\n", "\n").encode()
              for path, body in files.items() if path.startswith(ACTION_DIRS) and path.endswith(".java")}
    today = {p.relative_to(root / JAVA).as_posix(): p.read_text("utf-8").encode()
             for d in ACTION_DIRS for p in (root / d).rglob("*.java")}
    require(frozen and today, "未找到冻结版本或当前动作源码")
    diff = {}
    implementations = {r["implementation"]: r["type"] for r in cards}
    for path in sorted(frozen.keys() | today.keys()):
        if today.get(path) != frozen.get(path):
            diff[path] = dict(action=implementations.get(Path(path).stem), before=sha(frozen[path]) if path in frozen else None,
                              after=sha(today[path]) if path in today else None)
    digest = hashlib.sha256()
    for path in sorted(today):
        digest.update(path.encode() + b"\0" + today[path] + b"\0")
    return dict(implementations=[item for item in diff.values() if item["action"]],
                otherFiles={path: item for path, item in diff.items() if not item["action"]},
                registrySha256=digest.hexdigest())


def compare_resets(raw, reviewed):
    """逐项验证覆盖方法的实现类，只在结构比较副本上还原历史方法归属。"""
    remaining = dict(reviewed)
    rows = []
    for row in raw:
        key = row["type"]
        if key in remaining:
            previous, owner = remaining.pop(key)
            require(previous in ("ExecuteAction", "CalculateAction") and
                    row["resetReturnValue"] == owner == row["implementation"], "输出重置入口不符 " + key)
            row = dict(row, resetReturnValue=previous)
        rows.append(row)
    require(not remaining, "缺少已复核卡片")
    return rows


def current(index, report, files=None, reviewed=None):
    """当前注册与冻结时只比较动作形态。分族实施后资格和人工核实范围允许变化。"""
    data = gzip.decompress((report / "contracts.log.gz").read_bytes())
    tests = parse(data, 1, 245)
    start, *raw = next(iter(tests.values()))
    require(start["model"] == DEVICE[1] and start["package"] == PKG and raw.pop() == {"kind": "contractsEnd", "count": 243},
            "注册导出端点错误")
    require(sha(canonical(compare_resets(raw, reviewed or {}))) == index["registry"]["structureSha256"], "注册动作、入口、组别或针脚结构已变化")
    head, *cards = [json.loads(s, object_pairs_hook=unique) for s in (report / "contracts.jsonl").read_bytes().splitlines()]
    require(head["logSha256"] == sha(data) and all(head.get(k) == v for k, v in start.items())
            and [{k: v for k, v in r.items() if k not in ("title", "audit")} for r in cards] == raw, "清单与本次导出不符")
    review = head["review"]
    count = sum(len(r["audit"].get("conditions", [])) for r in cards)
    for key, issue in review["open"].items():
        require(issue["actions"] == [r["type"] for r in cards if key in r["audit"]["open"]], "未决项归属不符 " + key)
    changes = None
    if files is not None:
        changes = source_diff(files, report.resolve().parents[3], cards)
        changes["matchesGeneratedTable"] = changes["registrySha256"] == head["registrySha256"]
    return dict(sourceDiff=changes, registered=head["registered"], internal=head["internal"], profiles=len(review["profiles"]),
                helpers=len(review["helpers"]), conditions=count, open={k: len(v["actions"]) for k, v in review["open"].items()})



FRAME_CLASS = "top.bogey.touch_tool.runtime.adapter.TaskFramesDeviceTest#"
FRAME_FIELDS = set("kind cache compact copies block order coldCompileNs coldPrepareNs hits runNs compiles "
                   "compileNs jniCalls jniNs prepareNs alloc bytes cachedBytes before after".split())


def expected_runtime(case):
    """根据固定图推导生产事件的动作位置及父节点序号。每个分支单独编号。"""
    start = ["ENTER/0/-", "EXIT/0/1"]
    if case == "parallel":
        lanes = [start + ["ENTER/1/-", "EXIT/1/3", "ENTER/4/-", "EXIT/4/5"],
                 ["ENTER/2/3", "EXIT/2/1"], ["ENTER/3/3", "EXIT/3/1"]]
    elif case == "compute":
        events = start + ["ENTER/1/-"]
        for n in range(3):
            first, second = len(events) + 1, len(events) + 5
            events.extend(["ENTER/2/3", f"EVALUATE/1/{first}", f"WRITE/2/{first}", f"EXIT/2/{first}", "ENTER/3/3"])
            events.extend(f"EVALUATE/{action}/{second}" for action in (5, 4, 6))
            events.extend([f"WRITE/3/{second}", f"EXIT/3/{second}"])
        lanes = [events + ["EXIT/1/3"]]
    else:
        require(case in ("debug", "observer"), "未知因果样本")
        lanes = [start + [step for i in (1, 2, 3) for step in (f"ENTER/{i}/-", f"EXIT/{i}/{2*i+1}")]]
    return ["[" + ", ".join(lane) + "]" for lane in lanes]


def check_extension(name, tests):
    """明确核准新增的两个帧用例和根分支证据，剥离后仍需逐个匹配原有方法。"""
    if name == "causal":
        for rows in tests.values():
            for row in rows:
                if row["lane"] == 0:
                    require(row["evidence"].pop("runtime", None) == expected_runtime(row["case"]),
                            "因果附加记录或父节点序号错误")
    if name != "engine":
        return
    require(tests.pop(FRAME_CLASS + "frameCopyContract", None) == [], "缺少帧复制契约或存在意外事件")
    copies = tests.pop(FRAME_CLASS + "frameCopyReuse", [])
    plans = tests.get(FRAME_CLASS + "framePlanReuse", [])
    require(len(copies) == len(plans) == 4, "复制对照和计划对照各需四段")
    for i, (copy, plan) in enumerate(zip(copies, plans)):
        enabled = i in (1, 2)
        require(set(copy) == set(plan) == FRAME_FIELDS and plan.pop("compact") is False
                and type(plan["copies"]) is int and plan.pop("copies") == 0, "原帧计划不应启用紧凑复制")
        timing = ("coldCompileNs", "coldPrepareNs", "compileNs", "jniNs", "prepareNs", "alloc")
        require(len(copy["runNs"]) == 100 and all(type(v) is int and v > 0 for v in copy["runNs"])
                and all(type(copy[k]) is int and copy[k] >= 0 for k in timing)
                and all(set(copy[k]) == set(plan[k]) for k in ("before", "after")), "复制对照计时或资源字段缺失")
        actual = {k: v for k, v in copy.items() if k not in (*timing, "runNs", "before", "after")}
        expected = dict(kind="frameCopy", cache=True, compact=enabled, copies=100 if enabled else 0, block=i,
                        order="off-on" if i < 2 else "on-off", hits=100, compiles=0, jniCalls=600,
                        bytes=16800, cachedBytes=3501)
        require(canonical(actual) == canonical(expected), f"帧复制第 {i} 段与约定不符")



def check_fields(expected, actual):
    """即使是不同采样的时长和堆值，也必须保留冻结版本字段和数值类型。"""
    require(len(actual) == len(expected), "方法输出条数变化")
    for old, new in zip(expected, actual):
        require(set(new) == set(old), "输出字段增删 " + old["kind"])
        if old["kind"] not in ("framePlan", "frameSnapshot", "r16Phase", "r8", "mixedFrame", "asyncRequest"):
            continue
        for key, value in old.items():
            current_value = new[key]
            require(type(current_value) is type(value), "输出字段类型变化 " + key)
            if isinstance(value, dict):
                require(set(value) == set(current_value) and
                        all(type(current_value[k]) is type(v) for k, v in value.items()), "资源采样结构变化 " + key)
            if key == "runNs":
                require(len(current_value) == len(value) and all(type(n) is int and n > 0 for n in current_value),
                        "计时采样次数或取值变化")
            elif key.endswith("Ns"):
                require(current_value >= 0, "计时为负 " + key)


def check_layout(tests):
    """布局扩展单列，保留旧基准方法和原字段的完整复核。"""
    import frame_plan
    for suffix in ("Contract", "FallbackRetiresOldLease", "RejectsReorderedPinsAndInvalidIds"):
        require(tests.pop(FRAME_CLASS + "frameLayout" + suffix, None) == [], "缺少布局边界用例 " + suffix)
    layouts = tests.pop(FRAME_CLASS + "frameLayoutReuse", [])
    for row in layouts:
        require(row["kind"] == "frameLayout" and set(row) == FRAME_FIELDS | {"layout", "layoutHits"},
                "布局附加字段不符")
    frame_plan.summarize(layouts, "frameLayout")
    for suffix in ("Copy", "Plan"):
        for row in tests[FRAME_CLASS + "frame" + suffix + "Reuse"]:
            require(row.pop("layout", None) is False and type(row["layoutHits"]) is int
                    and row.pop("layoutHits") == 0, "非布局对照误命中")


def compare_batches(index, read, info, files, frame_trace=False, layout=False):
    """按固定身份及方法比较结果。新版仅对明示的差异启用附加校验。"""
    runs, logs = {}, {}
    require(not layout or frame_trace, "布局核对需要同时验证复制与事件")
    extra_methods, extra_rows = (6, 8) if layout else (2, 4)
    for name, batch in index["batches"].items():
        data = read(name)
        logs[name] = sha(data)
        extra = frame_trace and name == "engine"
        tests = runs[name] = parse(data, batch["count"] + (extra_methods if extra else 0),
                                   batch["rows"] + (extra_rows if extra else 0))
        if extra and layout:
            check_layout(tests)
        if name == "contracts":
            header = next(iter(tests.values()))[0]
            require(header["apk"] == info["sha256"][PKG] and header["testApk"] == info["sha256"][PKG + ".test"],
                    "构造器实际安装包不符")
        if frame_trace:
            check_extension(name, tests)
        reference = parse(gzip.decompress(files[REPORT + batch["log"]]), batch["count"], batch["rows"])
        require(set(reference) == set(tests), "复测方法增删 " + name)
        for method, original in reference.items():
            check_fields(original, tests[method])
        results = result_map(tests)
        for method in results:
            require(batch["tests"].get(method) == results.get(method), "复测差异 " + name + "/" + method)
    pair_checks(runs)
    return dict(frameTrace=frame_trace, batches=len(runs), matchedMethods=sum(map(len, runs.values())),
                extraMethods=extra_methods if frame_trace else 0, logSha256=logs)


def verify_run(index, folder, frame_trace=False, archive=False, files=None, layout=False):
    """完整目录核验两包文件。压缩归档只确认清单和构造器报告的设备端摘要。"""
    info = manifest((folder / "manifest.json").read_bytes())
    if archive:
        def read(name):
            stem = "regression" if name == "engine" else name
            return gzip.decompress((folder / (stem + ".log.gz")).read_bytes())
    else:
        for package, filename in ((PKG, "app.apk"), (PKG + ".test", "test.apk")):
            require(sha((folder / filename).read_bytes()) == info["sha256"][package], "复测 APK 不符 " + package)

        def read(name):
            return (folder / (name + ".log")).read_bytes()
    return dict(apkFilesChecked=not archive, sha256=info["sha256"], **compare_batches(index, read, info, files or snapshot(), frame_trace, layout))


def encode(index):
    """保留批次的设备重跑顺序，尤其是先发后收两次独立进程。"""
    return json.dumps(index, ensure_ascii=False, indent=2) + "\n"


def main():
    """默认校验固定快照，附加选项只操作已保存文件或打印命令。"""
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--write", action="store_true", help="更新固定提交的离线索引")
    mode.add_argument("--check", action="store_true", help="只复核归档（默认）")
    mode.add_argument("--current", type=Path, nargs="?", const=INDEX.parent.parent, help="对比当前 R16 注册表")
    mode.add_argument("--commands", action="store_true", help="只打印各批的 K70 复测方法，不执行")
    mode.add_argument("--verify-run", type=Path, help="核对已保存的新一轮输出")
    mode.add_argument("--verify-archive", type=Path, help="复算经过压缩归档的同版复测输出")
    parser.add_argument("--frame-trace", action="store_true", help="仅允许帧复制对照及因果 runtime 扩展")
    parser.add_argument("--layout", action="store_true", help="核对固定布局四项扩展，同时启用事件与复制核对")
    parser.add_argument("--reviewed-resets", type=Path, help="逐项核对已审查的输出重置方法归属")
    args = parser.parse_args()
    if args.reviewed_resets and not args.current:
        parser.error("--reviewed-resets 仅用于 --current")
    if args.layout:
        args.frame_trace = True
    if args.frame_trace and not (args.verify_run or args.verify_archive):
        parser.error("--frame-trace 需要指定一次复测或归档")
    files = snapshot()
    index = build(files)
    if args.write:
        INDEX.parent.mkdir(parents=True, exist_ok=True)
        INDEX.write_text(encode(index), encoding="utf-8", newline="\n")
    require(INDEX.read_text(encoding="utf-8") == encode(index), "冻结索引与固定提交不符")
    if args.current:
        reviewed = json.loads(args.reviewed_resets.read_bytes(), object_pairs_hook=unique) if args.reviewed_resets else {}
        report = current(index, args.current, files, reviewed)
        report["reviewedResets"] = reviewed
        print(json.dumps(report, ensure_ascii=False))
        require(report["sourceDiff"]["matchesGeneratedTable"], "当前注册源码与导出表摘要不符")
    if args.commands:
        for name, batch in index["batches"].items():
            print(f'adb -s {DEVICE[0]} shell am instrument -w -r {batch["args"]} {RUNNER} > "$out/{name}.log"')
        return
    if args.verify_run or args.verify_archive:
        result = verify_run(index, args.verify_run or args.verify_archive, args.frame_trace,
                            archive=args.verify_archive is not None, files=files, layout=args.layout)
        print(json.dumps(result, ensure_ascii=False))
    tests = [test for batch in index["batches"].values() for test in batch["tests"].values()]
    print(f"R16.0 {VERSION[:8]} batches={len(BATCHES)} tests={len(tests)} structured={sum(t['rows'] > 0 for t in tests)}"
          f" rows={sum(t['rows'] for t in tests)} formalRuns=0")


if __name__ == "__main__":
    main()
