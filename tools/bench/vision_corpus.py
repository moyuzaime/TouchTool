"""只打包测试输入到 build/vision，不把外部图像放进 APK 或仓库。"""
import hashlib
import io
import json
import time
import subprocess
import urllib.request
import zipfile
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
DIR = ROOT / "build/vision"
SOURCES = json.loads(Path(__file__).with_name("vision_sources.json").read_text(encoding="utf-8"))


def commons(index):
    """固定 Commons 原图版本，下载内容变动时拒绝使用旧坐标。"""
    name, sha = SOURCES[index]
    path = DIR / (str(index) + Path(name).suffix)
    if not path.exists():
        key = hashlib.md5(name.encode()).hexdigest()
        url = f"https://upload.wikimedia.org/wikipedia/commons/{key[0]}/{key[:2]}/{name}"
        req = urllib.request.Request(url, headers={
            "User-Agent": "TouchToolVisionBenchmark/1.0 (https://github.com/moyuzaime/TouchTool)"})
        with urllib.request.urlopen(req, timeout=40) as response:
            raw = response.read()
        if hashlib.sha256(raw).hexdigest() != sha:
            raise ValueError(name)
        path.write_bytes(raw)
        time.sleep(1)
    if hashlib.sha256(path.read_bytes()).hexdigest() != sha:
        raise ValueError(name)
    return path


def rect(x, y, w, h):
    """使用 Android Rect 的半开区间。"""
    return f"{x} {y} {x + w} {y + h}"


def label(name, size, box, pad=28, negative=None):
    """搜索范围叠加不对称余量，目标在图内的位置由原图标注确定。"""
    x, y, w, h = box
    width, height = size
    if not (0 <= x <= width - w and 0 <= y <= height - h and min(w, h) >= 8):
        raise ValueError((name, size, box))
    region = negative or (max(0, x - pad), max(0, y - pad + 3),
                          min(width, x + w + pad + 5), min(height, y + h + pad))
    left, top, right, bottom = region
    if not (0 <= left <= right - w <= width - w and 0 <= top <= bottom - h <= height - h):
        raise ValueError((name, region))
    target = rect(*box)
    return dict(id=name, target=target, region=" ".join(map(str, region)), boxes=[] if negative else [target])


def game_boxes():
    """从原始界面逐行标注背包物品、工具栏和菜单，跳过空格。"""
    for index, xs, ys, side in [
        (0, [81, 129, 177, 225], [144, 189, 233, 278, 322, 367], 39),
        (1, [265, 312, 360, 407, 455, 502, 550, 597], [98, 141, 185, 229], 39),
        (2, [139, 221, 303, 385], [279, 355, 431, 507, 583, 659], 66),
    ]:
        for y in ys:
            for x in xs:
                yield index, "item", (x, y, side, side)
    for x in (82, 197):
        yield 0, "button", (x, 423, 66, 16)
    for x, w in [(255, 76), (332, 40), (373, 65), (440, 59), (501, 60)]:
        yield 1, "button", (x, 57, w, 29)
    for x in (390, 421, 503, 608):
        yield 1, "button", (x, 276, 26, 27)
    for x in (139, 336):
        yield 2, "button", (x, 753, 113, 29)
    for x in (160, 183, 206, 229, 254, 277, 300, 323, 350, 373, 396, 419, 442,
              469, 492, 515, 538, 565, 588, 616, 639, 662, 685, 708, 735, 758, 784):
        yield 3, "button", (x, 0, 22, 22)
    for x in (325, 348, 371, 394, 417, 442, 465, 488, 552, 575, 621, 644, 667):
        yield 3, "button", (x, 36, 22, 22)
    for y in (38, 57, 76, 95, 114):
        yield 3, "button", (946, y, 18, 18)
    for x, w in ((0, 60), (61, 59), (121, 60), (182, 60)):
        yield 3, "button", (x, 332, w, 13)
    for y in (299, 317, 335, 416, 434, 452):
        for x in (353, 512):
            yield 4, "button", (x, y, 158, 12)
    for x in (353, 433, 513, 593):
        yield 4, "button", (x, 354, 77, 55)
    yield 4, "button", (448, 470, 127, 12)
    for y in (268, 297, 326, 355, 384, 421, 458, 487, 516, 545, 582):
        yield 5, "button", (739, y, 121, 27)
    for x in (131, 299):
        for y in (425, 594):
            yield 6, "button", (x, y, 106, 106)
    yield 6, "button", (489, 10, 42, 41)
    for x in (0, 70, 140, 388, 459):
        yield 7, "button", (x, 808, 69, 80)
    for x, y, w, h in [(0, 0, 101, 102), (68, 73, 48, 48), (104, 31, 39, 39),
                       (460, 70, 80, 52), (297, 529, 51, 48)]:
        yield 7, "hud", (x, y, w, h)


