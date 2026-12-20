"""R22 隔离 Release 瘦身复核。只读取本机文件，区分 APK 实物、静态报告和 K70 短测。"""
import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile

# 旧版 bench 模块用脚本目录下的绝对导入。
if __package__:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
import apk_bridge
import apk_probe
import apk_size
import r0
from r16_freeze import PKG, ROOT, canonical, manifest, parse, require, sha, unique

if __package__:
    sys.path.pop(0)

PAIR = ("baseline", "candidate")
HISTORICAL = ROOT / "docs/reports/performance/R15/v31"


def read(path):
    return json.loads(Path(path).read_bytes().decode("utf-8-sig"), object_pairs_hook=unique)


def digest(value):
    return isinstance(value, str) and re.fullmatch("[a-f0-9]{64}", value)


def raw_log(root, name):
    """归档和原始记录不得混选或带中断文件。"""
    paths = [root / name, root / (name + ".gz")]
    matches = [p for p in paths if p.is_file()]
    require(len(matches) == 1 and not (root / (Path(name).stem + ".partial")).exists(), "记录缺失、重复或中断 " + name)
    data = matches[0].read_bytes()
    return gzip.decompress(data) if matches[0] == paths[1] else data


def verify_run(folder, pair, history):
    """按标签匹配唯一安装记录，成功用例还需绑定原始动作流的两包摘要。"""
    info = manifest((folder / "manifest.json").read_bytes())
    require(info["sha256"] == {PKG: pair["app.apk"], PKG + ".test": pair["test.apk"]}, "短测安装摘要错配")
    raw = raw_log(folder, "contracts.log")
    parse(raw, 1, 245)
    registry = apk_probe.action_contracts
    header, actions = registry.read_log(raw, dict(apk=pair["app.apk"], testApk=pair["test.apk"]))
    _, reference = registry.read_log(gzip.decompress(apk_probe.REFERENCE.read_bytes()))
    groups, entries, _ = registry.catalog()
    registry.validate(actions, groups, entries)
    require(header["package"] == PKG and canonical(actions) == canonical(reference), "动作/针脚结构漂移")
    logs = {"contracts": sha(raw)}
    tests = 1
    for name, cases in (("probe", apk_probe.CASES), ("legacy", apk_probe.HISTORY)):
        if not history and name == "legacy":
            require(not any((folder / f).exists() for f in ("legacy.log", "legacy.log.gz", "legacy.partial")),
                    "已有旧任务记录，不能略过")
            continue
        data = raw_log(folder, name + ".log")
        parse(data, len(cases), sum(map(len, cases.values())))
        tests += apk_probe.verify_stream(data, cases)
        logs[name] = sha(data)
    return dict(system=info["system"], sdk=header["sdk"], logs=logs, actions=len(actions),
                tests=tests, legacy="passed" if history else "not_run")


def signer(path, sdk):
    """只使用 SDK 自带的验签工具核对完整签名证书摘要。"""
    java = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
    result = subprocess.run([java, "-jar", str(sdk / "lib/apksigner.jar"), "verify", "--print-certs", str(path)],
                            check=True, capture_output=True, timeout=120)
    certs = re.findall(r"^(?:Signer #\d+|V\d+(?:\.\d+)? Signer:) certificate SHA-256 digest: ([a-f0-9]{64})\s*$",
                       result.stdout.decode("utf8", "replace"), re.M)
    require(len(set(certs)) == 1, "签名者不唯一或未检出 " + str(path))
    return certs[0]


