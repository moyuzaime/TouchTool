"""P13 独立来源封存与复放。只记录图片哈希、仓库相对路径和坐标，不分发截图。"""
import collections
import concurrent.futures
import hashlib
import io
import subprocess
import json
import random
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

from PIL import Image

from vision_corpus import DIR, ROOT, commons, label

CACHE = DIR / "fd"
FROZEN = Path(__file__).with_name("vision_holdout.json")
BASE = "https://f-droid.org/repo"


def fetch(item):
    """只接受 F-Droid 索引内指定的公开图片及其完整哈希。"""
    dest = CACHE / item["sha256"]
    if len(dest.name) != 64 or set(dest.name) - set("0123456789abcdef") or dest.parent != CACHE:
        raise ValueError("非预期哈希")
    if not dest.is_file():
        url = BASE + urllib.parse.quote(item["name"])
        with urllib.request.urlopen(url, timeout=30) as response:
            data = response.read(item["size"] + 1)
        if hashlib.sha256(data).hexdigest() != dest.name:
            raise ValueError(item["app"])
        dest.write_bytes(data)
    if hashlib.sha256(dest.read_bytes()).hexdigest() != dest.name:
        raise ValueError(item["app"])
    return dest


def select_box(path, side):
    """在图内等距取样，选择灰度变化充分的窗口，独立于识别引擎及其输出。"""
    with Image.open(path) as im:
        gray = im.convert("L")
        width, height = gray.size
        side = min(side, min(im.size) // 2)
        boxes = []
        for ix in range(1, 10):
            for iy in range(1, 12):
                x, y = (width - side) * ix // 10, (height - side) * iy // 12
                tile = gray.crop((x, y, x + side, y + side))
                hist = tile.histogram()
                weight = sum(value > 0 for value in hist)
                strength = 1 - max(hist) / (side * side)
                boxes.append((strength * (weight + 16), x, y))
        _, x, y = max(boxes)
        return (x, y, side, side)


def negative_region(path, box):
    """从同一张图选无重叠的纯色块，确保有纹理的原目标确实不存在。"""
    x, y, side, _ = box
    with Image.open(path) as image:
        width, height = image.size
        image = image.convert("RGB")
        if len(image.crop((x,y,x+side,y+side)).getcolors(2) or []) > 0:
            return None
        span = side + 16
        for top in range(0, height-span, span):
            for left in range(0, width-span, span):
                if left+span > x and top+span > y and left < x+side and top < y+side:
                    continue
                region = (left, top, left+span, top+span)
                if image.crop(region).getcolors(1):
                    return region
    return None


def freeze():
    """首次封存后只按清单复放，不按识别结果挑样。"""
    if FROZEN.exists():
        raise FileExistsError(FROZEN)
    index = json.loads((DIR / "fd.json").read_bytes())
    apps, games, seen = [], [], set()
    for name, pkg in index["packages"].items():
        meta = pkg["metadata"]
        groups = meta.get("screenshots", {}).get("phone", {})
        if not groups:
            continue
        game = any(x.endswith(" Game") for x in meta["categories"])
        choices = groups.get("en-US", next(iter(groups.values())))
        valid = [x for x in choices if 10000 < x["size"] < 1400000
                 and x["name"].lower().endswith((".png", ".jpg", ".jpeg")) and x["sha256"] not in seen]
        if not valid:
            continue
        item = valid[0] if game else min(valid, key=lambda t: abs(t["size"] - 89000))
        seen.add(item["sha256"])
        (games if game else apps).append(dict(item, app=name, game=game))
    random.Random(20261216).shuffle(apps)
    selected = []
    negatives = 0
    for item in games + apps:
        path = CACHE / item["sha256"]
        if not path.is_file():
            continue
        size = (24, 32, 48, 64, 96, 128, 256, 48, 64, 96)[len(selected) % 10]
        box = select_box(fetch(item), size)
        negative = negative_region(path, box) if negatives < 100 and size <= 64 else None
        if negative:
            negatives += 1
        selected.append(dict(item, box=box, negative=negative))
        if len(selected) == 1000:
            break
    if len(selected) != 1000 or negatives != 100:
        raise ValueError(len(selected))
    FROZEN.write_text(json.dumps(dict(timestamp=index["repo"]["timestamp"], sources=selected),
                                 ensure_ascii=False, indent=1), encoding="utf-8")


def build_holdout():
    """预留页面和两张游戏截图用人工框，独立应用每个包只取一张图一个目标。"""
    CACHE.mkdir(parents=True, exist_ok=True)
    sources = []
    with zipfile.ZipFile(DIR / "vision-input.zip", "w") as archive:
        def add(path, key, boxes, negative=None):
            data = path if isinstance(path, bytes) else path.read_bytes()
            with Image.open(io.BytesIO(data)) as image:
                labels = [label(f"{key}/{i}", image.size, box, 41) for i, box in enumerate(boxes)]
                if negative:
                    labels.append(label("heldNegative/" + key, image.size, boxes[0], negative=negative))
            name = f"independent-{len(sources)}.png"
            archive.writestr(name, data)
            sources.append(dict(name=name, sha256=hashlib.sha256(data).hexdigest(), split="holdout", labels=labels))

        def frozen_ui(path):
            # 复放首次验收时的标注及原图，避免后续 UI 文档增删影响独立保留集。
            base = "3065f962dde4ce8915ad90d2e80708d83260ddb7"
            return subprocess.check_output(["git", "show", base + ":docs/ui/" + path], cwd=ROOT)

        for item in json.loads(frozen_ui("annotations.json"))["items"]:
            name = item["source"]
            if name.startswith(("theme-", "smart-takeover", "takeover-badge")):
                cx, cy = item.get("crop", [0, 0])[:2]
                add(frozen_ui("images/src/" + name), "reservedUI/" + name,
                    [(cx + b["x"], cy + b["y"], min(160, b["w"]), min(128, b["h"])) for b in item["boxes"]])
        add(commons(8), "reservedGame/8", [(704, 670, 40, 40), (463, 310, 41, 41), (1570, 430, 140, 113)]
            + [(x, 730, 36, 35) for x in range(1400, 1841, 40)] + [(x, 792, 35, 35) for x in (1400, 1560, 1600)])
        add(commons(10), "reservedGame/10", [(5, 19, 96, 18), (109, 19, 93, 18), (900, 755, 107, 21),
            (893, 48, 126, 145), (889, 253, 74, 72), (498, 219, 56, 51), (442, 533, 56, 61)])
        items = json.loads(FROZEN.read_text(encoding="utf-8"))["sources"]
        if len(items) != 1000 or len({x["app"] for x in items}) != 1000 or len({x["sha256"] for x in items}) != 1000:
            raise ValueError("独立应用或截图重复")
        with concurrent.futures.ThreadPoolExecutor(5) as pool:
            for item, path in zip(items, pool.map(fetch, items)):
                group = "gameCrop" if item["game"] else "appCrop"
                add(path, group + "/" + item["app"], [item["box"]], item["negative"])
        manifest = json.dumps(sources, ensure_ascii=False, indent=1)
        archive.writestr("manifest.json", manifest)
        (DIR / "holdout-manifest.json").write_text(manifest, encoding="utf-8")
        print("holdout", len(sources), collections.Counter(b["id"].split("/")[0]
                                                           for s in sources for b in s["labels"]))


def check_icon(image, entry, key, item):
    """按原图核对尺寸和透明像素比例。"""
    if image.format != "PNG" or (key == "smallIcon" and max(image.size) > 64):
        raise ValueError(item["app"])
    if key == "alphaIcon":
        tile = image.crop(tuple(map(int, entry["target"].split())))
        alpha = tile.convert("RGBA").getchannel("A").histogram()
        if min(alpha[0], alpha[255]) < tile.width * tile.height * 0.08:
            raise ValueError("透明或实色覆盖不足 " + item["app"])


def build_icons():
    """单独复测原生小图标与含透明像素的模板。保留集和 P0 清单保持不变。"""
    CACHE.mkdir(parents=True, exist_ok=True)
    items = json.loads(Path(__file__).with_name("vision_icons.json").read_text(encoding="utf-8"))
    held = json.loads(FROZEN.read_text(encoding="utf-8"))["sources"]
    for field in ("app", "sha256"):
        ids = {item[field] for item in items}
        if len(ids) != 180 or ids.intersection(x[field] for x in held):
            raise ValueError("图标来源重复")
    if collections.Counter(x["key"] for x in items) != {"smallIcon": 80, "alphaIcon": 100}:
        raise ValueError("图标分组不完整")
    sources = []
    with zipfile.ZipFile(DIR / "vision-input.zip", "w") as archive, concurrent.futures.ThreadPoolExecutor(4) as pool:
        for item, path in zip(items, pool.map(fetch, items)):
            with Image.open(path) as image:
                key = item["key"]
                box = item["box"]
                entry = label(key + "/" + item["app"], image.size, box, 31)
                check_icon(image, entry, key, item)
            name = f"icon-{len(sources)}.png"
            archive.writestr(name, path.read_bytes())
            sources.append(dict(name=name, sha256=item["sha256"], split="supplement", labels=[entry]))
        manifest = json.dumps(sources, ensure_ascii=False, indent=1)
        archive.writestr("manifest.json", manifest)
        (DIR / "icons-manifest.json").write_text(manifest, encoding="utf-8")


def check_pattern(im, entry, kind, app):
    """按原图复核渐变、同形异色和重复目标。"""
    def crop(field):
        return im.crop(tuple(map(int, entry[field].split()))).convert("RGBA")
    tile, region = crop("target"), crop("region")
    base = tile.tobytes()
    if region.getextrema()[3] != (255, 255):
        raise ValueError("区域不是不透明像素 " + app)
    if kind == "repeat":
        if crop("other").tobytes() != base or entry["boxes"] != [entry["target"], entry["other"]]:
            raise ValueError("重复区域标注不符 " + app)
    if kind == "variant":
        def different(p, q):
            return max(abs(a-b) for a,b in zip(p,q)) > 48
        def mask(pixels):
            return [different(p, pixels[0]) for p in pixels]
        left, right = list(tile.getdata()), list(crop("other").getdata())
        selected = mask(left)
        if selected != mask(right) or sum(on and different(p,q) for on,p,q in zip(selected,left,right)) < 48:
            raise ValueError("轮廓或异色像素不符 " + app)
    if kind == "gradient":
        if region.size not in ((32,40), (40,32)):
            raise ValueError(app)
        if region.width == 32:
            tile = tile.transpose(Image.Transpose.TRANSPOSE)
        rows = [tile.crop((0,y,32,y+1)).tobytes() for y in range(32)]
        ramp = list(zip(*[tile.getpixel((x,0)) for x in range(32)]))
        if (len(set(rows)) != 1 or max(max(c)-min(c) for c in ramp) < 4
                or any(tuple(sorted(c)) not in (c, c[::-1]) for c in ramp)):
            raise ValueError("渐变标注不符 " + app)


def build_patterns(repeat_only=False):
    """按原图和冻结坐标复核重复、相同轮廓异色和单向渐变。每个来源只选一类。"""
    CACHE.mkdir(parents=True, exist_ok=True)
    samples = json.loads(Path(__file__).with_name("vision_patterns.json").read_text(encoding="utf-8"))
    by_app = {item["app"]: item for item in json.loads(FROZEN.read_text(encoding="utf-8"))["sources"]}
    groups = collections.Counter(entry["id"].split("/")[0] for entry in samples)
    if groups != dict(repeat=80, variant=80, gradient=60) or len({x["id"].split("/")[1] for x in samples}) != 220:
        raise ValueError("干扰样本不完整或重复")
    sources = []
    with zipfile.ZipFile(DIR / "vision-input.zip", "w") as archive:
        for entry in samples:
            kind, app = entry["id"].split("/")
            if repeat_only and kind != "repeat":
                continue
            item = by_app[app]
            path = fetch(item)
            with Image.open(path) as im:
                check_pattern(im, entry, kind, app)
            name = f"pattern-{len(sources)}.png"
            archive.writestr(name, path.read_bytes())
            sources.append(dict(name=name, sha256=item["sha256"], split="supplement", labels=[entry]))
        manifest = json.dumps(sources, ensure_ascii=False, indent=1)
        archive.writestr("manifest.json", manifest)
        name = "repeat100" if repeat_only else "patterns"
        (DIR / (name + "-manifest.json")).write_text(manifest, encoding="utf-8")
