"""R23 单项采集。显式启动一次，离线检查不连接设备，不自动重试或续跑。"""
import argparse
from datetime import datetime
import gzip
import hashlib
import json
import math
import os
from pathlib import Path
import subprocess
import sys
import threading
import time
import uuid

import engine_soak
import r0
import r15_endurance as endurance

SERIAL = "dae279cb"
MODEL = "23113RKC6C"
PHASES = (*endurance.PHASES, "business")
SMOKE = (*engine_soak.DURATION, "business")
LISTENER = "top.bogey.touch_tool.perf.EnduranceJournal"
PREFIX = b"INSTRUMENTATION_STATUS: r0="
LIMIT = 16 * 1024 * 1024
MAX_ROWS = 640  # 与 EnduranceJournal 的上限一致，包含独立尾标。


def require(ok, message):
    if not ok:
        raise ValueError(message)


def stamp():
    return time.strftime("%Y-%m-%dT%H:%M:%S%z")


def synced(stream, data):
    """先刷到文件系统，再更新最后一个已收序号。"""
    stream.write(data)
    stream.flush()
    os.fsync(stream.fileno())


def unique(pairs):
    """拒绝同名字段。重复的进程号、运行编号或退出码不能由最后一项覆盖。"""
    fields = dict(pairs)
    require(len(fields) == len(pairs), "记录有重复字段")
    return fields


def read_record(data):
    """主机状态和两份样本均只能是单个 JSON 对象。"""
    def invalid(value):
        raise ValueError("记录有非有限数值 " + value)

    def finite(value):
        number = float(value)
        require(math.isfinite(number), "记录有超界浮点数")
        return number

    record = json.loads(data, object_pairs_hook=unique, parse_constant=invalid, parse_float=finite)
    require(isinstance(record, dict), "记录不是对象")
    return record


def bounded(path):
    """离线复核也按设备上限取证，避免把异常膨胀的原始文件全部载入内存。"""
    with path.open("rb") as stream:
        data = stream.read(LIMIT + 1)
    require(0 < len(data) <= LIMIT, "原始记录长度异常 " + path.name)
    return data


def entry(phase):
    """每项只认一个测试方法，包括历史上按整类派发的两个连续测试。"""
    if phase in engine_soak.DURATION:
        owner = "EngineCoexistDeviceTest" if phase in ("parallel", "display") else "EngineSoakDeviceTest"
        target = f"runtime.engine.{owner}#runLong"
    else:
        target = {"canvas7": "ui.blueprint.CanvasSpecialDeviceTest#continuousCanvas",
                  "logsoak": "perf.DetailStabilityTest#continuous",
                  "business": "runtime.engine.BusinessSoakDeviceTest#continuous",
                  "soak": "perf.EnduranceTest#continuous"}[phase]
    return "top.bogey.touch_tool." + target


def expected_flags(phase, smoke):
    """按 R23 负载独立核对入口、轮数、时长和采样周期，不能只比较两份采集元数据。"""
    require(phase in PHASES and type(smoke) is bool and (not smoke or phase in SMOKE), "阶段或模式不符")
    target = entry(phase)
    if phase in ("business", "soak"):
        target = target.partition("#")[0]
    suite = "enginesoak" if phase in engine_soak.DURATION else phase
    flags = ["-e", "suite", suite, "-e", "class", target]
    if phase in engine_soak.DURATION:
        duration, period = (10, 5) if smoke else (engine_soak.DURATION[phase], 60)
        return [*flags, "-e", "phase", phase, "-e", "seconds", str(duration), "-e", "period", str(period)]
    if phase == "business":
        return [*flags, "-e", "seconds", "120" if smoke else "28800",
                "-e", "restartSeconds", "60" if smoke else "600"]
    return [*flags, "-e", "rounds", "1", "-e", "seconds", "28800" if phase == "soak" else "1800"]


