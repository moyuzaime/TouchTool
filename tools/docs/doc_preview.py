"""卡片与针脚手册共用的 PNG 预览尺寸。"""
import re
from pathlib import Path

DOCS = Path(__file__).resolve().parents[2] / "docs"


def size_preview(match: re.Match) -> str:
    """按 PNG 原宽统一缩小预览，保留原图链接。"""
    path, label, _ = match.groups()
    with (DOCS / path).open("rb") as image:
        header = image.read(24)
    if len(header) != 24 or header[12:16] != b"IHDR":
        raise ValueError(f"无效的预览 PNG {path}")
    width = min(320, round(int.from_bytes(header[16:20], "big") * 0.4))
    return f'[<img src="{path}" alt="{label}" width="{width}">]({path})'
