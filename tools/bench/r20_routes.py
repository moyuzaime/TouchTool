"""复核 K70 两个私有显示器的连续命中、未命中、交互状态和分段耗时。"""
import argparse
import gzip
import hashlib
import json
import statistics
from pathlib import Path


def verify_routes(path):
    """一轮运行必须在两块不同的副屏上各完成四次顺序切页。"""
    raw = path.read_bytes()
    if raw.startswith(b"\x1f\x8b"):
        raw = gzip.decompress(raw)
    lines = raw.decode("utf-8").splitlines()
    if (lines.count("OK (1 test)") != 1 or lines.count("INSTRUMENTATION_CODE: -1") != 1
            or lines.count("INSTRUMENTATION_STATUS_CODE: 0") != 1
            or any(line.startswith("INSTRUMENTATION_STATUS_CODE: -") for line in lines)):
        raise ValueError("测试未正常收尾")
    prefix = "INSTRUMENTATION_STATUS: r0="
    rows = [json.loads(line[len(prefix):]) for line in lines if line.startswith(prefix)]
    if len(rows) != 8:
        raise ValueError("缺少完整的两组交互")
    displays = [rows[0]["display"], rows[4]["display"]]
    if len(set(displays)) != 2 or any(type(d) is not int or d <= 0 for d in displays):
        raise ValueError("私有屏编号无效")
    keys = ("captureNs", "recognizeNs", "coordinatesNs", "releaseNs", "gestureAndFrameNs")
    for i, row in enumerate(rows):
        if (row["kind"] != "frameRoute" or row["route"] != i // 4 or row["display"] != displays[i // 4]
                or row["sequence"] != i % 4 or row["hit"] is not (i % 2 == 0)
                or any(type(row[k]) is not int or row[k] <= 0 for k in keys)):
            raise ValueError(f"第 {i + 1} 次取帧结果无效")
    return dict(sha256=hashlib.sha256(raw).hexdigest(), displays=displays, samples=len(rows),
                medianNs={k: statistics.median(r[k] for r in rows) for k in keys})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", type=Path)
    print(json.dumps(verify_routes(parser.parse_args().path), indent=2))