def verify_mapping(app, mapping):
    """重算 R8 正文摘要并绑定到候选 DEX 的 pg-map-id，避免相邻构建的映射误配。"""
    with mapping.open("rb") as stream:
        header = []
        for _ in range(32):
            line = stream.readline(4096)
            if not line.startswith(b"# "):
                break
            header.append(line)
            if line.startswith(b"# pg_map_hash:"):
                break
        whole = hashlib.sha256(b"".join(header))
        body = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            body.update(chunk)
            whole.update(chunk)
    expected = body.hexdigest().encode()
    lines = b"".join(header).splitlines()
    require(b"# pg_map_hash: SHA-256 " + expected in lines and b"# pg_map_id: " + expected in lines,
            "R8 映射正文或版本标识不符")
    with zipfile.ZipFile(app) as archive:
        ids = {match for name in archive.namelist() if apk_size.DEX.fullmatch(name)
               for match in re.findall(rb'~~R8\{[^}]*"pg-map-id":"([0-9a-f]+)"', archive.read(name))}
    require(ids == {expected}, "R8 映射与候选 DEX 不符")
    return whole.hexdigest()


def artifacts(packages, roots, mapping, sdk=None):
    """核对两组原始双包、跨包依赖和启动类。输出沿用 R16 的 digests/bridges 结构。"""
    digests, bridges, signers = {}, {}, set()
    for key, root in zip(PAIR, roots, strict=True):
        paths = {name: root / name for name in ("app.apk", "test.apk")}
        actual = apk_size.sizes(paths["app.apk"])
        require(canonical(actual) == canonical({k: packages[key][k] for k in actual}), "包内分项或摘要错配 " + key)
        digests[key] = {"app.apk": actual["sha256"], "test.apk": sha(paths["test.apk"].read_bytes())}
        if sdk:
            signers.update(signer(path, sdk) for path in paths.values())
        app_defs, test_defs = {}, {}
        host = apk_bridge.inventory(paths["app.apk"], app_defs)
        tests = apk_bridge.inventory(paths["test.apk"], test_defs)
        if key == "baseline":
            base = host
        result = apk_bridge.compare(base, host, tests)
        bridges[key] = dict(host=result["host"], tests=result["test"], missingTypes=result["missing"],
                            missingResources=len(result["missingResourceFields"]),
                            missingRegistrars=apk_bridge.missing_registrars(app_defs, test_defs),
                            missingStartup=apk_bridge.missing_startup(app_defs))
    require(len(signers) <= 1, "两组主包、测试包签名不一致")
    digests["candidate"]["mapping.txt"] = verify_mapping(roots[1] / "app.apk", mapping)
    return dict(digests=digests, bridges=bridges, signerSha256=next(iter(signers), None))


def package(item, hashes, name):
    """静态产物约束。原位加载和压缩安装的成本单列，不推算实际安装占用。"""
    require(digest(item["sha256"]) and hashes["app.apk"] == item["sha256"], "主包摘要错误 " + name)
    require(item["package"] == (PKG if name in PAIR else "top.bogey.touch_tool") and
            item["zipAligned16k"] is True and type(item["extractNativeLibs"]) is bool, "包名或对齐错误 " + name)
    groups = item["groups"]
    require(set(groups) == set(apk_size.GROUPS) and all(
        type(group[k]) is int and group[k] >= 0 for group in groups.values() for k in ("count", "packed", "unpacked"))
        and type(item["containerBytes"]) is int and item["containerBytes"] > 0 and
        sum(g["packed"] for g in groups.values()) + item["containerBytes"] == item["bytes"], "包体分项不符 " + name)
    require(all(re.fullmatch("[0-9a-f]+", item["buildIds"].get(lib) or "") for lib in apk_size.OWN), "缺少 Build ID")
    members = item["members"]
    libs = {path.removeprefix(apk_size.ABI): row for path, row in members.items() if path.startswith(apk_size.ABI)}
    models = [path for path in members if path.startswith("assets/mlkit_barcode_models/")]
    require(set(apk_size.OWN).issubset(libs) and len(libs) == groups["native"]["count"]
            and len(models) >= 3 and all(digest(row["sha256"]) for row in members.values())
            and all(sum(lib[field] for lib in libs.values()) == groups["native"][field]
                    for field in ("packed", "unpacked")), "原生库或离线模型不完整 " + name)
    require(item["extractNativeLibs"] or all(lib["method"] == 0 for lib in libs.values()), "未解压的库不能压缩")
    declarations = item["contracts"]
    require(declarations["missing"] == [] and declarations["actions"] == 242 and declarations["pins"] == 42
            and declarations["cards"] > 0 and declarations["entries"] >= 242
            and all(declarations[k]["count"] > 0 and digest(declarations[k]["sha256"])
                    for k in ("nativeMethods", "modelFields", "scriptMethods")), "静态入口缺失 " + name)
    if name in PAIR:
        require(digest(hashes["test.apk"]) and declarations["omittedBenchProbes"] == [], "测试 APK 或计量入口缺失")
    return dict(sha256=item["sha256"], size=item["bytes"], libs={k: v["unpacked"] for k, v in libs.items()})


