"""P13 分辨率、位置、阈值、模板量和 OpenCV 并行度的真机交叉检查。"""
import argparse
import hashlib
import itertools
import json
import os
import shutil
import subprocess
from collections import Counter

from vision import APP, DIR, TEST, quantile, rect

WIDTHS = {720: 1600, 1080: 2400, 1220: 2712, 1440: 3200}
THREADS = (1, 2, 4, 0)
COUNTS = (1, 5, 10, 20, 50, 100)
FOLDER = DIR / "grid"


def check(raw, width, workers):
    """重算每片的覆盖、正负例、满分差异和冷/热计数，禁止截断或重复。"""
    rows = [json.loads(line) for line in raw.splitlines()]
    if (not rows or rows[0][:2] != ["env","start"] or rows[-1][:2] != ["env","end"]
            or len(rows[1]) != 4 or rows[1][:3] != ["threads",width,workers]
            or rows[1][3] <= 0 or (workers and rows[1][3] != workers)):
        raise ValueError("分片不完整或线程数不符")
    env = [row for row in rows if row[0] == "env"]
    expected = set(itertools.product((8,16,24,32,48,64,96,128,256,512), (100,50,25,10,0),
                                     (60,70,80,85,90,95,98,100), range(4), range(3)))
    stats = Counter()
    timing = [[] for _ in range(2*len(COUNTS))]
    signatures, coordinates = hashlib.sha256(), hashlib.sha256()
    pending = None
    for row in rows[2:]:
        if row[0] == "env":
            continue
        if row[0] == "truth" and pending is None:
            pending = row
            continue
        if row[0] != "grid" or not pending or pending[1] != row[1]:
            raise ValueError("真值、预测记录错位")
        _, key, boxes, score, limit = pending
        pending = None
        prefix, size, *fields = key.split("/")
        case = tuple(map(int, fields))
        if (prefix != "matrix" or size != f"{width}x{WIDTHS[width]}" or case not in expected
                or score != case[2] or limit != (100 if case[-1] == 1 else 1)):
            raise ValueError(key)
        expected.remove(case)
        truth = sorted([rect(x) for x in boxes], key=lambda x:(x[1], x[0]))
        original, actual = json.loads(row[2]), json.loads(row[3])
        found = [tuple(map(int, hit[0].split())) for hit in actual]
        if sorted(found) != sorted(truth) or len(row[4]) != len(COUNTS)*2 or min(row[4]) <= 0:
            raise ValueError("坐标、数量或计时不符 " + key)
        for column, nanos in zip(timing, row[4]):
            column.append(nanos / 1e6)
        if original != actual:
            if (score != 100 or found != truth or any(hit[1:] != [1.,1.] for hit in actual)
                    or [x for x in actual if x in original] != original or len(actual) <= len(original)):
                raise ValueError("非满分补回差异 " + key)
            stats.update(changed=1, restored=len(actual)-len(original))
        signatures.update(json.dumps([key,actual]).encode())
        coordinates.update(json.dumps([key,found]).encode())
        stats.update(samples=1, targets=len(actual), batches=len(COUNTS)*2, distinctInputs=sum(COUNTS)*2)
    if expected or pending or len(env)!=12 or len({(x[3], x[4], x[10], x[11]) for x in env}) != 1:
        raise ValueError("矩阵缺组或混入其他构建")
    latency = [dict(count=COUNTS[i//2], cache=("cold","warm")[i%2], n=len(column),
                    p50=quantile(column,50), p95=quantile(column,95))
               for i,column in enumerate(timing)]
    return dict(width=width, timingMs=latency, workers=workers, actualThreads=rows[1][3], model=env[0][3], build=env[0][10],
                start=env[0][2], end=env[-1][2], maxBatteryC=max(x[5] for x in env)/10,
                maxThermal=max(x[6] for x in env), rawSha256=hashlib.sha256(raw).hexdigest(),
                signature=signatures.hexdigest(), coordinates=coordinates.hexdigest(), **stats)


def execute(serial, width, workers):
    """单独运行一片，先核验后落盘。已有记录只有通过重放并来自同一构建才可复用。"""
    adb = [shutil.which("adb") or os.path.join(os.environ["ANDROID_HOME"],"platform-tools","adb.exe"), "-s", serial]
    def call(*args):
        return subprocess.check_output([*adb,*args],timeout=45)
    if serial.startswith("emulator-") or call("shell","getprop","ro.kernel.qemu").strip()==b"1":
        raise ValueError("需要在线真机")
    model = call("shell","getprop","ro.product.model").decode().strip()
    version = next(line.split("=",1)[1] for line in call("shell","dumpsys","package",APP).decode().splitlines()
                   if line.strip().startswith("versionName="))
    path = FOLDER / f"{width}-{workers}.jsonl"
    if not path.is_file():
        args = [*adb,"shell","am","instrument","-w","-e","class",TEST,"-e","visionSuite","grid",
                "-e","gridWidth",str(width),"-e","gridThreads",str(workers),
                APP+".test/androidx.test.runner.AndroidJUnitRunner"]
        log = subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
        path.with_suffix(".log").write_bytes(log.stdout)
        if log.returncode or b"OK (1 test)" not in log.stdout:
            raise RuntimeError(log.stdout.decode(errors="replace")[:1600])
        raw = call("exec-out","run-as",APP,"cat","cache/vision-result.jsonl")
        check(raw,width,workers)
        path.write_bytes(raw)
    result = check(path.read_bytes(),width,workers)
    if (model,version) != (result["model"],result["build"]):
        raise ValueError("真机或构建已变化，请分别保存不同构建 " + str(path))
    return result


def run(serial=None):
    """完整汇总必须覆盖全部十六片。同一位置在不同并行度下返回的框和顺序必须相同。"""
    FOLDER.mkdir(parents=True,exist_ok=True)
    results = []
    for width, workers in itertools.product(WIDTHS,THREADS):
        path = FOLDER / f"{width}-{workers}.jsonl"
        result = execute(serial,width,workers) if serial else check(path.read_bytes(),width,workers)
        print(width, workers, result["build"], result["samples"],result["targets"],flush=True)
        results.append(result)
    if len({(x["model"],x["build"]) for x in results})!=1:
        raise ValueError("设备或构建变化")
    for width in WIDTHS:
        if len({(x["coordinates"], x["signature"]) for x in results if x["width"]==width})!=1:
            raise ValueError("线程切换导致坐标、顺序、分数或比例变化")
    totals = {key:sum(x[key] for x in results) for key in ("samples","targets","batches","distinctInputs")}
    totals.update(combinations=totals["samples"]*len(COUNTS), templateCounts=COUNTS, shards=results)
    (DIR/"grid-summary.json").write_text(json.dumps(totals,indent=2),encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("-s","--serial")
    mode.add_argument("--report", action="store_true")
    run(parser.parse_args().serial)
