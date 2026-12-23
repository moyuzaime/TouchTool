//! 屏幕和模板使用相同特征、同一坐标系；降采样只影响候选搜索。
use serde_json::Value;
type Hit = [usize; 5];
type Region = [usize; 4];
#[derive(Clone, Copy)]
struct Image<'a> {
    data: &'a [i32],
    w: usize,
    h: usize,
}
impl<'a> Image<'a> {
    fn new(data: &'a [i32], w: usize) -> Option<Self> {
        if w == 0 || data.is_empty() || !data.len().is_multiple_of(w) {
            return None;
        }
        Some(Self {
            data,
            w,
            h: data.len() / w,
        })
    }
    // 逐层平均，取样边界使用外层有效像素，避免假黑边。
    fn reduce(self) -> Vec<i32> {
        let mut data = Vec::with_capacity(self.w / 2 * (self.h / 2));
        for y in (0..self.h - 1).step_by(2) {
            for x in (0..self.w - 1).step_by(2) {
                let i = y * self.w + x;
                let block = [
                    self.data[i],
                    self.data[i + 1],
                    self.data[i + self.w],
                    self.data[i + self.w + 1],
                ];
                let mean = |s: u32| block.iter().map(|c| (c >> s) & 255).sum::<i32>() / 4;
                data.push(mean(24) << 24 | mean(16) << 16 | mean(8) << 8 | mean(0))
            }
        }
        data
    }
    // 使用 Sobel 梯度强度，忽略模板外边框，过少边缘点时回退彩色。
    fn edges(self, cut: i32) -> Vec<i32> {
        let gray: Vec<_> = self.data.iter().map(|&c| luma(c)).collect();
        let mut data = vec![0; self.data.len()];
        for y in 1..self.h - 1 {
            for x in 1..self.w - 1 {
                let i = y * self.w + x;
                let (u, b) = (i - self.w, i + self.w);
                let dx = gray[u + 1] - gray[u - 1] + 2 * (gray[i + 1] - gray[i - 1]) + gray[b + 1]
                    - gray[b - 1];
                let dy =
                    gray[b + 1] - gray[u + 1] + 2 * (gray[b] - gray[u]) + gray[b - 1] - gray[u - 1];
                let magnitude = dx.abs() + dy.abs();
                data[i] = if magnitude >= cut {
                    -1
                } else {
                    0xff000000u32 as i32
                }
            }
        }
        data
    }
}
fn luma(c: i32) -> i32 {
    (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8
}
fn difference(a: i32, b: i32, gray: bool) -> usize {
    if gray {
        return luma(a).abs_diff(luma(b)) as usize;
    }
    let diff = |shift: u32| ((a >> shift) & 255).abs_diff((b >> shift) & 255);
    (diff(16) + diff(8) + diff(0)).div_ceil(3) as usize
}
struct Plan {
    gray: bool,
    levels: usize,
    verify: bool,
    pyramid: bool,
    edge: i32,
    threshold: usize,
    limit: usize,
}
impl Plan {
    fn new(cfg: &Value, size: usize) -> Self {
        let p = &cfg["params"];
        let num = |s: &str, d| {
            p[s].as_str()
                .and_then(|v| v.parse::<usize>().ok())
                .unwrap_or(d)
        };
        let mode = &p["识别方式"];
        let custom = mode == "高级组合";
        let smart = mode == "智能识别";
        let pyramid = mode == "金字塔识别" || custom && p["搜索策略"] == "金字塔";
        let fast = mode == "快速识别" || custom && p["搜索策略"] == "降采样";
        let edge = if mode == "边缘识别" || custom && p["匹配算法"] == "边缘" {
            match p["边缘灵敏度"].as_str() {
                Some("低") => 360,
                Some("中") => 200,
                Some("高") => 80,
                _ => 144,
            }
        } else {
            0
        };
        let balanced = smart && p["识别偏好"] == "均衡";
        let mut levels = if pyramid {
            match num("层数（0 自动）", 0) {
                n @ 1..=4 => n,
                _ => 4,
            }
        } else if fast {
            match p["加速倍率"].as_str() {
                Some("两倍") => 1,
                Some("四倍") => 2,
                _ if size >= 64 => 2,
                _ => 1,
            }
        } else if balanced && size >= 24 {
            if size >= 96 {
                2
            } else {
                1
            }
        } else {
            0
        };
        while levels > 0 && size >> levels < 5 {
            levels -= 1
        }
        let verify = if edge > 0 {
            p["颜色复核"] == "true"
        } else {
            pyramid || smart || fast && p["原图复核"] != "false"
        };
        let limit = match cfg["type"].as_str() {
            Some("FIND_IMAGES") => num("最多匹配数", 100).clamp(1, 100),
            Some("FIND_IMAGE_BATCH" | "FIND_COLORS" | "TOUCH_COLOR") => 100,
            _ => 1,
        };
        Self {
            gray: custom && p["匹配算法"] == "灰度",
            levels,
            verify,
            pyramid,
            edge,
            threshold: num("相似度", 80).min(100),
            limit,
        }
    }
}
// 先比较代表点，再在候选坐标复查；保留每个重叠簇的最佳位置。
fn scan(
    screen: Image,
    template: Image,
    areas: &[Region],
    threshold: usize,
    limit: usize,
    gray: bool,
    edge: bool,
) -> Vec<Hit> {
    let (tw, th) = (template.w, template.h);
    let mut points = Vec::new();
    let step = ((tw * th) as f64 / 4096.).sqrt().ceil().max(1.) as usize;
    let mut edge_count = 0;
    for y in (0..th).step_by(step) {
        for x in (0..tw).step_by(step) {
            let c = template.data[y * tw + x];
            if c as u32 >> 24 > 0 {
                points.push((y * screen.w + x, c));
                if c == -1 {
                    edge_count += 1
                }
            }
        }
    }
    if points.is_empty() {
        return vec![];
    }
    let mut anchors = Vec::new();
    for i in 0..points.len().min(10) {
        anchors.push(points[i * points.len() / points.len().min(10)])
    }
    let mut hits: Vec<Hit> = Vec::new();
    let mut budget = (100 - threshold) * 255;
    let denominator = if edge {
        edge_count.max(1)
    } else {
        points.len()
    };
    for &[left, top, right, bottom] in areas {
        if left + tw > right || top + th > bottom {
            continue;
        }
        for y in top..=bottom - th {
            'candidate: for x in left..=right - tw {
                let base = y * screen.w + x;
                let mut err = 0;
                for &(offset, v) in &anchors {
                    err += difference(v, screen.data[base + offset], gray);
                    if err * 100 > budget * anchors.len() {
                        continue 'candidate;
                    }
                }
                err = 0;
                for &(offset, v) in &points {
                    err += difference(v, screen.data[base + offset], gray);
                    if err * 100 > budget * denominator {
                        continue 'candidate;
                    }
                }
                let score = 100 - (err * 100).div_ceil(255 * denominator);
                let hit = [x, y, x + tw, y + th, score];
                if let Some(old) = hits.iter_mut().find(|h| {
                    h[0].abs_diff(x) < tw.div_ceil(2) && h[1].abs_diff(y) < th.div_ceil(2)
                }) {
                    if score > old[4] {
                        *old = hit
                    }
                } else if hits.len() < limit {
                    hits.push(hit)
                } else if let Some(old) = hits.iter_mut().min_by_key(|h| h[4]) {
                    if score > old[4] {
                        *old = hit
                    }
                }
                if hits.len() == limit {
                    let floor = hits.iter().map(|h| h[4]).min().unwrap();
                    if floor == 100 {
                        return hits;
                    }
                    budget = (100 - floor) * 255;
                }
            }
        }
    }
    hits.sort_by_key(|v| std::cmp::Reverse(v[4]));
    hits
}
fn narrow(hits: &[Hit], factor: usize, r: Region, tw: usize, th: usize) -> Vec<Region> {
    let pad = factor + 1;
    hits.iter()
        .map(|h| {
            let (x, y) = (h[0] * factor, h[1] * factor);
            [
                r[0].max(x.saturating_sub(pad)),
                r[1].max(y.saturating_sub(pad)),
                r[2].min(x + tw + pad),
                r[3].min(y + th + pad),
            ]
        })
        .collect()
}
fn run(screen: Image, template: Image, r: Region, plan: &Plan) -> Vec<Hit> {
    let layers = plan.levels;
    let (tw, th) = (template.w, template.h);
    let mut images: Vec<Vec<i32>> = vec![];
    let mut targets: Vec<Vec<i32>> = vec![];
    for i in 0..layers {
        let src = if i == 0 {
            screen
        } else {
            Image::new(&images[i - 1], screen.w >> i).unwrap()
        };
        let tmp = if i == 0 {
            template
        } else {
            Image::new(&targets[i - 1], tw >> i).unwrap()
        };
        images.push(src.reduce());
        targets.push(tmp.reduce());
    }
    let mut hits = Vec::new();
    for level in (0..=layers).rev() {
        let scale = 1usize << level;
        let src = if level == 0 {
            screen
        } else {
            Image::new(&images[level - 1], screen.w >> level).unwrap()
        };
        let tmp = if level == 0 {
            template
        } else {
            Image::new(&targets[level - 1], tw >> level).unwrap()
        };
        let region = r.map(|v| v / scale);
        let areas = if level == layers {
            vec![region]
        } else {
            narrow(&hits, 2, region, tmp.w, tmp.h)
        };
        let threshold = if level == 0 {
            plan.threshold
        } else {
            plan.threshold.saturating_sub(25)
        };
        let count = if level == 0 {
            plan.limit
        } else {
            (plan.limit * 3).clamp(48, 256)
        };
        hits = scan(src, tmp, &areas, threshold, count, plan.gray, plan.edge > 0);
        if level > 0 && !plan.pyramid && !plan.verify {
            for h in &mut hits {
                h[0] *= scale;
                h[1] *= scale;
                h[2] = h[0] + tw;
                h[3] = h[1] + th
            }
            hits.retain(|v| {
                v[4] >= plan.threshold
                    && v[0] >= r[0]
                    && v[1] >= r[1]
                    && v[2] <= r[2]
                    && v[3] <= r[3]
            });
            hits.truncate(plan.limit);
            return hits;
        }
    }
    hits
}
pub(super) fn search(pixels: &[i32], target: &[i32], cfg: &Value) -> Vec<Hit> {
    let Some(s) = Image::new(pixels, cfg["width"].as_u64().unwrap_or_default() as usize) else {
        return vec![];
    };
    let Some(t) = Image::new(target, cfg["tw"].as_u64().unwrap_or_default() as usize) else {
        return vec![];
    };
    let coord = |i: usize| cfg["rect"][i].as_u64().unwrap_or_default() as usize;
    let r = [
        coord(0).min(s.w),
        coord(1).min(s.h),
        coord(2).min(s.w),
        coord(3).min(s.h),
    ];
    if r[0] + t.w > r[2] || r[1] + t.h > r[3] {
        return vec![];
    }
    let mut plan = Plan::new(cfg, t.w.min(t.h));
    if cfg["kind"] == "PinColor" {
        return colors(s, r, target[0], cfg, plan.threshold);
    }
    if plan.edge > 0 && t.data.iter().all(|&v| v as u32 >> 24 == 255) {
        let template = t.edges(plan.edge);
        if template.iter().filter(|&&v| v == -1).count() >= 6 {
            let frame = s.edges(plan.edge);
            let limit = plan.limit;
            if plan.verify {
                plan.limit = 100
            }
            let hits = run(
                Image::new(&frame, s.w).unwrap(),
                Image::new(&template, t.w).unwrap(),
                r,
                &plan,
            );
            if !plan.verify {
                return hits;
            }
            return scan(
                s,
                t,
                &narrow(&hits, 1, r, t.w, t.h),
                plan.threshold,
                limit,
                false,
                false,
            );
        }
    }
    plan.edge = 0;
    run(s, t, r, &plan)
}

