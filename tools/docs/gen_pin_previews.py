"""核对针脚手册与模拟器导出的注册表，同步预览尺寸。"""
import argparse
import re
import shutil
from pathlib import Path

from doc_preview import DOCS, size_preview

GUIDE = DOCS / "针脚类型说明.md"
PREVIEW = re.compile(r'\[<img src="(pins/\w+\.png)" alt="([^"]+)" width="(\d+)">\]\(\1\)')


def main():
    """只导入本轮注册项，忽略模拟器上遗留的旧文件。"""
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--source", type=Path, help="从模拟器拉取的 pins 目录")
    mode.add_argument("--check", action="store_true", help="只校验，不写文件")
    args = parser.parse_args()
    text = GUIDE.read_text(encoding="utf-8")
    rows = {}
    for line in text.splitlines():
        pair = re.search(r'<br>`(\w+)`<br>`(\w+)`', line)
        if not pair:
            continue
        key = pair.groups()
        preview = PREVIEW.search(line)
        custom = line.rstrip("| ").split("|")[-1].strip()
        if key in rows or custom not in ("是", "否") or not preview or preview[1] != f"pins/{key[0]}_{key[1]}.png":
            parser.error(f"请核对针脚行 {key}")
        rows[key] = custom == "是"

    counts = f"{len({t for t, _ in rows})} 种基础类型、{len(rows)} 个注册项，其中 {sum(rows.values())} 项支持自定义"
    if counts not in text:
        parser.error(f"针脚统计应为 {counts}")
    paths = [m[1] for m in PREVIEW.finditer(text)]
    if len(paths) != len(rows) + 1 or "pins/GET_NODE_INFO.png" not in paths:
        parser.error("请核对针脚图片和显示类型整卡示例")
    if args.source:
        registry = (args.source / "_registry.tsv").read_text(encoding="utf-8")
        actual = {(t, sub): flag == "true" for t, sub, flag in
                  (line.split("\t") for line in registry.splitlines())}
        if rows != actual:
            parser.error(f"类型或自定义支持与 PinInfo 不一致 {rows.items() ^ actual.items()}")
        for path in paths:
            shutil.copyfile(args.source / Path(path).name, DOCS / path)

    sized = PREVIEW.sub(size_preview, text)
    if sized != text:
        if args.check:
            parser.error("请运行 python tools/docs/gen_pin_previews.py 同步预览宽度")
        GUIDE.write_text(sized, encoding="utf-8", newline="\n")
    print(f"{counts}，共 {len(paths)} 张图")


if __name__ == "__main__":
    main()
