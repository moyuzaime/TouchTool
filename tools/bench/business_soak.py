"""S7 真实业务挂机。仅采集已安装的隔离包。无 -s 时只离线复核，不连接设备。"""
import argparse
from collections import Counter
import csv
import gzip
import hashlib
import json
import shutil
import subprocess
import time
from pathlib import Path

import r0

TEST = "top.bogey.touch_tool.runtime.engine.BusinessSoakDeviceTest"
FIXTURE = "business-v1"
PACKAGES = (r0.PKG, r0.PKG + ".test")
CHECKS = ("imageHit", "imageMiss", "colorHit", "colorMiss", "ocrHit", "ocrMiss",
          "clicks", "swipes", "pageChecks", "dataChecks")
COUNTERS = ("cpuMs", "gc", "gcMs", "blockingGcMs", "alloc", "javaRuns", "nativeRuns", "fallbacks",
            "jniCalls", "jniBytes", "jniNs", "steps", "ops", "planHits", "compiles",
            "rustAllocated", "rustFreed", "rustAllocs")
GAUGES = ("pssKiB", "javaBytes", "nativeBytes", "rustLive", "rustPeak", "threads", "handles",
          "activeRuns", "cacheBytes", "tempTenthsC", "thermal", "frequencyKHz", "plugged", "currentUA")


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def config(smoke):
    """固定冒烟与正式负载，禁止传入更短时长。"""
    duration, restart = (120, 60) if smoke else (28800, 600)
    flags = ["-e", "suite", "business", "-e", "class", TEST, "-e", "seconds", str(duration),
             "-e", "restartSeconds", str(restart)]
    return dict(smoke=smoke, duration=duration, restartSeconds=restart, flags=flags, fixture=FIXTURE)


def identify(serial, candidate):
    """仅核实设备、构建和测试入口，不安装或改动应用。"""
    def shell(*args):
        return subprocess.check_output(["adb", "-s", serial, "shell", *args], timeout=45, encoding="utf8").strip()

    require(serial and not serial.startswith("emulator-") and shell("getprop", "ro.kernel.qemu") != "1",
            "必须指定真机")
    require(r0.RUNNER in shell("pm", "list", "instrumentation"), "隔离测试入口未安装")
    apk = {key:sha((candidate / file).read_bytes()) for key, file in zip(PACKAGES, ("app.apk", "test.apk"))}
    require(apk == r0.installed_apks(serial), "主包或测试包与候选不符")
    return dict(serial=serial, apk=apk, model=shell("getprop", "ro.product.model"),
                system=shell("getprop", "ro.build.fingerprint"), api=int(shell("getprop", "ro.build.version.sdk")))


def collect(args):
    """完整进程独占新目录，未获成功回执时保留原始文件，禁止拼接。"""
    root = args.out
    require(not root.exists() or not any(root.iterdir()), "中断或历史目录不可重用")
    identity = identify(args.serial, args.candidate)
    meta = dict(config(args.smoke), **identity)
    root.mkdir(parents=True, exist_ok=True)
    if not args.smoke:
        prior = root / "smoke"
        prior.mkdir()
        for name in ("env.json", "business.jsonl.gz"):
            shutil.copyfile(args.smoke_out / name, prior / name)
        load(prior, True, identity)
    meta["started"] = time.strftime("%Y-%m-%dT%H:%M:%S%z")
    r0.write_json(root / "env.json", meta)
    raw = root / "business.partial"
    begin = time.monotonic()
    if getattr(args, "transport", None):
        args.transport(meta["flags"], raw, root / "business.log")
    else:
        command = ["adb", "-s", args.serial, "shell", "am", "instrument", "-w", "-r", *meta["flags"], r0.RUNNER]
        ok = False
        with raw.open("x", encoding="utf8", newline="\n") as rows, (root / "business.log").open("x", encoding="utf8") as log, \
                subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf8",
                                 errors="replace") as process:
            for line in process.stdout:
                if line.startswith("INSTRUMENTATION_STATUS: r0="):
                    payload = line.partition("=")[2].strip()
                    print(payload, file=rows, flush=True)
                    # 保留异常行，在进程结束后统一判定，不打断运行中的测试。
                    try:
                        row = json.loads(payload)
                    except ValueError:
                        print("JSON 异常", file=log, flush=True)
                    else:
                        if isinstance(row, dict):
                            print(meta["serial"], row.get("kind"), row.get("targetSec"), row.get("cycles"), flush=True)
                else:
                    print(line.rstrip(), file=log, flush=True)
                    ok |= line.strip() == "OK (1 test)"
            require(process.wait() == 0 and ok, "测试未正常结束，保留本次目录并重新计时")
    elapsed = time.monotonic() - begin
    require(identify(args.serial, args.candidate) == identity, "运行期间设备或构建变化")
    data = raw.read_bytes()
    (root / "business.jsonl.gz").write_bytes(gzip.compress(data, mtime=0))
    meta.update(sha256=sha(data), finished=time.strftime("%Y-%m-%dT%H:%M:%S%z"),
                hostSeconds=elapsed)
    r0.write_json(root / "env.json", meta)