def build():
    """按来源划分样本。输入和标注明细都有固定摘要，不预先用 OpenCV 过滤失败样本。"""
    DIR.mkdir(exist_ok=True, parents=True)
    sources = []
    with zipfile.ZipFile(DIR / "vision-input.zip", "w") as archive:
        def add(name, data, labels, split):
            archive.writestr(name, data)
            sources.append(dict(name=name, sha256=hashlib.sha256(data).hexdigest(), split=split, labels=labels))

        # 文档图与卡片会随开发变化。直接从 P0 的 Git 对象读取固定像素和框，避免引入新样本。
        base = "e42d8ab13bdb977854d93e17c4fb0138188a7e5c"
        payload = subprocess.check_output(["git", "archive", "--format=zip", base,
                                           "docs/ui/annotations.json", "docs/ui/images/src", "docs/cards"], cwd=ROOT)
        frozen = zipfile.ZipFile(io.BytesIO(payload))
        items = json.loads(frozen.read("docs/ui/annotations.json"))["items"]
        for item in items:
            name = item["source"]
            # 未参与调参的页面留给最终验收。
            if name.startswith(("theme-", "smart-takeover", "takeover-badge")):
                continue
            data = frozen.read("docs/ui/images/src/" + name)
            with Image.open(io.BytesIO(data)) as im:
                size = im.size
            cx, cy = item.get("crop", [0, 0])[:2]
            labels = []
            for b in item["boxes"]:
                x, y = cx + b["x"], cy + b["y"]
                w, h = min(b["w"], 160), min(b["h"], 128)
                # 这两处标注左侧是重复横线或纯色留白，以框内文字作为位置真值。
                if (name, b["n"]) in {("dialog-profile.png", 3), ("tools-installed-plugin-empty.png", 1)}:
                    x += (b["w"] - w) // 2
                    y += (b["h"] - h) // 2
                labels.append(label(f"ui/{name}/{b['n']}", size, (x, y, w, h)))
            add(name, data, labels, "validation" if name.startswith("settings") else "dev")

        # 真机渲染卡片。按左上角文字所在行定位标题，另取带圆角透明像素的左上区域。
        for path in sorted(Path(n) for n in frozen.namelist() if n.startswith("docs/cards/") and n.endswith(".png")):
            data = frozen.read(path.as_posix())
            with Image.open(io.BytesIO(data)) as im:
                row = im.crop((38, 43, 156, 76)).convert("L")
                y = 39 if row.getextrema()[0] < 100 else 111
                boxes = [label(f"title/{path.stem}", im.size, (36, y, 136, 44)),
                         label(f"card/{path.stem}", im.size, (11, 10, 110, 148))]
            add("card-" + path.name, data, boxes, "validation")
        frozen.close()

        for i in range(8):
            path = commons(i)
            with Image.open(path) as im:
                size = im.size
            labels = []
            for j, (index, kind, box) in enumerate(game_boxes()):
                if index != i:
                    continue
                labels.append(label(f"{kind}/{i}/{j}", size, box, 51))
                # 明确不含背包物品或工具栏的另一块真实图像，含相似色块和地形。
                if i in (0, 1, 2, 3):
                    x = size[0] - 145
                    labels.append(label(f"negative/{i}/{j}", size, box, negative=(x, 15 if i != 3 else 480,
                                                                                 x + 128, 143 if i != 3 else 608)))
            add(path.name, path.read_bytes(), labels, "validation" if i in (1, 5, 7) else "dev")

        # 原动画逐帧解码，取变化画面旁的固定按钮。帧间有关联，按一个来源统计。
        with Image.open(commons(9)) as frames:
            for i in range(60):
                frames.seek(i)
                buf = io.BytesIO()
                frames.convert("RGB").save(buf, format="PNG")
                box = (35, 58 + (i % 4) * 35, 149, 34)
                add(f"frame{i}.png", buf.getvalue(), [label(f"animation/9/{i}", frames.size, box, 90)], "validation")

        manifest = json.dumps(sources, ensure_ascii=False, indent=1)
        archive.writestr("manifest.json", manifest)
        (DIR / "manifest.json").write_text(manifest, encoding="utf-8")
        print("samples", sum(len(s["labels"]) for s in sources), hashlib.sha256(manifest.encode()).hexdigest())


if __name__ == "__main__":
    build()
