"""P13 真机场景复放。清单冻结后不得按预测结果更换样本。"""
import hashlib
import io
import json
import math
import time
import urllib.request
import zipfile
from collections import Counter, defaultdict
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

from vision_corpus import DIR, label
from vision_holdout import CACHE, FROZEN, check_icon, check_pattern, fetch

SCENES = Path(__file__).with_suffix(".json")
QUOTAS = dict(appButton=100, gameButton=100, gameItem=80, smallIcon=80, large=60, alphaIcon=80,
              gradient=60, variant=80, repeat=80, light=60, motion=60, scale=60, absent=100)
ARCHIVES = {
    "signs": ("https://sid.erda.dk/public/archives/daaeac0d7ce1152aea9b61d9f1e19370/GTSRB_Final_Training_Images.zip",
              "d32ac4b5fa9a1cbd1994768413902e8193599d9434cf0a8eb9cfd00a6d3a290c", 276294756),
    "davis": ("https://data.vision.ee.ethz.ch/csergi/share/davis/DAVIS-2017-trainval-480p.zip",
              "e3d0b5b77c3d031b000a19e0e25e3e2cac65d183755601bc2cf066df1a2aa492", 832766765),
}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read_range(url, offset, end, size):
    """中断时按块重试，必须收到指定范围。"""
    for attempt in range(5):
        try:
            request = urllib.request.Request(url, headers={"Range": f"bytes={offset}-{end-1}",
                                             "User-Agent": "TouchToolVisionBenchmark/1.0 (https://github.com/moyuzaime/TouchTool)"})
            with urllib.request.urlopen(request, timeout=45) as response:
                if response.status == 206 and response.headers.get("Content-Range") != f"bytes {offset}-{end-1}/{size}":
                    raise ValueError("下载区间不符")
                data = response.read(end-offset+1)
                if len(data) != end-offset:
                    raise IOError("文件长度不符")
                return data
        except OSError:
            if attempt == 4:
                raise
            time.sleep(2**attempt)


def checked_file(path, url, sha, size):
    """只读已校验的缓存。下载未完成时保留可恢复的临时文件。"""
    if not path.exists():
        partial = path.with_suffix(".partial")
        with partial.open("ab") as stream:
            while stream.tell() < size:
                offset = stream.tell()
                stream.write(read_range(url, offset, min(size, offset + 3*1024*1024), size))
        with partial.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != sha:
                raise ValueError("下载摘要不符 " + url)
        partial.replace(path)
    with path.open("rb") as stream:
        if path.stat().st_size != size or hashlib.file_digest(stream, "sha256").hexdigest() != sha:
            raise ValueError("缓存摘要不符 " + url)
    return path


def coords(box):
    return " ".join(map(str, box))


def sign_boxes(archive):
    """GTSRB 的右下像素坐标转为 Android 的右开区间。"""
    result = {}
    for name in archive.namelist():
        if name.endswith(".csv"):
            for line in archive.read(name).decode().splitlines()[1:]:
                file, _, _, x, y, r, d, _ = line.split(";")
                result[name.rsplit("/", 1)[0]+"/"+file] = [int(x), int(y), int(r)+1, int(d)+1]
    return result


def photos(row, archive, boxes):
    """同一物理标志的两张原图。仅将 PPM 无损封装为 Android 可解码的 PNG。"""
    names = [row["first"], row["next"]]
    track = names[0].rsplit("_", 1)[0]
    if names[1].rsplit("_", 1)[0] != track or names[1] <= names[0]:
        raise ValueError(names)
    data, stats = [], []
    for name, rect in zip(names, [row["target"], row["truth"]]):
        if boxes[name] != rect:
            raise ValueError("交通标志坐标不符 " + name)
        im = Image.open(io.BytesIO(archive.read(name)))
        patch = im.crop(rect)
        stats.append((patch.width, patch.height, ImageStat.Stat(patch.convert("L")).mean[0]))
        buf = io.BytesIO()
        im.save(buf, "PNG")
        data.append(buf.getvalue())
    w, h, y = stats[0]
    w2, h2, y2 = stats[1]
    ratio = w2/w, h2/h
    if (abs(y2-y-row["lumaChange"]) > .001 or
            (row["group"] == "light" and (abs(y2-y) < 12 or max(abs(v-1) for v in ratio) > .05)) or
            (row["group"] == "scale" and (min(ratio) < 1.10 or max(ratio) > 1.22 or abs(ratio[0]-ratio[1]) > .05))):
        raise ValueError("帧对条件不符 " + track)
    return track, data, [0, 0, im.width, im.height]


