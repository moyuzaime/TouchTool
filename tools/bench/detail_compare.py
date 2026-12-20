"""T11 日志优化专项。对照原始与优化两种关闭路径，按相同分位数计算附加开销。"""
import argparse
import gzip
import hashlib
import json
import time
from pathlib import Path

import r0
from r22_pressure import load_install, verify_install

MODES = ("oldOff", "oldOn", "fastOn", "fastOff")


def _count(row, name, minimum=0, maximum=None):
    """JSON 布尔值与数值字符串不能代替计数。"""
    value = row.get(name)
    if type(value) is not int or value < minimum or (maximum is not None and value > maximum):
        raise ValueError("无效计数 " + name)
    return value


def _source(env, header):
    """R22 两个进程使用同一对隔离 APK，避免跨安装采样。"""
    hashes = env.get("apk")
    if not isinstance(hashes, dict) or set(hashes) != {r0.PKG, r0.PKG + ".test"}:
        raise ValueError("缺少完整的应用和测试包摘要")
    if any(not isinstance(v, str) or len(v) != 64 or set(v) - set("0123456789abcdef") for v in hashes.values()):
        raise ValueError("安装包摘要格式错误")
    if not env.get("serial") or not env.get("model") or env["model"] != header.get("model"):
        raise ValueError("采样设备信息不一致")
    return env["serial"], env["model"], hashes


def _clean(row, version):
    """写入故障、排空失败和丢失均无法作为正常样本验收。"""
    if version == 2:
        _count(row, "pending", 0, 0)
        _count(row, "pendingBytes", 0, 0)
    if version == 2 or row["kind"] == "detail":
        _count(row, "writeErrors", 0, 0)
        _count(row, "lost", 0, 0)


def _validate(rows, rust, rounds, short_rounds, order, version):
    """独立核对无探针、挂窗、四组扩展样本的时序与读回。"""
    expected = []
    for n in (50, 1000):
        count = (short_rounds or rounds) if n == 50 else rounds
        expected.extend((n, i, MODES[(i + (j if order == 0 else 3 - j)) % 4], False)
                        for i in range(-2, count) for j in range(4))
        expected.extend((n, i, "fastOn", True) for i in range(3))
    fixtures = [("loop", 100, 100), ("mutable-image", 1, 1), ("child", 1, 3), ("parallel", 1, 5)]
    if len(rows) != len(expected) + len(fixtures):
        raise ValueError("样本总量不完整")
    pids = set()
    main = []
    for r, (n, i, mode, live) in zip(rows, expected):
        if (r.get("kind") != "detail" or r.get("engine") != ("RUST_VM" if rust else "JAVA")
                or r.get("probe") is not live or r.get("live") is not live
                or _count(r, "n") != n or _count(r, "round", -2) != i
                or r.get("fast") is not mode.startswith("fast")
                or r.get("case") != ("original" if mode.endswith("On") else "off")):
            raise ValueError("实际引擎或采样顺序不符")
        pids.add(_count(r, "pid", 1))
        _clean(r, version)
        _count(r, "queuePeak", 0, 64)
        _count(r, "bytesPeak", 0, 262144)
        _count(r, "alloc")
        _count(r, "gc")
        on = mode.endswith("On")
        if (_count(r, "logs") != (n + 2 if on else 0)
                or _count(r, "unchanged", n if mode == "fastOn" else 0) > (n + 1 if mode == "fastOn" else 0)):
            raise ValueError("根记录或跳写数错误")
        returned = _count(r, "returnNs", 1)
        committed = _count(r, "committedNs", returned)
        readable = _count(r, "readableNs", committed)
        if version == 2:
            _count(r, "timing", 2, 2)
            _count(r, "readCheckNs", 1, readable - committed)
        if not live:
            main.append(dict(r, mode=mode))
        _count(r, "drainNs", 0, committed)
    for r, fixture in zip(rows[-len(fixtures):], fixtures):
        if r.get("kind") != "fixture" or (r.get("case"), _count(r, "logs"), _count(r, "total")) != fixture:
            raise ValueError("扩展夹具读回不符")
        _clean(r, version)
    if len(pids) != 1:
        raise ValueError("单次采样混入多个进程")
    return main, pids.pop()


def _allocation_bounds(samples):
    """ART 零增量视为未知非负值。最近秩中位数的两端分别把未知值置零或排到末尾。"""
    values = sorted(r["alloc"] for r in samples)
    rank = (len(values) + 1) // 2
    zeros = values.count(0)
    return dict(unknown=zeros, lower=values[rank - 1],
                upper=values[rank + zeros - 1] if rank + zeros <= len(values) else None)


def _allocation_target(stats, noise=4096):
    """附加量取最坏的开关组合。分母接近噪声、上端缺界或保守降幅不足时均不通过。"""
    def additional(prefix):
        on = stats[prefix + "On"]["allocationP50"]
        off = stats[prefix + "Off"]["allocationP50"]
        return dict(lower=None if off["upper"] is None else on["lower"] - off["upper"],
                    upper=None if on["upper"] is None else on["upper"] - off["lower"])

    old, fast = additional("old"), additional("fast")
    result = dict(old=old, fast=fast, minReductionPct=None, target=False)
    if None in (*old.values(), *fast.values()) or old["lower"] <= noise:
        return result
    # 优化附加量若为负，原开销越大，对应的百分比改善越接近 100%。
    denominator = old["lower"] if fast["upper"] >= 0 else old["upper"]
    result.update(minReductionPct=round(100 * (1 - fast["upper"] / denominator), 2),
                  target=fast["upper"] * 10 <= denominator * 7)
    return result


