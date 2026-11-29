import re
from pathlib import Path
import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent
CSV = ROOT / "_pins.csv"
COLORS_XML = ROOT.parent.parent / "app" / "src" / "main" / "res" / "values" / "colors.xml"
TOL = 40  # 下采样后描边像素会被插值，用容差匹配

colors = {}
for m in re.finditer(r'<color name="([^"]+)">#([0-9A-Fa-f]{6,8})</color>', COLORS_XML.read_text(encoding="utf-8")):
    n, h = m.group(1), m.group(2)
    if len(h) == 8:
        h = h[2:]
    colors[n] = tuple(int(h[i:i+2], 16) for i in (0, 2, 4))

cards = {}
with CSV.open(encoding="utf-8") as f:
    next(f)
    for line in f:
        parts = line.rstrip("\n").split("|")
        if len(parts) < 3:
            continue
        cards[parts[0]] = [seg.split("~")[3] for seg in parts[2:] if len(seg.split("~")) >= 5]

rows, missing_cards = [], []
for atype, names in cards.items():
    png = ROOT / f"{atype}.png"
    if not png.exists():
        rows.append((atype, "图片缺失", "", ""))
        missing_cards.append(atype)
        continue
    want = {}
    for n in names:
        if n in colors:
            want[n] = colors[n]
        elif re.fullmatch(r"#[0-9A-Fa-f]{6}", n):
            want[n] = tuple(int(n[i:i+2], 16) for i in (1, 3, 5))
    arr = np.asarray(Image.open(png).convert("RGB")).astype(int)
    found, missing = {}, []
    for n, rgb in want.items():
        d = np.abs(arr - np.array(rgb)).sum(axis=2)
        cnt = int((d <= TOL).sum())
        if cnt > 20:  # 少于 20 像素视为未画（描边太细或针脚未显示）
            found[n] = cnt
        else:
            missing.append(n)
    rows.append((atype, ";".join(sorted(want)), ";".join(f"{k}:{v}" for k, v in sorted(found.items())), ";".join(sorted(missing))))
    if missing:
        missing_cards.append(f"{atype}(缺 {','.join(sorted(missing))})")

print(f"卡片总数: {len(cards)}，颜色缺失卡片数: {len(missing_cards)}")
for x in missing_cards[:40]:
    print("  -", x)
out = ROOT / "_pin_color_check.txt"
out.write_text("TYPE|EXPECTED|FOUND_PIXELS|MISSING\n" + "\n".join("|".join(map(str, r)) for r in rows), encoding="utf-8")
print("明细:", out)