def video(row, archive):
    """以 DAVIS 同一实例的两张掩码确定坐标，只在两帧共同背景上检查动态干扰。"""
    names = [row["first"], row["next"]]
    seq = names[0].rsplit("/", 1)[0]
    if names[1].rsplit("/", 1)[0] != seq or names[1] <= names[0]:
        raise ValueError(names)
    data, images, background = [], [], []
    roi = row["region"]
    for name, rect in zip(names, [row["target"], row["truth"]]):
        data.append(archive.read(name))
        images.append(Image.open(io.BytesIO(data[-1])).convert("L").crop(roi))
        path = name.replace("JPEGImages", "Annotations").replace(".jpg", ".png")
        mask = Image.open(io.BytesIO(archive.read(path)))
        obj = mask.point([255 if i == row["objectId"] else 0 for i in range(256)], mode="L")
        if list(obj.getbbox()) != rect:
            raise ValueError("视频实例坐标不符 " + name)
        background.append(mask.crop(roi).point([255]+[0]*255, mode="L"))
    bg = ImageChops.multiply(*background)
    counts = ImageChops.difference(*images).histogram(mask=bg)
    a, b = row["target"], row["truth"]
    distance = math.hypot(*(a[j]+a[j+2]-b[j]-b[j+2] for j in (0,1)))/2
    if (sum(counts) < 512 or sum(counts[24:])/sum(counts) < .1 or not 3 <= distance <= 48 or
            abs(sum(counts[24:])/sum(counts)-row["changedBackground"]) > .0001):
        raise ValueError("动态帧对条件不符 " + seq)
    return seq, data, roi


def check_static(image, row, entry, source):
    """复核静态图类别、标注和负例，防止把不同裁剪或同图干扰计成新增来源。"""
    kind = row["group"]
    if kind in ("appButton", "gameButton"):
        if not row.get("marker") or source["game"] != (kind == "gameButton"):
            raise ValueError("按钮类别不符 " + entry["id"])
    elif kind in ("smallIcon", "alphaIcon"):
        if source["key"] != kind or source["box"] != row["box"]:
            raise ValueError("图标标注不符 " + entry["id"])
        check_icon(image, entry, kind, source)
    elif kind in ("gradient", "repeat", "variant"):
        check_pattern(image, entry, kind, row["app"])
    elif kind == "large" and row["box"][2:] != [256, 256]:
        raise ValueError("大图尺寸不符 " + entry["id"])
    elif kind == "absent":
        a, b, c, d = row["negative"]
        x, y, w, h = row["box"]
        if (entry["boxes"] or not (a >= x+w or b >= y+h or c <= x or d <= y)
                or image.crop((a, b, c, d)).convert("RGBA").getcolors(1) is None
                or image.crop((x, y, x+w, y+h)).convert("RGBA").getcolors(1) is not None):
            raise ValueError("负例条件不符 " + entry["id"])


def build_release():
    """每组只计一个独立来源，拒绝同图跨类别、同一轨迹拆分、图片内容重复。"""
    CACHE.mkdir(parents=True, exist_ok=True)
    rows = json.loads(SCENES.read_bytes())
    if Counter(row["group"] for row in rows) != QUOTAS:
        raise ValueError("真实场景分类不完整")
    sources = json.loads(FROZEN.read_bytes())["sources"] + json.loads(SCENES.with_name("vision_icons.json").read_bytes())
    by_app = {s["app"]: s for s in sources}
    seen, images, records = set(), set(), []
    with (zipfile.ZipFile(checked_file(DIR / "signs.zip", *ARCHIVES["signs"])) as signs,
          zipfile.ZipFile(checked_file(DIR / "davis.zip", *ARCHIVES["davis"])) as davis,
          zipfile.ZipFile(DIR / "vision-input.zip", "w") as archive):
        boxes = sign_boxes(signs)
        for i, row in enumerate(rows):
            kind = row["group"]
            name = f"scene-{i}"
            key = f"{kind}/{i}"
            record = dict(name=name, split="release")
            if "first" in row:
                group, pair, roi = video(row,davis) if kind == "motion" else photos(row,signs,boxes)
                previous, data = pair
                record.update(templateName="previous-"+name, templateSha256=digest(previous))
                archive.writestr(record["templateName"], previous)
                entry = dict(id=key, region=coords(roi), target=coords(row["target"]), boxes=[coords(row["truth"])])
                images.add(digest(previous))
            else:
                if kind == "gameItem":
                    group = row["sha256"]
                    if not row["url"].startswith("https://mario.wiki.gallery/images/thumb/") or len(group)!=64 or not group.isalnum():
                        raise ValueError(key)
                    path = checked_file(CACHE/group, row["url"], group, row["size"])
                else:
                    group = row["app"]
                    path = fetch(by_app[group])
                data = path.read_bytes()
                with Image.open(path) as im:
                    entry = (dict(row["entry"], id=key) if "entry" in row else
                             label(key, im.size, row["box"], 41, row.get("negative")))
                    check_static(im, row, entry, by_app.get(group))
            if group in seen:
                raise ValueError("来源重复 " + group)
            seen.add(group)
            images.add(digest(data))
            archive.writestr(name, data)
            record.update(labels=[entry], sha256=digest(data))
            records.append(record)
        if len(seen) != 1000 or len(images) != 1180:
            raise ValueError("独立来源或原图数量不足")
        payload = json.dumps(records, separators=(",", ":")).encode()
        archive.writestr("manifest.json", payload)
        (DIR/"release-manifest.json").write_bytes(payload)
    print("release", len(records), len(images), digest(payload))