def comparison(size, evidence):
    """重算静态差异，忽略旧试验中单独存档的失败组，禁止用错候选或混用映射。"""
    require(size["reference"] == "baseline", "需要 baseline 作为参考包")
    packages = size["packages"]
    builds = {key: package(packages[key], evidence["digests"][key], key) for key in PAIR}
    require(digest(evidence["digests"]["candidate"]["mapping.txt"]), "候选缺少 R8 映射摘要")
    require(builds["baseline"]["sha256"] != builds["candidate"]["sha256"], "相同主包不能当作候选")
    for key in PAIR:
        bridge = evidence["bridges"][key]
        require(bridge["host"] > 0 and bridge["tests"] > 0 and bridge["missingTypes"] == []
                and bridge["missingResources"] == 0 and bridge["missingRegistrars"] == []
                and bridge["missingStartup"] == [], "跨包依赖或反射入口缺失 " + key)
    base, candidate = (packages[key] for key in PAIR)
    delta = apk_size.comparison(base, candidate)
    require(canonical(size["deltas"]["candidate"]) == canonical(delta), "体积或契约对照不符")
    require(delta["sameLibrariesAndModels"] and delta["sameDeclaredContracts"]
            and base["buildIds"] == candidate["buildIds"], "候选改变离线内容或执行契约")
    ordinary = packages.get("ordinary")
    if ordinary:
        ordinary_pair = evidence["digests"].get("ordinary", {"app.apk": ordinary["sha256"]})
        package(ordinary, ordinary_pair, "ordinary")
        require(canonical(apk_size.comparison(base, ordinary)) == canonical(size["deltas"]["ordinary"]),
                "普通包对照不符")
    return builds, dict(delta=delta, savedPct=round(-100 * delta["bytes"] / base["bytes"], 3),
                        withinPair4MiB=delta["bytes"] <= 4 * 1024 ** 2,
                        extractedSoBytes={k: sum(builds[k]["libs"].values()) if packages[k]["extractNativeLibs"]
                                          else 0 for k in PAIR},
                        ordinaryBytes=ordinary["bytes"] if ordinary else None)