// 与 nativeMatchColor 一致，先转 HSV，再对每个分量应用 5×5 高斯核。
fn hsv(c: i32) -> [u8; 3] {
    let (r, g, b) = ((c >> 16) & 255, (c >> 8) & 255, c & 255);
    let v = r.max(g).max(b);
    let delta = v - r.min(g).min(b);
    if delta == 0 {
        return [0, 0, v as u8];
    }
    let h = if v == r {
        g - b
    } else if v == g {
        b - r + 2 * delta
    } else {
        r - g + 4 * delta
    };
    [
        ((30 * h + delta / 2).div_euclid(delta)).rem_euclid(180) as u8,
        ((delta * 255 + v / 2) / v) as u8,
        v as u8,
    ]
}
fn colors(src: Image, r: Region, c: i32, cfg: &Value, threshold: usize) -> Vec<Hit> {
    let (w, h) = (r[2] - r[0], r[3] - r[1]);
    if w * h <= 100 || w < 3 || h < 3 {
        return vec![];
    }
    let (amin, amax) = if cfg["type"] == "IS_COLOR_EXIST" {
        None
    } else {
        cfg["value"]
            .as_str()
            .and_then(|s| s.split_once('@'))
            .and_then(|(_, s)| s.split_once(".."))
            .and_then(|(a, b)| Some((a.parse().ok()?, b.parse().ok()?)))
    }
    .unwrap_or((0, usize::MAX));
    let target = hsv(c);
    let reflect = |i: usize, shift: usize, len: usize| {
        let n = (i + shift).abs_diff(2);
        if n >= len {
            2 * len - 2 - n
        } else {
            n
        }
    };
    let kernel = [1u16, 4, 6, 4, 1];
    let mut horizontal = vec![[0u16; 3]; w * h];
    for y in 0..h {
        let start = (y + r[1]) * src.w + r[0];
        let row: Vec<_> = src.data[start..start + w]
            .iter()
            .copied()
            .map(hsv)
            .collect();
        for x in 0..w {
            let sum = &mut horizontal[y * w + x];
            for (k, weight) in kernel.iter().enumerate() {
                let rgb = row[reflect(x, k, w)];
                for z in 0..3 {
                    sum[z] += rgb[z] as u16 * weight
                }
            }
        }
    }
    let tol = 100 - threshold.max(1);
    let mut mask = vec![false; w * h];
    for y in 0..h {
        for x in 0..w {
            let mut sum = [128u16; 3];
            for (k, weight) in kernel.iter().enumerate() {
                let row = horizontal[reflect(y, k, h) * w + x];
                for z in 0..3 {
                    sum[z] += row[z] * weight
                }
            }
            let diff = |i: usize| target[i].abs_diff((sum[i] >> 8) as u8) as usize;
            let dh = diff(0);
            mask[y * w + x] = dh.min(180 - dh) * 100 <= 180 * tol + 50
                && diff(1).max(diff(2)) * 100 <= 255 * tol + 50;
        }
    }
    drop(horizontal);
    // 3×3 开运算后取八邻域连通轮廓，面积阈值只作用于原屏幕边界框。
    let mut open = vec![false; w * h];
    for y in 0..h {
        for x in 0..w {
            if !mask[y * w + x] {
                continue;
            }
            let span = |i: usize, n: usize| i.saturating_sub(1)..=(i + 1).min(n - 1);
            if span(y, h).all(|v| span(x, w).all(|u| mask[v * w + u])) {
                for v in span(y, h) {
                    for u in span(x, w) {
                        open[v * w + u] = true
                    }
                }
            }
        }
    }
    let mut stack = vec![];
    let mut found = vec![];
    for root in 0..open.len() {
        if !open[root] {
            continue;
        }
        open[root] = false;
        stack.push(root);
        let (mut l, mut t, mut right, mut bottom, mut count) = (w, h, 0, 0, 0usize);
        while let Some(i) = stack.pop() {
            let (x, y) = (i % w, i / w);
            count += 1;
            l = l.min(x);
            t = t.min(y);
            right = right.max(x + 1);
            bottom = bottom.max(y + 1);
            for v in y.saturating_sub(1)..=(y + 1).min(h - 1) {
                for u in x.saturating_sub(1)..=(x + 1).min(w - 1) {
                    let j = v * w + u;
                    if open[j] {
                        open[j] = false;
                        stack.push(j)
                    }
                }
            }
        }
        let area = (right - l) * (bottom - t);
        let contour = count.saturating_sub(right - l + bottom - t - 1);
        if contour > 100 && (amin..=amax).contains(&area) {
            found.push((
                contour,
                [l + r[0], t + r[1], right + r[0], bottom + r[1], 100],
            ))
        }
    }
    found.sort_by_key(|(n, _)| std::cmp::Reverse(*n));
    found.into_iter().map(|(_, hit)| hit).take(4096).collect()
}
#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn mode_matrix() {
        let mut screen = vec![0xff000000u32 as i32; 96 * 96];
        let mut template = vec![];
        for y in 0..32 {
            for x in 0..32 {
                let c = 0xff000000u32 as i32
                    | ((((x * 59 + y * 3) % 256) as i32) << 16)
                    | ((((x * 5 + y * 67) % 256) as i32) << 8)
                    | (((x * 37 + y * 51) % 256) as i32);
                screen[(16 + y) * 96 + 32 + x] = c;
                template.push(c);
            }
        }
        let mut cfg = json!({"type":"FIND_IMAGE","width":96,"tw":32,"rect":[0,0,96,96],"params":{"相似度":"100","识别偏好":"均衡","匹配算法":"灰度","原图复核":"true","颜色复核":"true","加速倍率":"四倍","搜索策略":"金字塔","层数（0 自动）":"2"}});
        for mode in [
            "标准识别",
            "快速识别",
            "智能识别",
            "多尺度识别",
            "金字塔识别",
            "边缘识别",
            "高级组合",
        ] {
            cfg["params"]["识别方式"] = json!(mode);
            assert_eq!(
                search(&screen, &template, &cfg),
                vec![[32, 16, 64, 48, 100]],
                "{mode}"
            );
        }
    }
}