def validate_truth(manifest, truth, signatures):
    """真机输出的真值与主机冻结的原图标注逐项对齐，避免把模板框当成跨帧真值。"""
    if digest(manifest) != "249671754883656820913f78fdaad2a3d40eae11d68eb340ccf6c62570d7c33a":
        raise ValueError("发布场景图像或真值变化")
    if len(truth) != sum(QUOTAS.values()) or set(truth) != set(signatures):
        raise ValueError("发布样本或预测缺失")
    for source in json.loads(manifest):
        label_info = source["labels"][0]
        left, top, _, _ = map(int, label_info["region"].split())
        expected = [tuple(a-b for a,b in zip(map(int, box.split()), (left,top,left,top)))
                    for box in label_info["boxes"]]
        if expected != truth[label_info["id"]]:
            raise ValueError("原图坐标与设备真值不一致 " + label_info["id"])



def localization(truth, signatures):
    """按同一 IoU 规则记录命中框的左上角欧氏误差。漏检另列，不把漏检计为零误差。"""
    from vision import iou, quantile
    stats = defaultdict(list)
    for name, boxes in truth.items():
        for mode in ("reference", "standard", "balanced", "scales"):
            remaining = boxes.copy()
            for area, _, _ in signatures[name][mode]:
                if not remaining:
                    break
                found = tuple(map(int, area.split()))
                best = max(remaining, key=lambda box: iou(found, box))
                overlap = iou(found, best)
                if overlap >= .5:
                    remaining.remove(best)
                    for group in ("all", name.split("/")[0]):
                        stats[group, mode].append((overlap, math.dist(found[:2], best[:2])))
    result = []
    for (group, mode), values in sorted(stats.items()):
        scores, errors = zip(*values)
        result.append(dict(group=group, mode=mode, hits=len(scores), meanIoU=sum(scores)/len(scores),
                           p95Pixels=quantile(errors,95), maxPixels=max(errors)))
    return result


def evaluate(summary, failures, compare, truth, signatures):
    """每个样本只累计新增错误，禁止其他样本的改善抵消。保留精确档、均衡档的定位偏差。"""
    errors = {k: Counter(fp=0, fn=0) for k in ("standard", "balanced")}
    cases = []
    for name, mode, expected, hits, ref in failures:
        if mode not in errors:
            continue
        _, fp, fn, _ = compare(expected, hits)
        _, old_fp, old_fn, _ = compare(expected, ref)
        errors[mode].update(fp=max(0,fp-old_fp), fn=max(0,fn-old_fn))
        cases.append([name, mode, expected, hits, ref])
    result = dict(added=errors, localization=localization(truth, signatures), cases=cases, rawSha256=summary["rawSha256"])
    (DIR/"release-differences.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    if summary["digest"]["standard"] != summary["digest"]["reference"] or any(errors["standard"].values()):
        raise ValueError("精确结果与原图参考不同")
    if max(errors["balanced"].values()) * 1000 > summary["samples"]:
        raise ValueError("均衡新增错误超过 0.1 个百分点 " + str(errors["balanced"]))