def cold(folder, builds, first, last, repeats=None):
    """正反两批逐轮复核。按每批预热后全部有效样本取 P95，不合并不同批次的试验。"""
    env = read(folder / "env.json")
    apk_probe.check_device(env)
    n = env["repeats"]
    require(type(n) is int and n >= 2 and n % 2 == 0 and (not repeats or n == repeats)
            and list(env["builds"]) == list(builds) and canonical(env["builds"]) == canonical(builds),
            "冷启次序、样本量或安装包不符")
    data = raw_log(folder, "cold.jsonl")
    rows = [json.loads(line, object_pairs_hook=unique) for line in data.splitlines()]
    expected = [[key, batch, i] for batch, order in enumerate((builds, reversed(builds)))
                for key in order for i in range(-1, n // 2)]
    require(canonical([[r["group"], r["batch"], r["index"]] for r in rows]) == canonical(expected)
            and all(type(r[k]) is int and r[k] > 0 for r in rows for k in ("TotalTime", "WaitTime", "temperature")),
            "冷启记录乱序、缺失或重复")
    samples = {name: {k: r0.quantiles(r[k] for r in rows if r["group"] == name and r["index"] >= 0)
                      for k in ("TotalTime", "WaitTime", "temperature")} for name in builds}
    a, b = (samples[name]["TotalTime"]["p95"] for name in (first, last))
    return dict(sha256=sha(data), repeats=n, samples=samples, deltaPct=round(100 * (b / a - 1), 3),
                p95Within5Pct=b * 100 <= a * 105)


def history():
    """首批超预算与扩样记录分别保存。R0 只取与候选同口径的 A 组体积参考。"""
    frozen = read(HISTORICAL / "frozen.json")
    builds = {k: frozen[k if k != "E" else "candidate"]["apk"] for k in "ABE"}
    return dict(reference=builds["A"], first=cold(HISTORICAL / "cold", builds, "A", "E", 20),
                expanded=cold(HISTORICAL / "cold40", {k: builds[k] for k in "EAB"}, "A", "E", 40))


def verify(size, evidence=None, *, runs=None, files=None, mapping=None, sdk=None, cold_dir=None, legacy=True):
    """只读复核。无安装回传或签名证据时保留缺测项，未做复查的历史映射仅保留摘要。"""
    size = read(size)
    previous_report = read(evidence) if evidence else {}
    record = previous_report.get("evidence", previous_report)
    if files:
        measured = artifacts(size["packages"], files, mapping or files[1] / "mapping.txt", sdk)
        if record:
            for field in ("digests", "bridges"):
                for key in PAIR:
                    require(canonical(record[field][key]) == canonical(measured[field][key]), "实物与登记不符 " + key)
            if record.get("signerSha256") and sdk:
                require(record["signerSha256"] == measured["signerSha256"], "证书摘要与记录不符")
        else:
            record = measured
    else:
        require(record and not sdk and not mapping, "需要证据表或原始双包，重验签名和映射需要原包")
    builds, report = comparison(size, record)
    previous = history()
    delta = builds["candidate"]["size"] - previous["reference"]["size"]
    report.update(evidence={key: record[key] for key in ("digests", "bridges")}, builds=builds,
                  apkFilesChecked=bool(files), mappingChecked=bool(files), signatureChecked=bool(files and sdk),
                  historical=previous, candidateVsABytes=delta, within4MiBVsA=delta <= 4 * 1024 ** 2,
                  compatibility=None, cold=None)
    if files and sdk:
        report["evidence"]["signerSha256"] = measured["signerSha256"]
    if runs:
        suites = {k: verify_run(root, record["digests"][k], legacy) for k, root in zip(PAIR, runs, strict=True)}
        require(len({(s["system"], s["sdk"]) for s in suites.values()}) == 1, "两轮短测系统版本不一致")
        if previous_report.get("compatibility"):
            require(canonical(previous_report["compatibility"]) == canonical(suites), "登记的短测摘要不符")
        report["compatibility"] = suites
    if cold_dir:
        report["cold"] = cold(cold_dir, builds, "baseline", "candidate")
        if previous_report.get("cold"):
            require(canonical(previous_report["cold"]) == canonical(report["cold"]), "登记的冷启动摘要不符")
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("size", type=Path, help="apk_size.py 的 baseline/candidate 报告")
    parser.add_argument("--evidence", type=Path, help="已归档的 digests/bridges 清单")
    parser.add_argument("--files", nargs=2, type=Path, metavar=("BASE", "CANDIDATE"), help="原始双包目录")
    parser.add_argument("--mapping", type=Path, help="默认取候选包目录的 mapping.txt")
    parser.add_argument("--sdk", type=Path, help="Android build-tools 目录，启用 apksigner 核对四份 APK")
    parser.add_argument("--runs", nargs=2, type=Path, metavar=("BASE", "CANDIDATE"), help="两边已完成的 apk_probe 目录")
    parser.add_argument("--cold", type=Path, help="已采集的 baseline、candidate 交错冷启动目录")
    parser.add_argument("--without-legacy", action="store_true", help="早期测试包未包含旧任务，显式记录缺测")
    args = parser.parse_args()
    print(json.dumps(verify(args.size, args.evidence, runs=args.runs, files=args.files, mapping=args.mapping,
                            sdk=args.sdk, cold_dir=args.cold, legacy=not args.without_legacy),
                     indent=2, ensure_ascii=False))