def receipt(path, count, phase):
    """逐条核对单测试开始、每行状态、成功与最终退出，混入失败或重复回执直接拒绝。"""
    require(2 <= count < MAX_ROWS, "样本数超出设备记录范围")
    raw = bounded(path)
    lines = [line.strip() for line in raw.splitlines() if line.strip()]
    codes = [line for line in lines if line.startswith((
        b"INSTRUMENTATION_STATUS_CODE:", b"INSTRUMENTATION_CODE:", b"INSTRUMENTATION_FAILED:",
        b"INSTRUMENTATION_ABORTED:", b"INSTRUMENTATION_RESULT: shortMsg=", b"FAILURES!!!", b"OK ("))]
    expected = [b"INSTRUMENTATION_STATUS_CODE: 1", *([b"INSTRUMENTATION_STATUS_CODE: 2"] * count),
                b"INSTRUMENTATION_STATUS_CODE: 0", b"OK (1 test)", b"INSTRUMENTATION_CODE: -1"]
    require(codes == expected and lines[-1] == expected[-1], "未取得本次完整唯一成功回执")
    # 输出样本单独入档，诊断日志中起止两处还必须是本项的类名和方法。
    owner, method = entry(phase).encode().split(b"#")
    identity = {b"class": owner, b"test": method, b"numtests": b"1", b"current": b"1", b"id": b"AndroidJUnitRunner"}
    fields = {}
    for line in lines:
        if line.startswith(b"INSTRUMENTATION_STATUS: "):
            key, sep, value = line.removeprefix(b"INSTRUMENTATION_STATUS: ").partition(b"=")
            require(sep and key not in fields and key in (*identity, b"stream"), "回执字段重复或无效")
            fields[key] = value
        elif line.startswith(b"INSTRUMENTATION_STATUS_CODE:"):
            fields.pop(b"stream", None)
            require(fields == ({} if line.endswith(b": 2") else identity), "回执测试入口不符")
            fields = {}
    require(not fields, "回执状态不完整")
    return hashlib.sha256(raw).hexdigest()


def compare(journal, data, status):
    """设备必须有独立成功尾标，主机与设备的原始样本逐字节相同。"""
    require(0 < len(journal) <= LIMIT and journal.endswith(b"\n"), "设备记录未完整落盘")
    raw, _, trailer = journal[:-1].rpartition(b"\n")
    require(raw + b"\n" == data, "设备与主机记录不一致")
    end = read_record(trailer)
    rows = [read_record(line) for line in data.splitlines()]
    require(len(rows) >= 2 and rows[0]["kind"] == "env" and rows[0]["model"] == MODEL, "缺少真机环境头")
    require(end["kind"] == "r23End" and end["phase"] == status["phase"]
            and end["suite"] == ("enginesoak" if status["phase"] in engine_soak.DURATION else status["phase"]),
            "缺少本轮设备成功尾标")
    require(type(status["lastIndex"]) is int and len(rows) == status["lastIndex"] + 1 < MAX_ROWS,
            "主机采集序号不符")
    require(type(status["devicePid"]) is int and isinstance(status["run"], str) and len(status["run"]) == 32
            and all(c in "0123456789abcdef" for c in status["run"]), "采集身份无效")
    last = 0
    for i, row in enumerate([*rows, end]):
        require(all(type(row[k]) is int for k in ("r23Index", "r23Pid", "r23Time"))
                and row["r23Run"] == status["run"] and row["r23Index"] == i
                and row["r23Pid"] == status["devicePid"] > 0 and row["r23Time"] >= last,
                "运行编号、进程、顺序或单调时钟异常")
        last = row["r23Time"]
    return last - rows[0]["r23Time"]


