"""按 Rust 执行器的显式动作分支核账。代码出现不代表功能验证通过。"""
import argparse
import csv
import io
import json
import re
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "rust" / "src"
OUTPUT = Path(__file__).with_suffix(".csv")


def report():
    cards = json.loads((SRC / "cards.json").read_text(encoding="utf8"))["cards"]
    sites = {}
    for name in ["execution.rs", "execution/values.rs"]:
        code = (SRC / name).read_text(encoding="utf8").split("#[cfg(test)]")[0]
        for line, s in enumerate(code.splitlines(), 1):
            for key in re.findall(r'"([A-Z][A-Z_0-9]+)"', s):
                sites.setdefault(key, f"{name}:{line}")
    out = io.StringIO()
    writer = csv.writer(out, lineterminator="\n")
    writer.writerow(["动作", "名称", "执行器静态核对（不代表验收）", "首处引用", "已知范围"])
    notes = {
        "GET_VARIABLE": "仅本次运行内取值",
        "SET_VARIABLE": "不支持保存值",
        "STOP_TASK": "仅停止当前任务",
        "READ_FROM_CLIPBOARD": "尚未接入系统读取",
        "GET_CURRENT_TIME": "仅当前时间",
        "GET_CURRENT_DATE": "仅当前日期",
        "LOG": "普通日志提示未还原原版悬浮窗",
    }
    count = 0
    for card in cards:
        key = card["id"]
        site = sites.get(key, "")
        count += bool(site)
        status = "有分支，待逐项验收" if site else "未接入执行器"
        writer.writerow([key, card["title"], status, site, notes.get(key, "")])
    print(f"动作定义 {len(cards)}，执行器显式引用 {count}，未引用 {len(cards)-count}")
    return out.getvalue().encode("utf-8-sig")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    data = report()
    if parser.parse_args().check:
        if OUTPUT.read_bytes().replace(b"\r\n", b"\n") != data:
            raise SystemExit("执行器动作清单需要重新生成")
    else:
        OUTPUT.write_bytes(data)
