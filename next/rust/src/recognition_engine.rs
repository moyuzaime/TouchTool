//! 屏幕和模板使用相同特征、同一坐标系；降采样只影响候选搜索。
use serde_json::Value;
#[path = "recognition_cache.rs"]
mod cache;
#[path = "recognition_ssd.rs"]
mod ssd;
use cache::{Op, Pattern, CACHE};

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
}
fn luma(c: i32) -> i32 {
    (((c >> 16) & 255) * 4899 + ((c >> 8) & 255) * 9617 + (c & 255) * 1868 + 8192) >> 14
}
struct Plan {
    balanced: bool,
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
        let mut pyramid = mode == "金字塔识别" || custom && p["搜索策略"] == "金字塔";
        let fast = mode == "快速识别" || custom && p["搜索策略"] == "降采样";
        let edge = if mode == "边缘识别" || custom && p["匹配算法"] == "边缘" {
            match p["边缘灵敏度"].as_str() {
                Some("低") => 80,
                Some("中") => 50,
                Some("高") => 20,
                _ => -1,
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
                _ if size >= 128 => 2,
                _ => 1,
            }
        } else if balanced && size >= 32 {
            if size >= 128 {
                pyramid = true;
                3
            } else {
                1
            }
        } else {
            0
        };
        while levels > 0 && size >> levels < 8 {
            levels -= 1
        }
        let verify = if edge != 0 {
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
            balanced,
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

// 在原图内裁剪后统一降采样，避免奇数起点引入一像素偏移。
#[cfg_attr(test, derive(Clone))]
struct Plane {
    bytes: Vec<u8>,
    mask: Vec<u8>,
    w: usize,
    h: usize,
    c: usize,
}
impl Plane {
    fn from(im: Image, r: Region, gray: bool, pattern: bool) -> Self {
        let [l, t, right, bottom] = r;
        let (w, h) = (right - l, bottom - t);
        let c = if gray { 1 } else { 3 };
        let mut bytes = Vec::with_capacity(w * h * c);
        let mut mask = if pattern && im.data.iter().any(|v| (*v as u32 >> 24) < 255) {
            Vec::with_capacity(w * h)
        } else {
            vec![]
        };
        for y in t..bottom {
            let row = &im.data[y * im.w + l..y * im.w + right];
            if gray {
                bytes.extend(row.iter().map(|&v| luma(v) as u8))
            } else {
                ssd::bgr(row, &mut bytes)
            }
            if mask.capacity() > 0 {
                mask.extend(row.iter().map(|&v| if v < 0 { 255 } else { 0 }))
            }
        }
        Self {
            bytes,
            mask,
            w,
            h,
            c,
        }
    }
    fn crop(&self, r: Region) -> Self {
        let [x, y, right, bottom] = r;
        let (w, h) = (right - x, bottom - y);
        let mut bytes = Vec::with_capacity(w * h * self.c);
        for j in y..bottom {
            bytes.extend_from_slice(
                &self.bytes[(j * self.w + x) * self.c..(j * self.w + right) * self.c],
            )
        }
        Self {
            bytes,
            mask: vec![],
            w,
            h,
            c: self.c,
        }
    }
    fn gray(&self) -> Vec<u8> {
        if self.c == 1 {
            return self.bytes.clone();
        }
        self.bytes
            .chunks_exact(3)
            .map(|p| {
                ((1868 * p[0] as u32 + 9617 * p[1] as u32 + 4899 * p[2] as u32 + 8192) >> 14) as u8
            })
            .collect()
    }
    fn flat(&self) -> bool {
        let (mut sum, mut sq) = (0f64, 0f64);
        for v in self.gray() {
            let f = v as f64;
            sum += f;
            sq += f * f
        }
        let n = (self.w * self.h) as f64;
        sq / n - (sum / n).powi(2) < 1.
    }
    fn reduce(&self, s: usize) -> Self {
        let dim = |n: usize| (n as f64 / s as f64).round_ties_even() as usize;
        let (w, h, c) = (dim(self.w), dim(self.h), self.c);
        let mut bytes = vec![0; w * h * c];
        let mut mask = Vec::new();
        for y in 0..h {
            for x in 0..w {
                let mut sum = [0usize; 3];
                let mut count = 0;
                for yy in y * s..((y + 1) * s).min(self.h) {
                    for xx in x * s..((x + 1) * s).min(self.w) {
                        let base = (yy * self.w + xx) * c;
                        for (k, value) in sum.iter_mut().enumerate().take(c) {
                            *value += self.bytes[base + k] as usize
                        }
                        count += 1;
                    }
                }
                for k in 0..c {
                    bytes[(y * w + x) * c + k] = ((sum[k] + count / 2) / count) as u8
                }
                if !self.mask.is_empty() {
                    mask.push(self.mask[(y * self.h / h) * self.w + x * self.w / w])
                }
            }
        }
        Self {
            bytes,
            mask,
            w,
            h,
            c,
        }
    }
    fn edges(&self, k: &mut Kernel, low: i32) -> Option<Self> {
        let gray = self.gray();
        let bytes = k.edges(&gray, self.w, low)?;
        Some(Self {
            bytes,
            w: self.w,
            h: self.h,
            c: 1,
            mask: vec![],
        })
    }
}
#[cfg(target_os = "android")]
pub(super) struct Kernel<'a, 'b> {
    pub env: &'a mut jni::JNIEnv<'b>,
    pub cancel: jni::objects::JObject<'b>,
}
#[cfg(target_os = "android")]
impl Kernel<'_, '_> {
    // 仅由 JNI 调用线程检查当前请求；辅助线程只读取原子停止标志。
    fn cancelled(&mut self) -> bool {
        if self.cancel.is_null() {
            return false;
        }
        self.env.exception_check().unwrap_or(true)
            || self
                .env
                .call_method(&self.cancel, "getAsBoolean", "()Z", &[])
                .and_then(|v| v.z())
                .unwrap_or(true)
    }
    // 缩放的颜色和透明掩码仍使用同一 OpenCV 4.11 算子，缓存命中时不进 JNI。
    fn resize(&mut self, t: &Plane, factor: f64) -> Option<Plane> {
        use jni::objects::{JByteArray, JValue};
        let w = (t.w as f64 * factor).round_ties_even() as usize;
        let h = (t.h as f64 * factor).round_ties_even() as usize;
        let mut process = |input: &[u8], channels: usize, mask: bool| {
            if self.env.exception_check().ok()? {
                return None;
            }
            let data = self
                .env
                .with_local_frame(8, |env| -> jni::errors::Result<_> {
                    let pixels = env.byte_array_from_slice(input)?;
                    let v = env
                        .call_static_method(
                            "org/touchtool/next/OpenCvPreview",
                            "resizePlane",
                            "([BIIDZ)[B",
                            &[
                                JValue::Object(&pixels),
                                JValue::Int(t.w as i32),
                                JValue::Int(channels as i32),
                                JValue::Double(factor),
                                JValue::Bool(mask.into()),
                            ],
                        )?
                        .l()?;
                    env.convert_byte_array(JByteArray::from(v))
                })
                .ok()?;
            (data.len() == w * h * channels).then_some(data)
        };
        let bytes = process(&t.bytes, t.c, false)?;
        let mask = if t.mask.is_empty() {
            vec![]
        } else {
            process(&t.mask, 1, true)?
        };
        Some(Plane {
            bytes,
            mask,
            w,
            h,
            c: t.c,
        })
    }
    fn edges(&mut self, data: &[u8], w: usize, low: i32) -> Option<Vec<u8>> {
        use jni::objects::{JByteArray, JValue};
        if self.env.exception_check().ok()? {
            return None;
        }
        self.env
            .with_local_frame(8, |env| -> jni::errors::Result<_> {
                let pixels = env.byte_array_from_slice(data)?;
                let v = env
                    .call_static_method(
                        "org/touchtool/next/OpenCvPreview",
                        "edges",
                        "([BII)[B",
                        &[
                            JValue::Object(&pixels),
                            JValue::Int(w as i32),
                            JValue::Int(low),
                        ],
                    )?
                    .l()?;
                env.convert_byte_array(JByteArray::from(v))
            })
            .ok()
    }
    fn scores(&mut self, s: &Plane, t: &Plane, ssd: bool) -> Option<Vec<f32>> {
        use jni::objects::{JFloatArray, JValue};
        if self.env.exception_check().ok()? {
            return None;
        }
        self.env
            .with_local_frame(10, |env| -> jni::errors::Result<_> {
                let src = env.byte_array_from_slice(&s.bytes)?;
                let tmp = env.byte_array_from_slice(&t.bytes)?;
                let mask = env.byte_array_from_slice(&t.mask)?;
                let v = env
                    .call_static_method(
                        "org/touchtool/next/OpenCvPreview",
                        "scores",
                        "([B[B[BIIIZ)[F",
                        &[
                            JValue::Object(&src),
                            JValue::Object(&tmp),
                            JValue::Object(&mask),
                            JValue::Int(s.w as i32),
                            JValue::Int(t.w as i32),
                            JValue::Int(t.c as i32),
                            JValue::Bool(ssd.into()),
                        ],
                    )?
                    .l()?;
                let mut data = vec![0.; (s.w - t.w + 1) * (s.h - t.h + 1)];
                env.get_float_array_region(JFloatArray::from(v), 0, &mut data)?;
                Ok(data)
            })
            .ok()
    }
}
#[cfg(not(target_os = "android"))]
pub(super) struct Kernel;
#[cfg(not(target_os = "android"))]
impl Kernel {
    fn cancelled(&mut self) -> bool {
        false
    }
    fn resize(&mut self, t: &Plane, factor: f64) -> Option<Plane> {
        (factor == 0.5).then(|| t.reduce(2))
    }
    fn edges(&mut self, g: &[u8], w: usize, low: i32) -> Option<Vec<u8>> {
        let mut out = vec![0; g.len()];
        for y in 1..g.len() / w - 1 {
            for x in 1..w - 1 {
                let i = y * w + x;
                if i32::from(g[i - w].abs_diff(g[i + w])) + i32::from(g[i - 1].abs_diff(g[i + 1]))
                    > low
                {
                    out[i] = 255
                }
            }
        }
        Some(out)
    }
    fn scores(&mut self, s: &Plane, t: &Plane, ssd: bool) -> Option<Vec<f32>> {
        Some(scalar_scores(s, t, ssd))
    }
}
// 小范围复核使用逐像素平方差或各通道独立减均值的归一化相关系数。
fn scalar_scores(s: &Plane, t: &Plane, ssd: bool) -> Vec<f32> {
    let mut out = Vec::new();
    let n = (t.w * t.h) as f64;
    for y in 0..=s.h - t.h {
        for x in 0..=s.w - t.w {
            let (mut sa, mut sb) = ([0.; 3], [0.; 3]);
            let (mut aa, mut bb, mut ab) = (0., 0., 0.);
            for j in 0..t.h {
                for i in 0..t.w {
                    let index = j * t.w + i;
                    if !t.mask.is_empty() && t.mask[index] == 0 {
                        continue;
                    }
                    for z in 0..t.c {
                        let a = s.bytes[((y + j) * s.w + x + i) * t.c + z] as f64;
                        let b = t.bytes[index * t.c + z] as f64;
                        if ssd {
                            ab += (a - b) * (a - b)
                        } else {
                            sa[z] += a;
                            sb[z] += b;
                            aa += a * a;
                            bb += b * b;
                            ab += a * b
                        }
                    }
                }
            }
            if !ssd {
                for z in 0..t.c {
                    aa -= sa[z] * sa[z] / n;
                    bb -= sb[z] * sb[z] / n;
                    ab -= sa[z] * sb[z] / n
                }
                ab = if aa > 0. && bb > 0. {
                    ab / (aa * bb).sqrt()
                } else {
                    0.
                }
            }
            out.push(ab as f32);
        }
    }
    out
}
#[derive(Clone, Copy)]
struct Peak {
    x: usize,
    y: usize,
    score: f32,
}
fn suppress(mut hits: Vec<Peak>, t: &Plane, limit: usize, seeds: bool) -> Vec<Peak> {
    hits.sort_by(|a, b| b.score.total_cmp(&a.score));
    let mut out: Vec<Peak> = Vec::new();
    for hit in hits {
        if out.iter().any(|p| {
            let (dx, dy) = (p.x.abs_diff(hit.x), p.y.abs_diff(hit.y));
            if seeds {
                dx <= t.w / 4 && dy <= t.h / 4
            } else {
                t.w.saturating_sub(dx) * t.h.saturating_sub(dy) * 5 > t.w * t.h * 3
            }
        }) {
            continue;
        }
        out.push(hit);
        if out.len() >= limit {
            break;
        }
    }
    out
}

struct Pass {
    raw: bool,
    threshold: f32,
    limit: usize,
    seeds: bool,
    exact: bool,
}
impl Pass {
    fn scan(&self, k: &mut Kernel, s: &Plane, t: &Plane) -> Vec<Peak> {
        if t.w > s.w || t.h > s.h {
            return vec![];
        }
        let cells = if t.mask.is_empty() {
            t.w * t.h
        } else {
            t.mask.iter().filter(|&&a| a != 0).count()
        };
        if cells == 0 {
            return vec![];
        }
        let ssd = !t.mask.is_empty() || t.flat();
        let row = s.w - t.w + 1;
        let count = row * (s.h - t.h + 1);
        let mut scores = if !self.raw && count <= 128 && count * t.w * t.h <= 1_500_000 {
            scalar_scores(s, t, ssd)
        } else {
            let Some(map) = k.scores(s, t, ssd) else {
                return vec![];
            };
            map
        };
        let mut hits = Vec::new();
        for (i, v) in scores.iter_mut().enumerate() {
            *v = if !v.is_finite() {
                -1.
            } else if ssd {
                1. - (v.max(0.) / (cells * t.c) as f32).sqrt() / 255.
            } else {
                v.clamp(-1., 1.)
            };
            let (x, y) = (i % row, i / row);
            if self.exact
                && !ssd
                && *v < 1.
                && *v > 0.999
                && (0..t.h).all(|j| {
                    let start = ((j + y) * s.w + x) * s.c;
                    s.bytes[start..start + t.w * t.c] == t.bytes[j * t.w * t.c..(j + 1) * t.w * t.c]
                })
            {
                *v = 1.
            }
            if *v >= self.threshold && hits.len() < 32768 {
                hits.push(Peak { x, y, score: *v })
            }
        }
        if hits.len() < 32768 {
            return suppress(hits, t, self.limit, self.seeds);
        }
        // 大片同色区域不分配百万候选，按得分图依次取峰并抑制附近窗口。
        hits.clear();
        for _ in 0..self.limit {
            let Some((idx, &score)) = scores
                .iter()
                .enumerate()
                .rev()
                .max_by(|a, b| a.1.total_cmp(b.1))
            else {
                break;
            };
            if score < self.threshold {
                break;
            }
            let (x, y) = (idx % row, idx / row);
            hits.push(Peak { x, y, score });
            for j in y.saturating_sub(t.h)..=(y + t.h).min(s.h - t.h) {
                let overlap = t.h - j.abs_diff(y);
                if overlap * 5 <= t.h * 3 {
                    continue;
                }
                let dx = t.w - 1 - (3 * t.w * t.h) / (5 * overlap);
                scores[j * row + x.saturating_sub(dx)..j * row + (x + dx + 1).min(row)].fill(-2.);
            }
        }
        hits
    }
    fn refine(
        &self,
        k: &mut Kernel,
        s: &Plane,
        t: &Plane,
        hits: &[Peak],
        scale: usize,
        pad: [usize; 2],
    ) -> Vec<Peak> {
        let mut out = Vec::new();
        for p in hits {
            let (x, y) = (p.x * scale, p.y * scale);
            let r = [
                x.saturating_sub(pad[0]),
                y.saturating_sub(pad[1]),
                (x + t.w + pad[0]).min(s.w),
                (y + t.h + pad[1]).min(s.h),
            ];
            if r[0] + t.w > r[2] || r[1] + t.h > r[3] {
                continue;
            }
            let crop = s.crop(r);
            if let Some(mut hit) = self.scan(k, &crop, t).first().copied() {
                hit.x += r[0];
                hit.y += r[1];
                out.push(hit)
            }
        }
        out
    }
}
fn reduced(t: &Pattern, factor: usize) -> Pattern {
    CACHE
        .derive(t, Op::Reduce(factor), || Some(t.reduce(factor)))
        .unwrap()
}
fn outline(k: &mut Kernel, t: &Pattern, low: i32) -> Option<Pattern> {
    CACHE.derive(t, Op::Edge(low), || t.edges(k, low))
}
fn contour_planes(k: &mut Kernel, s: &Plane, t: &Pattern, low: i32) -> Option<(Plane, Pattern)> {
    let tmp = outline(k, t, low)?;
    if tmp.bytes.iter().filter(|&&i| i > 0).count() < 4 {
        return None;
    }
    Some((s.edges(k, low)?, tmp))
}
fn detect(k: &mut Kernel, s: &Plane, t: &Pattern, p: &Plan, raw: bool) -> Vec<Hit> {
    let threshold = p.threshold as f32 / 100.;
    let mut low = if t.mask.is_empty() { p.edge } else { 0 };
    if low == -1 {
        low = if outline(k, t, 50).is_some_and(|e| e.bytes.iter().filter(|&&x| x > 0).count() >= 8)
        {
            50
        } else {
            20
        }
    }
    let mut levels = p.levels;
    if p.balanced && (!t.mask.is_empty() || t.flat() || (!raw && p.limit > 1 && p.threshold == 100))
    {
        levels = 0
    }
    if p.pyramid {
        while levels > 0 && s.w.min(s.h) >> levels < 64 {
            levels -= 1
        }
    }
    let mut factor = 1 << levels;
    let small = (factor > 1).then(|| (s.reduce(factor), reduced(t, factor)));
    let (src, tmp) = if let Some((a, b)) = &small {
        if !b.mask.is_empty() && b.mask.iter().all(|x| *x == 0) {
            factor = 1;
            levels = 0;
            (s, t)
        } else {
            (a, b)
        }
    } else {
        (s, t)
    };
    let edges = if low > 0 {
        contour_planes(k, src, tmp, low)
    } else {
        None
    };
    let (src, tmp) = if let Some((a, b)) = &edges {
        (a, b)
    } else {
        low = 0;
        (src, tmp)
    };
    let verify = p.verify && (low > 0 || factor > 1 && !p.pyramid);
    let cutoff = if verify {
        (threshold - 0.12).max(0.01)
    } else {
        threshold
    };
    let pyramid = p.pyramid && levels > 0;
    // 归一化相关的灰度峰也可能因 DFT 舍入略小于一；只在对应通道逐字节相同时恢复满分。
    let exact = !raw && p.threshold == 100 && low == 0 && levels == 0;
    let first = Pass {
        raw,
        threshold: if pyramid {
            (cutoff - 0.25).max(0.4)
        } else {
            cutoff
        },
        limit: if pyramid {
            (p.limit * 2).max(16)
        } else if verify {
            (p.limit * 2).max(8)
        } else {
            p.limit
        },
        seeds: pyramid,
        exact,
    };
    let mut hits = first.scan(k, src, tmp);
    let mut out_w = tmp.w * factor;
    let mut out_h = tmp.h * factor;
    if pyramid {
        for level in (0..levels).rev() {
            let layer = (level > 0).then(|| (s.reduce(1 << level), reduced(t, 1 << level)));
            let (a, b) = layer.as_ref().map(|(a, b)| (a, b)).unwrap_or((s, t));
            let outline = if low > 0 {
                contour_planes(k, a, b, low)
            } else {
                None
            };
            let (a, b) = outline.as_ref().map(|(a, b)| (a, b)).unwrap_or((a, b));
            let pass = Pass {
                raw,
                threshold: if level == 0 { cutoff } else { -1. },
                limit: 1,
                seeds: false,
                exact: !raw && level == 0 && low == 0 && p.threshold == 100,
            };
            hits = pass.refine(k, a, b, &hits, 2, [(b.w / 2).max(8), (b.h / 2).max(8)]);
        }
        factor = 1;
        out_w = t.w;
        out_h = t.h;
    }
    if verify {
        let pass = Pass {
            raw,
            threshold,
            limit: 1,
            seeds: false,
            exact: !raw && p.threshold == 100,
        };
        hits = pass.refine(k, s, t, &hits, factor, [factor; 2]);
        factor = 1;
        out_w = t.w;
        out_h = t.h;
    }
    if hits.is_empty() && p.balanced && levels > 0 {
        hits = Pass {
            raw,
            threshold,
            limit: p.limit,
            seeds: false,
            exact: false,
        }
        .scan(k, s, t);
        factor = 1;
        out_w = t.w;
        out_h = t.h;
    }
    suppress(hits, if factor == 1 { t } else { tmp }, p.limit, false)
        .into_iter()
        .map(|hit| {
            let (x, y) = (hit.x * factor, hit.y * factor);
            [
                x,
                y,
                (x + out_w).min(s.w),
                (y + out_h).min(s.h),
                (hit.score * 100.).round() as usize,
            ]
        })
        .collect()
}
#[cfg(all(test, not(target_os = "android")))]
pub(super) fn search(pixels: &[i32], target: &[i32], cfg: &Value) -> Vec<Hit> {
    search_kernel(pixels, target, cfg, &mut Kernel)
}
pub(super) fn search_kernel(
    pixels: &[i32],
    target: &[i32],
    cfg: &Value,
    k: &mut Kernel,
) -> Vec<Hit> {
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
    if cfg["kind"] == "PinColor" {
        if r[0] >= r[2] || r[1] >= r[3] {
            return vec![];
        }
        return colors(s, r, target[0], cfg, Plan::new(cfg, 1).threshold);
    }
    let scale = cfg["scale"].as_f64().unwrap_or(1.);
    if !(0.5..=1.5).contains(&scale) {
        return vec![];
    }
    let tw = (t.w as f64 * scale).round_ties_even() as usize;
    let th = (t.h as f64 * scale).round_ties_even() as usize;
    if tw.min(th) < 8 || r[0] + tw > r[2] || r[1] + th > r[3] {
        return vec![];
    }
    let plan = Plan::new(cfg, tw.min(th));
    let raw = cfg["openCv"] == true;
    let mut tmp = CACHE.original(t, raw);
    if !tmp.mask.is_empty() && tmp.mask.iter().all(|&a| a == 0) {
        return vec![];
    }
    if plan.gray {
        tmp = CACHE
            .derive(&tmp, Op::Gray, || {
                Some(Plane {
                    bytes: tmp.gray(),
                    mask: tmp.mask.clone(),
                    w: tmp.w,
                    h: tmp.h,
                    c: 1,
                })
            })
            .unwrap();
    }
    if scale != 1. {
        let Some(next) = CACHE.derive(&tmp, Op::Scale(scale.to_bits()), || k.resize(&tmp, scale))
        else {
            return vec![];
        };
        tmp = next;
    }
    let src = std::sync::Arc::new(Plane::from(s, r, plan.gray, false));
    let probe = !raw
        && !plan.gray
        && plan.edge == 0
        && !plan.balanced
        && plan.levels == 0
        && plan.limit == 1
        && (90..100).contains(&plan.threshold)
        && scale == 1.
        && cfg["multiScale"] != true
        && matches!(
            cfg["params"]["识别方式"].as_str(),
            Some("标准识别" | "高级组合")
        )
        && (cfg["params"]["识别方式"] != "高级组合"
            || !matches!(
                cfg["params"]["搜索策略"].as_str(),
                Some("降采样" | "金字塔")
            ))
        && tw * th <= 16384
        && src.w * src.h >= 4096.max(4 * tw * th)
        && (!tmp.mask.is_empty() || tmp.flat());
    if probe
        && tmp.should_probe()
        && ssd::reject(
            src.clone(),
            tmp.image.clone(),
            CACHE.stats(&tmp),
            plan.threshold,
            cfg["params"]["限制自研算子单线程"] == "true",
            &mut || k.cancelled(),
        )
    {
        return vec![];
    }
    // 中断不能回落到全图搜索，也不能将取消记为本次未命中。
    if k.cancelled() {
        return vec![];
    }
    let mut hits = detect(k, &src, &tmp, &plan, raw);
    if k.cancelled() {
        return vec![];
    }
    if probe {
        tmp.missed(hits.is_empty())
    }
    for hit in &mut hits {
        hit[0] += r[0];
        hit[2] += r[0];
        hit[1] += r[1];
        hit[3] += r[1]
    }
    hits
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
// RETR_EXTERNAL 只保留最外层边界。四连通背景与八连通前景配对，孔中孤岛归入外框。
pub(crate) fn external_mask(mask: &[bool], w: usize) -> Vec<bool> {
    let h = mask.len() / w;
    let mut full = vec![true; mask.len()];
    let mut stack = Vec::new();
    let visit = |i: usize, full: &mut [bool], stack: &mut Vec<usize>| {
        if !mask[i] && full[i] {
            full[i] = false;
            stack.push(i)
        }
    };
    for x in 0..w {
        visit(x, &mut full, &mut stack);
        visit((h - 1) * w + x, &mut full, &mut stack)
    }
    for y in 0..h {
        visit(y * w, &mut full, &mut stack);
        visit(y * w + w - 1, &mut full, &mut stack)
    }
    while let Some(i) = stack.pop() {
        if i >= w {
            visit(i - w, &mut full, &mut stack)
        }
        if i + w < mask.len() {
            visit(i + w, &mut full, &mut stack)
        }
        if !i.is_multiple_of(w) {
            visit(i - 1, &mut full, &mut stack)
        }
        if i % w + 1 < w {
            visit(i + 1, &mut full, &mut stack)
        }
    }
    full
}

// 沿外轮廓的像素中心累加鞋带公式，返回两倍面积以保留半像素。
pub(crate) fn contour2(mask: &[bool], w: usize, start: usize) -> u64 {
    let dirs = [
        (-1, 0),
        (-1, -1),
        (0, -1),
        (1, -1),
        (1, 0),
        (1, 1),
        (0, 1),
        (-1, 1),
    ];
    let mut i = start;
    let mut from = 0;
    let mut first = None;
    let mut area = 0i64;
    for _ in 0..mask.len() * 8 {
        let (x, y) = ((i % w) as i64, (i / w) as i64);
        let Some((next, d)) = (0..8).find_map(|k| {
            let d = (from + k) % 8;
            let (u, v) = (x + dirs[d].0, y + dirs[d].1);
            if !(0..w as i64).contains(&u) || v < 0 {
                return None;
            }
            let j = v as usize * w + u as usize;
            mask.get(j).copied().unwrap_or(false).then_some((j, d))
        }) else {
            break;
        };
        if i == start && first == Some(next) {
            break;
        }
        first.get_or_insert(next);
        area += x * dirs[d].1 - y * dirs[d].0;
        from = (d + 6 - d % 2) % 8;
        i = next;
    }
    area.unsigned_abs()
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
    let mut open = external_mask(&open, w);
    let mut stack = vec![];
    let mut found = vec![];
    for root in 0..open.len() {
        if !open[root] {
            continue;
        }
        let contour = contour2(&open, w, root);
        open[root] = false;
        stack.push(root);
        let (mut l, mut t, mut right, mut bottom) = (w, h, 0, 0);
        while let Some(i) = stack.pop() {
            let (x, y) = (i % w, i / w);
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
        if contour > 200 && (amin..=amax).contains(&area) {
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
                let c = if (3..29).contains(&x) && (3..29).contains(&y) {
                    c
                } else {
                    0xff000000u32 as i32
                };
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

    #[test]
    fn transparent_mask_and_region_origin() {
        let cfg = json!({"type":"FIND_IMAGE","width":24,"tw":8,"rect":[5,3,23,23],"params":{"相似度":"100","识别方式":"标准识别"}});
        let mut src = vec![-16777216; 24 * 24];
        let mut tmp = vec![0x7fffffff; 64];
        for y in 1..7 {
            for x in 1..7 {
                src[(7 + y) * 24 + 9 + x] = -1;
                tmp[y * 8 + x] = -1;
            }
        }
        assert_eq!(search(&src, &tmp, &cfg), vec![[9, 7, 17, 15, 100]]);
        assert!(search(&src, &[0x7fffffff; 64], &cfg).is_empty());
        tmp[0] = 0x80ffffffu32 as i32;
        assert!(search(&src, &tmp, &cfg).is_empty());
    }
    #[test]
    fn correlation_and_rms_use_original_score_units() {
        let mut cfg = json!({"type":"FIND_IMAGE","width":8,"tw":8,"rect":[0,0,8,8],"params":{"相似度":"100"}});
        let t: Vec<i32> = (0..64).map(|v| -16777216 + v * 0x10101).collect();
        let src: Vec<_> = t.iter().map(|v| v + 0x303030).collect();
        assert_eq!(search(&src, &t, &cfg), vec![[0, 0, 8, 8, 100]]);
        cfg["params"]["相似度"] = json!("80");
        assert_eq!(
            search(&[-1; 64], &[0xffccccccu32 as i32; 64], &cfg),
            vec![[0, 0, 8, 8, 80]]
        );
        cfg["params"]["相似度"] = json!("81");
        assert!(search(&[-1; 64], &[0xffccccccu32 as i32; 64], &cfg).is_empty());
        assert_eq!(contour2(&[true; 144], 12, 0), 242);
        let mut ring = [true; 144];
        for i in 2..10 {
            ring[i * 12 + 2..i * 12 + 10].fill(false)
        }
        assert_eq!(contour2(&ring, 12, 0), 242);
    }
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_RecognitionBridge_nativeTrim(
    _: jni::JNIEnv,
    _: jni::objects::JObject,
) {
    CACHE.clear()
}
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_RecognitionBridge_cacheMetrics(
    env: jni::JNIEnv,
    _: jni::objects::JObject,
) -> jni::sys::jlongArray {
    use std::sync::atomic::Ordering::Relaxed;
    let [bytes, entries, hits, epoch] = CACHE.snapshot();
    let values = [
        bytes,
        entries,
        hits,
        epoch,
        ssd::PROBES.load(Relaxed),
        ssd::REJECTIONS.load(Relaxed),
        ssd::VECTOR_BLOCKS.load(Relaxed),
    ]
    .map(|v| v as i64);
    let Ok(out) = env.new_long_array(values.len() as i32) else {
        return std::ptr::null_mut();
    };
    if env.set_long_array_region(&out, 0, &values).is_err() {
        return std::ptr::null_mut();
    }
    out.into_raw()
}