class Collector:
    """心跳独立于管道读取。只监测，不自动重连、重启或停止设备测试。"""

    def __init__(self, args, clock=time.monotonic):
        self.clock = clock
        self.root = args.out
        self.lock = threading.Lock()
        self.done = threading.Event()
        self.fault = None
        self.state = dict(protocol=2, phase=args.phase, smoke=args.smoke, serial=args.serial, run=uuid.uuid4().hex,
                          started=stamp(), pid=os.getpid(), lastIndex=-1, exitCode=None, adbExit=None)

    def update(self, **fields):
        """状态原子替换，遇到磁盘或权限错误保留最后一份可读状态。"""
        with self.lock:
            self.state.update(fields, heartbeat=stamp())
            temp = self.root / "status.tmp"
            with temp.open("wb") as out:
                synced(out, json.dumps(self.state, ensure_ascii=False, indent=2).encode("utf8"))
            # Windows 读取状态的瞬间可能暂时禁止替换。只重试本地元数据，不重发设备请求。
            for attempt in range(11):
                try:
                    temp.replace(self.root / "status.json")
                    return
                except PermissionError:
                    if attempt == 10:
                        raise
                    time.sleep(.1)

    def heartbeat(self):
        """等待下一条样本期间仍能识别采集器是否存活。"""
        try:
            while not self.done.wait(15):
                self.update()
        except OSError as error:
            self.fault = error

    def transport(self, flags, raw, log):
        """三套原有采集器共用的传输层。保留异常原文，最后只认同一进程的完整回执。"""
        serial, run_id = self.state["serial"], self.state["run"]
        require(flags == expected_flags(self.state["phase"], self.state["smoke"]), "派发参数与负载不符")
        adb = ["adb", "-s", serial]
        flags = [*flags, "-e", "r23Run", run_id, "-e", "listener", LISTENER]
        cmd = [*adb, "shell", "am", "instrument", "-w", "-r", *flags, r0.RUNNER]
        r0.require_idle(serial)
        self.update(state="dispatch", flags=flags)
        error = None
        begin = self.clock()
        with raw.open("xb") as samples, log.open("xb") as diag, subprocess.Popen(
                cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as process:
            self.update(state="collecting", adbPid=process.pid)
            for line in process.stdout:
                if not line.startswith(PREFIX):
                    synced(diag, line)
                    continue
                payload = line[len(PREFIX):].rstrip(b"\r\n") + b"\n"
                require(samples.tell() + len(payload) <= LIMIT, "主机样本超限")
                synced(samples, payload)
                try:
                    row = read_record(payload)
                    require(row["r23Run"] == run_id and row["r23Index"] == self.state["lastIndex"] + 1,
                            "采集身份、顺序异常")
                    self.update(lastIndex=row["r23Index"], lastSample=stamp(), kind=row["kind"],
                                targetSec=row.get("targetSec"), devicePid=row["r23Pid"])
                except (ValueError, TypeError, KeyError) as failure:
                    error = error or failure
            self.update(state="checking", adbExit=process.wait(), hostSeconds=self.clock() - begin)
        require(self.state["adbExit"] == 0, "主机断线或采集进程退出异常")
        if error:
            raise error
        receipt_hash = receipt(log, self.state["lastIndex"] + 1, self.state["phase"])
        device = f"/sdcard/Android/data/{r0.PKG}/files/r23/{run_id}.jsonl"
        copy = self.root / "device.jsonl"
        with copy.open("xb") as out:
            subprocess.run([*adb, "exec-out", "cat", device], stdout=out, timeout=45, check=True)
            synced(out, b"")
        data = bounded(raw)
        journal = bounded(copy)
        compare(journal, data, self.state)
        self.update(sha256=hashlib.sha256(data).hexdigest(), receiptSha256=receipt_hash,
                    deviceSha256=hashlib.sha256(journal).hexdigest())

    def collect(self, args):
        """一次只执行一项。复用 R15 构建检查和负载验证，测试结束再次确认两包。"""
        with r0.device_guard(args.serial):
            identity = endurance.identify(args.serial, args.candidate)
            model = subprocess.check_output(["adb", "-s", args.serial, "shell", "getprop", "ro.product.model"],
                                            timeout=45, encoding="utf8").strip()
            require(model == MODEL, "设备型号不符")
            self.update(state="ready", apk=identity["apk"], model=model)
            phase = args.phase
            folder = self.root / "data"
            opts = argparse.Namespace(serial=args.serial, out=folder, transport=self.transport)
            if phase in engine_soak.DURATION:
                opts.out = folder / "engine"
                engine_soak.collect(opts, phase, args.smoke)
            elif phase == "business":
                import business_soak
                opts.smoke, opts.candidate = args.smoke, args.candidate
                if not args.smoke:
                    prior = check(args.smoke_out)
                    require(prior["phase"] == "business" and prior["smoke"] and prior["apk"] == identity["apk"],
                            "缺少同包综合业务冒烟")
                    self.update(smokeRun=prior["run"], smokeSha256=prior["sha256"])
                    opts.smoke_out = args.smoke_out / "data"
                business_soak.collect(opts)
            else:
                opts.out = folder / phase
                opts.suite, opts.rounds, opts.only, opts.apk = phase, 1, None, identity["apk"]
                opts.seconds = 28800 if phase == "soak" else 1800
                if phase in endurance.TESTS:
                    r0.SUITES[phase] = endurance.TESTS[phase]
                r0.run(opts)
            require(identity == endurance.identify(args.serial, args.candidate), "测试结束后设备或构建变化")
            verify(self.root, self.state, publish=True)

    def run(self, args):
        """原子创建新目录，任何失败都不重复进入采集。"""
        require(args.serial == SERIAL, "只允许 K70")
        self.root.mkdir(parents=True, exist_ok=False)
        self.update(state="starting")
        pulse = threading.Thread(target=self.heartbeat, daemon=True)
        pulse.start()
        try:
            try:
                self.collect(args)
            finally:
                self.done.set()
                pulse.join()
            if self.fault:
                raise self.fault
            self.update(state="verified", finished=stamp(), exitCode=0)
        except BaseException as error:
            self.update(state="failed", finished=stamp(), exitCode=1, error=f"{type(error).__name__}: {error}"[:512])
            raise


def verify(root, status, *, publish=False):
    """复算负载、原始记录摘要、设备端同轮副本和时长。离线运行不接触设备。"""
    phase, smoke = status["phase"], status["smoke"]
    flags = expected_flags(phase, smoke)
    require(status["serial"] == SERIAL and status["model"] == MODEL
            and type(status["adbExit"]) is int and status["adbExit"] == 0,
            "设备或传输退出码不符")
    folder = root / "data"
    seconds = 28800 if phase in ("business", "soak") else engine_soak.DURATION.get(phase, 1800)
    if phase == "business":
        import business_soak
        if publish:
            business_soak.report(folder, smoke)
        else:
            business_soak.load(folder, smoke)
        meta = folder / "env.json"
        raw = folder / "business.partial"
        packed = folder / "business.jsonl.gz"
        if smoke:
            seconds = 120
        else:
            smoke_meta = json.loads((folder / "smoke/env.json").read_text("utf8"))
            require(smoke_meta["sha256"] == status["smokeSha256"], "业务冒烟原始记录不符")
    elif phase in engine_soak.DURATION:
        name = ("smoke-" if smoke else "") + phase
        result, _, _ = engine_soak.validate(folder / "engine", name)
        seconds = result["seconds"]
        meta = folder / "engine" / (name + "-env.json")
        raw, packed = meta.with_name(name + ".partial"), meta.with_name(name + ".jsonl.gz")
        if publish:
            r0.write_json(folder / "summary.json", result)
    else:
        endurance.verify(folder, phase, status, publish=publish)
        meta = folder / phase / (phase + "-env.json")
        raw, packed = meta.with_name(phase + ".jsonl"), None
    env = read_record(meta.read_bytes())
    require(env.get("flags") == flags and status.get("flags") == [
        *flags, "-e", "r23Run", status["run"], "-e", "listener", LISTENER], "派发参数与负载不符")
    require(env.get("finished") and env["apk"] == status["apk"] and env["serial"] == status["serial"]
            and math.isfinite(status["hostSeconds"]) and status["hostSeconds"] >= seconds,
            "缺失结束状态、构建或时长不符")
    data = bounded(raw)
    require(hashlib.sha256(data).hexdigest() == status["sha256"], "采集原文摘要不符")
    if packed:
        require(data == gzip.decompress(packed.read_bytes()), "压缩样本与采集原文不一致")
    journal = bounded(root / "device.jsonl")
    elapsed = compare(journal, data, status)
    # 画布在环境头之前已经开始独立计时，其逐分钟时长由 endurance.canvas 核对。
    require(elapsed > 0 if phase == "canvas7" else elapsed >= seconds * 1000, "设备单调时钟跨度不足")
    receipt_hash = receipt(raw.with_suffix(".log"), status["lastIndex"] + 1, phase)
    if "protocol" in status or "receiptSha256" in status or "deviceSha256" in status:
        require(status.get("protocol") == 2 and status.get("receiptSha256") == receipt_hash
                and status.get("deviceSha256") == hashlib.sha256(journal).hexdigest(),
                "主机回执或设备副本摘要不符")


def monitor(root):
    """独立监控只读主机状态，不以失联推断设备空闲，也不请求重跑。"""
    state = read_record((root / "status.json").read_bytes())
    print(json.dumps(state, ensure_ascii=False, indent=2))
    if state["state"] != "verified":
        require(state["state"] != "failed", state.get("error", "采集失败"))
        now = time.time()
        delay = now - datetime.fromisoformat(state["heartbeat"]).timestamp()
        require(-5 <= delay < 60, "心跳过期或主机时钟变化，须核对原进程与设备状态")
        if state["state"] == "collecting":
            sample = datetime.fromisoformat(state.get("lastSample", state["started"])).timestamp()
            require(-5 <= now - sample < 150, "样本时间异常或超过两个周期未更新，禁止重复启动")


def check(root):
    """心跳中断、失败和仅有原始样本的目录均不能参与验收。"""
    status = read_record((root / "status.json").read_bytes())
    require(status["state"] == "verified" and type(status["exitCode"]) is int
            and status["exitCode"] == 0 and status["finished"],
            "采集未通过 " + status.get("error", status["state"]))
    verify(root, status)
    return status


def series(smoke_out, folders):
    """核对同一台设备同一构建的预检及九套记录。不得截取、并发或拼接。"""
    prior = check(smoke_out)
    require(prior["phase"] == "business" and prior["smoke"], "缺少综合业务预检")
    seen = {prior["run"]}
    end = datetime.fromisoformat(prior["finished"])
    require(len(folders) == len(PHASES), "长测项数错误")
    for phase, folder in zip(PHASES, folders):
        item = check(folder)
        require(item["phase"] == phase and not item["smoke"] and item["apk"] == prior["apk"]
                and item["run"] not in seen, "负载、构建或运行编号不符 " + phase)
        start, finish = (datetime.fromisoformat(item[k]) for k in ("started", "finished"))
        require(end <= start < finish, "存在并发或时钟异常 " + phase)
        seen.add(item["run"])
        end = finish
        if phase == "business":
            require(item["smokeRun"] == prior["run"] and item["smokeSha256"] == prior["sha256"],
                    "综合挂机使用了不同的预检记录")


def detached(command, log):
    """Windows 脱离终端与父作业。若系统禁止独立进程则明确报错，不自动改为前台重跑。"""
    kwargs = (dict(creationflags=subprocess.CREATE_NO_WINDOW | subprocess.CREATE_BREAKAWAY_FROM_JOB)
              if os.name == "nt" else dict(start_new_session=True))
    return subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                            close_fds=True, **kwargs)


