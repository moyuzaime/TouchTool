"""P13 长测。短跑仅验证执行链，正式检查点和短跑结果始终分开。"""
import argparse
import hashlib
import json
import re
import shutil
import statistics
import subprocess
import time
from pathlib import Path

from vision import APP, DIR

DURATIONS = dict(fixed=1800, absent=1800, multiple=3600, track=3600, dual=3600, evict=7200, idle=28800)
TEST = "top.bogey.touch_tool.service.display.VisionEnduranceDeviceTest"
SERVICE = APP + "/com.google.android.accessibility.selecttospeak.SelectToSpeakService"


def exit_events(call):
    """只保存调试包退出时间、PID 和原因，排除系统描述与堆栈中的用户信息。"""
    data = call("shell", "dumpsys", "activity", "exit-info", APP).decode(errors="replace")
    events = []
    for block in data.split("ApplicationExitInfo #")[1:]:
        stamp = re.search(r"timestamp=(\S+ \S+) pid=(\d+)", block)
        cause = re.search(r"process=(\S+) reason=(\d+) \(([^)]+)\)", block)
        if stamp and cause and (cause[1] == APP or cause[1].startswith(APP + ":")):
            events.append(dict(time=stamp[1], pid=int(stamp[2]), reason=int(cause[2]), label=cause[3]))
    return events


def summarize(raw, scene, short_run):
    """校验单调时钟、累计帧数、每分钟覆盖和两端速度变化。"""
    rows = [json.loads(line) for line in raw.splitlines()]
    duration = 8 if short_run else DURATIONS[scene]
    if not rows or rows[0][0] != "start" or rows[-1][0] != "end" or rows[-1][2] < duration * 1000:
        raise ValueError("时长不足或结束标志缺失")
    if any(rows[0][2:6]) or any(row[0] != "minute" for row in rows[1:-1]):
        raise ValueError("检查点顺序或起始计数异常")
    for a, b in zip(rows, rows[1:]):
        if (not 0 <= b[2] - a[2] == b[5] <= 75000 or b[3]-a[3] != b[12]
                or b[4] != (2 if scene == "dual" else 1)*b[3]
                or (b[0] == "minute" and (b[5] < 60000 or not b[12]))
                or (b[12] and not 0 < b[13] <= b[14] <= b[15])):
            raise ValueError("检查点或帧数异常")
    if scene == "evict" and (rows[-1][17] < rows[-1][3] or not 0 < rows[-1][18] <= 32*1024*1024):
        raise ValueError("淘汰计数或模板缓存预算异常")
    if not short_run and len(rows) < duration // 60 + 1:
        raise ValueError("分钟覆盖不足")
    sample = [row for row in rows if row[12] and (short_run or row[5] >= 50000)]
    if not sample:
        raise ValueError("空样本")
    def median(values):
        return statistics.median(x[13] for x in values) / 1e6
    def window(values):
        return {name: statistics.median(x[i] for x in values) / unit for name, i, unit in (
            ("minuteP95Ms", 14, 1e6), ("pssMiB", 7, 1024), ("javaMiB", 8, 1048576),
            ("nativeMiB", 9, 1048576), ("batteryC", 10, 10))}
    return dict(scene=scene, shortRun=short_run, rawSha256=hashlib.sha256(raw).hexdigest(),
                seconds=rows[-1][2]/1000, loops=rows[-1][3], frames=rows[-1][4],
                cpuPercent=sum(x[6] for x in rows[1:])*100 / rows[-1][2],
                peakPssKiB=max(x[7] for x in rows), peakJavaBytes=max(x[8] for x in rows),
                peakNativeBytes=max(x[9] for x in rows), maxBatteryC=max(x[10] for x in rows)/10,
                maxThermal=max(x[11] for x in rows), startMedianMs=median(sample[:5]),
                endMedianMs=median(sample[-5:]), firstWindow=window(sample[:5]), lastWindow=window(sample[-5:]),
                gcCount=int(rows[-1][16])-int(rows[0][16]), checkpoints=rows)


