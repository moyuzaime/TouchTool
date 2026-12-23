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
    for name in ["execution.rs", "triggers.rs", *sorted(p.relative_to(SRC).as_posix() for p in (SRC / "execution").glob("*.rs"))]:
        code = (SRC / name).read_text(encoding="utf8").split("#[cfg(test)]")[0]
        for line, s in enumerate(code.splitlines(), 1):
            for key in re.findall(r'"([A-Z][A-Z_0-9]+)"', s):
                sites.setdefault(key, f"{name}:{line}")
    # 只列出有明确输入的仪表用例，模板往返和实际执行分开核对。
    tests = SRC.parents[1] / "android/app/src/androidTest/java/org/touchtool/next"
    examples = {}
    for name, expr, mode in [
        ("TaskImagesDeviceTest", r'call\("([A-Z_0-9]+)"', "合成图像"),
        ("TaskEffectsDeviceTest", r'value\("([A-Z_0-9]+)"', "平台函数"),
        ("TaskEffectsDeviceTest", r'action\(\d+,"([A-Z_0-9]+)"', "隔离任务"),
        ("TaskExecutionDeviceTest", r'action\(\d+,"([A-Z_0-9]+)"', "原型运行与停止"),
        ("TriggerNodeDeviceTest", r'put\("kind","(BROADCAST_START)"', "合成事件"),
    ]:
        for key in set(re.findall(expr, (tests / f"{name}.kt").read_text(encoding="utf8"))):
            examples.setdefault(key, []).append(f"{mode} {name}")
    out = io.StringIO()
    writer = csv.writer(out, lineterminator="\n")
    writer.writerow(["动作", "名称", "执行器静态核对（不代表验收）", "首处引用", "已知范围", "专项仪表用例举例（不含模板读写）"])
    notes = {
        "SHELL": "仅限单独授权的字面命令，不覆盖 Root 和逐行回调",
        "SEND_GAMEPAD_INPUT": "虚拟屏按键通道，未覆盖 UHID 与摇杆",
        "INPUT_CONFIG": "参数保存与回填待核",
        "LLM_QUERY": "本地配置及加密测试，未请求真实模型",
        "HTTP_SERVER_START": "未开放控制页和 MCP",
        "PARALLEL": "协作调度，平台阻塞会影响其他分支",
        "LOG": "跨应用浮窗未验收",
        "HTTP_REQUEST": "未覆盖全部文件上传配置",
    }
    count = 0
    for card in cards:
        key = card["id"]
        site = sites.get(key, "")
        count += bool(site)
        status = ("事件匹配，来源待验收" if key.endswith("_START") else "代码引用，待逐项验收") if site else "未接入执行器"
        writer.writerow([key, card["title"], status, site, notes.get(key, ""), "、".join(examples.get(key, []))])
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