def schedule(duration, restart):
    """最后一分钟同样执行停止再启动，随后独立收尾。"""
    yield "start", 0
    for sec in range(60, duration+1, 60):
        yield "minute", sec
        if sec % restart == 0:
            yield "stop", sec
            yield "restart", sec
    yield "finish", duration


def validate(meta, rows):
    """检查同一监测进程内每个业务区间、页面和生命周期证据。"""
    order = list(schedule(meta["duration"], meta["restartSeconds"]))
    require([(r["kind"], r["targetSec"]) for r in rows] == order, "时间序列缺失、重复或乱序")
    start = previous = last_minute = rows[0]
    require(start["fixture"] == FIXTURE and start["pid"] > 0 and start["displayId"] > 0
            and start["elapsedMs"] == start["cycles"] == 0, "启动快照不符")
    minutes, costs = [], []
    for row in rows:
        kind, sec = row["kind"], row["targetSec"]
        tag = f"{kind} {sec}s "
        final = kind == "finish"
        elapsed = row["elapsedMs"]
        require(row["pid"] == start["pid"] and previous["elapsedMs"] <= elapsed
                and sec*1000 <= elapsed <= sec*1000 + (40000 if final else 10000), tag+"进程或时间异常")
        require(row["overlayType"] == "applicationPanel" and row["displayId"] == (-1 if final else start["displayId"])
                and row["overlay"] is (not final) and row["running"] is (kind not in ("stop", "finish")),
                tag+"屏幕、悬浮窗或任务状态错误")
        res = row["resources"]
        require(row["issues"] == row["lost"] == res["errors"] == 0 and row["pending"] >= 0, tag+"业务或日志异常")
        require(all(res[k] >= 0 for k in GAUGES if k not in ("currentUA", "frequencyKHz"))
                and res["pssKiB"] > 0 and res["threads"] > 0 and res["rustPeak"] >= res["rustLive"],
                tag+"资源快照不全")
        require(all(res[k] >= previous["resources"][k] >= 0 for k in COUNTERS), tag+"累计计数异常")
        device_ms = res["elapsedMs"] - start["resources"]["elapsedMs"]
        require(abs(device_ms - elapsed) <= 10000, tag+"设备快照时钟与业务计时偏离")
        if kind == "minute":
            count = row["cycles"] - last_minute["cycles"]
            samples = row["cycleMs"]
            require(count == len(samples) > 0 and all(type(v) is int and v > 0 for v in samples), tag+"循环耗时缺失")
            require(all(row[k] == count * (2 if k == "pageChecks" else 1) for k in CHECKS)
                    and row["logs"] >= count and row["simulated"] == 0, tag+"识别、实际输入或状态核对不完整")
            paths = row["paths"]
            require(all("=" in k and type(v) is int and v > 0 for k,v in paths.items()), tag+"路径计数异常")
            for name in ("visionPath", "dataPath", "visionFallback", "dataFallback"):
                require(sum(v for k,v in paths.items() if k.startswith(name+"=")) == count, tag+"业务路径不全")
            interval = elapsed - last_minute["elapsedMs"]
            require(sum(samples) <= interval, tag+"业务耗时超过分钟区间")
            item = dict(targetSec=sec, intervalMs=interval, cycles=count, cyclesPerMin=60000*count/interval,
                        p95Ms=r0.quantiles(samples)["p95"], pending=row["pending"], logs=row["logs"], simulated=row["simulated"],
                        paths=json.dumps(paths, ensure_ascii=False, sort_keys=True))
            item.update({k:row[k] for k in CHECKS})
            item.update({k:res[k] for k in GAUGES})
            item.update({k:res[k]-last_minute["resources"][k] for k in COUNTERS})
            item["cpuPct"] = 100 * item["cpuMs"] / interval
            minutes.append(item)
            costs.append(samples)
            last_minute = row
        else:
            require(row["cycles"] == previous["cycles"], tag+"停止或重启时出现额外循环")
        if kind in ("stop", "restart"):
            require(row["restartNo"] == sec // meta["restartSeconds"] and row["verified"] is True,
                    tag+"停止或重启核对未通过")
        if final:
            require(row["pending"] == res["handles"] == res["activeRuns"] == res["cacheBytes"] == 0,
                    "收尾资源未释放")
        previous = row
    return minutes, costs