def analyze(folder, rounds, rust=False, short_rounds=None, require_r22=False, install=None, *, publish=True):
    """确认样本顺序、读回、资源释放和失败记录。关闭路径单独作退化检查。"""
    result = {}
    pids = set()
    source = version = None
    for order in range(2):
        root = folder / str(order)
        path = root / "detail.jsonl"
        if path.with_suffix(".partial").exists() or path.is_file() == path.with_suffix(".jsonl.gz").is_file():
            raise ValueError("存在残缺、缺失或重复原始样本")
        data = path.read_bytes() if path.is_file() else gzip.decompress(path.with_suffix(".jsonl.gz").read_bytes())
        env = json.loads((root / "detail-env.json").read_text("utf8"))
        if hashlib.sha256(data).hexdigest() != env["sha256"]:
            raise ValueError("原始记录哈希不符")
        rows = [json.loads(line) for line in data.splitlines()]
        if not rows or rows[0].get("kind") != "env":
            raise ValueError("环境缺失")
        header = rows.pop(0)
        verify_install(env, install)
        current = 2 if ("apk" in env or any("timing" in r or "pending" in r for r in rows)) else 1
        if (version is not None and current != version) or (require_r22 and current != 2):
            raise ValueError("不能混用或冒用旧版计时")
        version = current
        if version == 2:
            actual = _source(env, header)
            if source is not None and actual != source:
                raise ValueError("两次采样的设备或 APK 不一致")
            source = actual
        main, pid = _validate(rows, rust, rounds, short_rounds, order, version)
        if pid in pids:
            raise ValueError("应使用两个独立进程")
        pids.add(pid)
        for n in (50, 1000):
            stats = {}
            for m in MODES:
                samples = [r for r in main if r["round"] >= 0 and r["n"] == n and r["mode"] == m]
                stats[m] = {k: r0.quantiles(r[k] for r in samples)
                            for k in ("committedNs", "returnNs", "readableNs", "alloc", "gc", "drainNs",
                                      "bytesPeak", "queuePeak", "unchanged")}
                if version == 2:
                    stats[m]["allocationP50"] = _allocation_bounds(samples)
                    stats[m]["readCheckNs"] = r0.quantiles(r["readCheckNs"] for r in samples)
                    stats[m]["afterReturnNs"] = r0.quantiles(r["committedNs"] - r["returnNs"] for r in samples)
            delta = {}
            reductions = []
            for metric, q in (("committedNs", "p50"), ("committedNs", "p95"), ("alloc", "p50")):
                def additional(prefix):
                    return stats[prefix + "On"][metric][q] - stats[prefix + "Off"][metric][q]
                old, fast = additional("old"), additional("fast")
                noise = 100000 if metric == "committedNs" else 4096
                change = round(100 * (1 - fast / old), 2) if old > noise else None
                reductions.append(old > noise and fast * 10 <= old * 7)
                reference = stats["oldOff"][metric][q]
                off = round(100 * (stats["fastOff"][metric][q] / reference - 1), 2) if reference > 0 else None
                delta[metric + q] = dict(old=old, fast=fast, reductionPct=change, disabledPct=off)
            result[f"{order}/{n}"] = dict(stats=stats, delta=delta)
            if version == 2:
                result[f"{order}/{n}"]["timing"] = 2
                bounds = result[f"{order}/{n}"]["allocationBounds"] = _allocation_target(stats)
                result[f"{order}/{n}"]["overheadTarget"] = rounds >= 30 and all(reductions) and bounds["target"]
            print(order, n, delta)
    if publish:
        r0.write_json(folder / "summary.json", result)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--rounds", type=int, default=30)
    parser.add_argument("--rust", action="store_true")
    parser.add_argument("--r22", action="store_true", help="离线只接受独立计时及同一对 APK 的 R22 样本")
    parser.add_argument("--short-rounds", type=int)
    parser.add_argument("--manifest", type=Path, help="核对其他 R22 套件共用的 K70 安装清单")
    opt = parser.parse_args()
    if opt.rounds < 1 or (opt.short_rounds is not None and opt.short_rounds < opt.rounds):
        parser.error("短链次数不可低于长链，均应为正数")
    install = load_install(opt.manifest) if opt.manifest else None
    if opt.serial:
        if install and opt.serial != install["serial"]:
            parser.error("设备与安装清单不符")
        r0.SUITES["detail"] = "perf.DetailLogBenchTest"
        with r0.device_guard(opt.serial):
            apk = install["sha256"] if install else r0.installed_apks(opt.serial)
            for i in range(2):
                time.sleep(3)
                r0.run(argparse.Namespace(serial=opt.serial, suite="detail", rounds=opt.rounds, apk=apk,
                                          seconds=0, short_rounds=opt.short_rounds,
                                          only=("rust" if opt.rust else "fast") + str(i), out=opt.out / str(i)))
    analyze(opt.out, opt.rounds, opt.rust, opt.short_rounds, opt.r22 or bool(opt.serial), install)