def start(args):
    """子进程自行取锁并发布状态。启动器不能将成功创建进程当作测试通过。"""
    root = args.out
    if root.exists():
        raise FileExistsError("必须使用新目录 " + str(root))
    root.parent.mkdir(parents=True, exist_ok=True)
    log = root.with_name(root.name + ".host.log")
    cmd = [sys.executable, "-B", "-u", "-X", "utf8", str(Path(__file__).resolve()), "run", *sys.argv[2:]]
    with log.open("xb") as stream:
        process = detached(cmd, stream)
    print("采集器 PID", process.pid, "状态", root / "status.json", "启动日志", log, flush=True)
    for _ in range(100):
        if process.poll() is not None:
            require(process.returncode == 0, "启动失败，请查看状态和日志")
            return
        if (root / "status.json").exists():
            status = read_record((root / "status.json").read_bytes())
            if status["pid"] == process.pid and status["state"] not in ("starting", "failed"):
                return
        time.sleep(.1)
    raise TimeoutError("尚未确认启动，须先检查进程及状态，禁止重复启动")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="mode", required=True)
    for command in ("start", "run"):
        p = commands.add_parser(command, help="独立启动" if command == "start" else "前台运行")
        p.add_argument("phase", choices=PHASES)
        p.add_argument("-s", "--serial", choices=[SERIAL], required=True)
        p.add_argument("--candidate", type=Path, required=True)
        p.add_argument("--out", type=Path, required=True)
        p.add_argument("--smoke", action="store_true")
        p.add_argument("--smoke-out", type=Path)
    commands.add_parser("status", help="只读监控").add_argument("--out", type=Path, required=True)
    commands.add_parser("check", help="离线复核单项").add_argument("--out", type=Path, required=True)
    full = commands.add_parser("series", help="离线复核预检和九项正式记录")
    full.add_argument("--smoke-out", type=Path, required=True)
    full.add_argument("--out", type=Path, nargs=len(PHASES), required=True, help="按顺序提供九个目录")
    args = parser.parse_args()
    if args.mode == "status":
        monitor(args.out)
    elif args.mode == "check":
        print("已复核", check(args.out)["run"])
    elif args.mode == "series":
        series(args.smoke_out, args.out)
        print("九项同包记录复核通过。资源趋势、功耗、崩溃及兼容性仍须单列验收。")
    elif args.smoke and args.phase not in SMOKE:
        parser.error("本项不可缩短时长")
    elif bool(args.smoke_out) != (args.phase == "business" and not args.smoke):
        parser.error("仅正式综合业务须指定 --smoke-out")
    elif args.mode == "start":
        start(args)
    else:
        Collector(args).run(args)