def load(root, smoke, expected=None):
    """只依赖原始压缩记录与环境清单复算，正式包同时回查冒烟证据。"""
    meta = json.loads((root / "env.json").read_text("utf8"))
    require(meta["smoke"] is smoke and all(meta[k] == v for k, v in config(smoke).items()), "负载或模式不一致")
    identity = {k:meta[k] for k in ("serial", "apk", "model", "system", "api")}
    require(all(identity.values()) and not meta["serial"].startswith("emulator-")
            and set(meta["apk"]) == set(PACKAGES) and all(len(v) == 64 and all(c in "0123456789abcdef" for c in v)
                                                     for v in meta["apk"].values()), "缺少真机或 APK 摘要")
    require(expected is None or expected == identity, "设备或构建不同")
    require(meta.get("started") and meta.get("finished") and meta["hostSeconds"] >= meta["duration"], "测试中断或时长不足")
    data = gzip.decompress((root / "business.jsonl.gz").read_bytes())
    require(sha(data) == meta["sha256"], "原始样本摘要不符")
    env, *rows = map(json.loads, data.splitlines())
    require(env["kind"] == "env" and env["model"] == meta["model"] and env["api"] == meta["api"]
            and env["abi"] and env["density"] > 0 and env["heapLimit"] > 0, "环境头不符")
    if not smoke:
        prior = load(root / "smoke", True, identity)[0]
        require(all(prior["device"][k] == env[k] for k in ("abi", "density", "heapLimit")), "冒烟环境不一致")
    minutes, costs = validate(meta, rows)
    hours = []
    for offset in range(0, len(minutes), 60):
        batch = minutes[offset:offset+60]
        elapsed = sum(m["intervalMs"] for m in batch)
        counts = {k:sum(m[k] for m in batch) for k in ("cycles", "logs", *CHECKS, *COUNTERS)}
        trends = {k:r0.quantiles(m[k] for m in batch) for k in (*GAUGES, "pending", "cpuPct")
                  if k != "currentUA"}
        # 每个完整循环独立参与分位数，不能合并分钟 P95。
        samples = r0.quantiles(ms for group in costs[offset:offset+60] for ms in group)
        paths = Counter()
        for m in batch:
            paths.update(json.loads(m["paths"]))
        hours.append(dict(paths=dict(paths), hour=len(hours)+1, minutes=len(batch), elapsedMs=elapsed, totals=counts,
                          cyclesPerMin=60000*counts["cycles"]/elapsed, cycleMs=samples, resources=trends))
    summary = dict(device=env, serial=meta["serial"], apk=meta["apk"], smoke=smoke, minutes=len(minutes),
                   restarts=meta["duration"]//meta["restartSeconds"], cycles=rows[-1]["cycles"],
                   hours=hours, start=rows[0], finish=rows[-1])
    return summary, minutes, [r for r in rows if r["kind"] != "minute"]


def report(root, smoke):
    summary, minutes, events = load(root, smoke)
    r0.write_json(root / "summary.json", summary)
    r0.write_json(root / "lifecycle.json", events)
    with (root / "minutes.csv").open("w", encoding="utf8", newline="") as fp:
        writer = csv.DictWriter(fp, fieldnames=list(minutes[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(minutes)
    print("冒烟" if smoke else "正式", summary["minutes"], "分钟", summary["cycles"], "轮",
          summary["restarts"], "次重启。请复核资源趋势及系统异常。")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--candidate", type=Path, help="包含 app.apk 与 test.apk 的候选目录")
    parser.add_argument("--smoke", action="store_true", help="120 秒冒烟，离线复核同样需指定")
    parser.add_argument("--smoke-out", type=Path, help="正式采集前同一候选的已完成冒烟目录")
    args = parser.parse_args()
    if args.serial:
        if not args.candidate or (not args.smoke and not args.smoke_out):
            parser.error("真机采集请指定候选目录，正式运行另需 --smoke-out")
        with r0.device_guard(args.serial):
            collect(args)
    report(args.out, args.smoke)
