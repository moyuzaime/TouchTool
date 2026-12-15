"""使用项目 NDK 编译独立 ARM64 计算基准，结果和 APK 对照分别归档。"""
import argparse
import collections
import csv
import hashlib
import json
import os
import re
import statistics
import subprocess
import time
import uuid
from pathlib import Path

from vision import DIR, quantile


def run(serial, sdk):
    """仅向选定的 ARM64 真机部署临时可执行文件。"""
    version = re.search(r'ndkVersion\s*=\s*"([^"]+)"',
                        Path("AndroidBuildConfig/common.versions.toml").read_text(encoding="utf-8"))[1]
    host = "windows-x86_64" if os.name == "nt" else "linux-x86_64"
    llvm = sdk / "ndk" / version / "toolchains/llvm/prebuilt" / host / "bin"
    exe = ".exe" if os.name == "nt" else ""
    adb = [sdk / "platform-tools" / ("adb" + exe), "-s", serial]

    def shell(*command):
        return subprocess.check_output([*adb, "shell", *command]).decode().strip()

    def environment():
        return [time.time_ns() // 1000000, shell("dumpsys", "battery", "|", "grep", "temperature"),
                shell("dumpsys", "thermalservice", "|", "grep", "'Thermal Status'", "|", "head -1")]

    if serial.startswith("emulator-") or shell("getprop", "ro.product.cpu.abi") != "arm64-v8a":
        raise RuntimeError("必须使用 ARM64 真机")
    DIR.mkdir(parents=True, exist_ok=True)
    report = dict(model=shell("getprop", "ro.product.model"), sdk=shell("getprop", "ro.build.version.sdk"),
                  ndk=version, seed=20261216, cases=10000, large=[8193, 4321], builds={})
    for name, flags in [("debug", ["-O1", "-g"]), ("optimized", ["-O3", "-DNDEBUG", "-march=armv8-a+simd+crypto",
                                                                     "-mtune=cortex-a76", "-funroll-loops"])]:
        path = DIR / ("kernel-" + name)
        build = subprocess.run([llvm / ("clang++" + exe), "--target=aarch64-linux-android24", "-std=c++20",
                                "-Iapp/src/main/cpp", "-Rpass=loop-vectorize", "-static-libstdc++", *flags,
                                "tools/bench/vision_kernels.cpp", "-o", path], stderr=subprocess.PIPE, check=True)
        (DIR / (name + "-compiler.txt")).write_bytes(build.stderr)
        vectorized = build.stderr.count(b"remark: vectorized loop")
        if name == "optimized" and vectorized < 2:
            raise RuntimeError("未确认编译器向量化")
        temp = "/data/local/tmp/vision-" + uuid.uuid4().hex
        subprocess.run([*adb, "push", path, temp], check=True)
        try:
            shell("chmod", "700", temp)
            start = environment()
            raw = subprocess.check_output([*adb, "exec-out", temp])
            end = environment()
        finally:
            shell("rm", temp)
        rows = raw.decode().splitlines()
        tag, dot, rss, cpu = rows.pop().split(",")
        if tag != "end":
            raise ValueError("设备未完成所有逐项校验")
        (DIR / (name + "-kernel.csv")).write_text("\n".join(rows) + "\n", encoding="utf-8")
        times = collections.defaultdict(list)
        for row in csv.DictReader(rows):
            times[row["scene"], row["mode"]].append((int(row["round"]), int(row["ns"])))
        modes = ["scalar", "compiler", "neon"] + (["dot"] if int(dot) else [])
        timing = []
        for scene, count in [("127x17", 1000), ("641x359", 100)]:
            for mode in modes:
                values = times[scene, mode]
                if collections.Counter(r for r, _ in values) != dict.fromkeys(range(3), count):
                    raise ValueError("计时次数不完整")
                ns = [n for _, n in values]
                item = dict(scene=scene, mode=mode, n=len(ns), mean=statistics.mean(ns)/1e6,
                            maximum=max(ns)/1e6, perSecond=1e9/statistics.mean(ns))
                for pct in (50, 90, 95, 99):
                    item[f"p{pct}"] = quantile(ns, pct)/1e6
                timing.append(item)
                print(name, scene, mode, round(item["p50"], 5), round(item["p95"], 5))
        report["builds"][name] = dict(flags=flags, compilerVectorizedLoops=vectorized, dot=bool(int(dot)),
                                      start=start, end=end, peakKiB=int(rss), cpuMs=int(cpu),
                                      sha256=hashlib.sha256(raw).hexdigest(), timing=timing)
    (DIR / "kernels-summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("-s", "--serial", required=True)
    parser.add_argument("--sdk", type=Path, default=os.environ.get("ANDROID_HOME", r"D:\AndroidDev\sdk"))
    args = parser.parse_args()
    run(args.serial, args.sdk)