def execute(serial, scenes, short_run):
    """只恢复执行前已启用的本应用服务。测试设备断开时保留最后一份本地检查点。"""
    adb = [shutil.which("adb") or r"D:\AndroidDev\sdk\platform-tools\adb.exe", "-s", serial]
    def call(*args):
        return subprocess.check_output([*adb, *args], timeout=30)
    if serial.startswith("emulator-") or call("shell", "getprop", "ro.kernel.qemu").strip() == b"1":
        raise ValueError("需要真机")
    def enabled():
        return call("shell", "settings", "get", "secure", "enabled_accessibility_services").decode().strip()
    original = enabled().split(":")
    def restore():
        services = enabled()
        if SERVICE in original and SERVICE not in services.split(":") and services != "null":
            call("shell", "settings", "put", "secure", "enabled_accessibility_services", services+":"+SERVICE)
    folder = DIR / ("endurance-smoke" if short_run else "endurance")
    folder.mkdir(parents=True, exist_ok=True)
    for scene in scenes:
        if scene == "dual" and SERVICE not in original:
            raise ValueError("双屏长测需要已开启的 TouchTool 无障碍")
        command = [*adb, "shell", "am", "instrument", "-w", "-e", "class", TEST,
                   "-e", "visionEndurance", scene, "-e", "shortRun", str(short_run).lower(),
                   "-e", "displayShizuku", "true", APP+".test/androidx.test.runner.AndroidJUnitRunner"]
        name = folder / scene
        if not short_run and name.with_suffix(".json").exists():
            archive = folder / ("previous-" + str(time.time_ns()))
            archive.mkdir()
            for ext in (".json", ".jsonl", ".log", ".partial"):
                prior = name.with_suffix(ext)
                if prior.is_file():
                    prior.rename(archive / prior.name)
        frequency = []
        before = exit_events(call)
        missing_polls = 0
        with name.with_suffix(".log").open("wb") as stream:
            job = subprocess.Popen(command, stdout=stream, stderr=subprocess.STDOUT)
            try:
                if scene == "dual":
                    time.sleep(3)
                    restore()
                while job.poll() is None:
                    try:
                        job.wait(timeout=60)
                    except subprocess.TimeoutExpired:
                        try:
                            clocks = call("shell", "cat /sys/devices/system/cpu/cpufreq/policy*/scaling_cur_freq")
                            partial = call("exec-out", "run-as", APP, "cat", "cache/vision-endurance.jsonl")
                        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
                            # 不因一次主机采集失败丢弃仍在真机持续运行的测试。
                            missing_polls += 1
                            continue
                        frequency.append([int(time.time()), [int(x) for x in clocks.split() if x.isdigit()]])
                        name.with_suffix(".partial").write_bytes(partial)
                        print(scene, partial.splitlines()[-1].decode(), flush=True)
            finally:
                restore()
        if job.returncode or "OK (1 test)" not in name.with_suffix(".log").read_text(encoding="utf-8", errors="replace"):
            raise RuntimeError(name.with_suffix(".log").read_text(encoding="utf-8",errors="replace")[:1500])
        raw = call("exec-out", "run-as", APP, "cat", "cache/vision-endurance.jsonl")
        name.with_suffix(".jsonl").write_bytes(raw)
        result = summarize(raw, scene, short_run)
        result["model"] = call("shell", "getprop", "ro.product.model").decode().strip()
        result["clusterKHz"] = frequency
        result["missingPolls"] = missing_polls
        after = exit_events(call)
        result["exitInfoAvailable"] = bool(before and after)
        result["newExits"] = [event for event in after if event not in before]
        result["build"] = next(x.strip() for x in call("shell", "dumpsys", "package", APP).decode().splitlines()
                               if "versionName=" in x)
        name.with_suffix(".json").write_text(json.dumps(result, indent=2), encoding="utf-8")
        if any(event["reason"] in (4, 5, 6) for event in result["newExits"]):
            raise RuntimeError("长测期间发现崩溃或 ANR，请检查 " + scene)
        print(scene, result["seconds"], result["loops"], "loops", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", required=True)
    parser.add_argument("--smoke", action="store_true")
    parser.add_argument("scenes", nargs="+", choices=tuple(DURATIONS))
    args = parser.parse_args()
    execute(args.serial, args.scenes, args.smoke)
