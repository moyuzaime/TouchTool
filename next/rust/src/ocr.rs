//! OCR 后处理：基于检测掩码的定向外接框和逐时间步 CTC 解码。
type Point = (f32, f32);

fn cross(a: Point, b: Point, c: Point) -> f32 {
    (b.0 - a.0) * (c.1 - a.1) - (b.1 - a.1) * (c.0 - a.0)
}

// 取凸包各边为候选方向，用最小面积的矩形扩框。
fn oriented(mut points: Vec<Point>, ratio: f32) -> Option<[Point; 4]> {
    points.sort_unstable_by(|a, b| a.partial_cmp(b).unwrap());
    let mut hull = Vec::new();
    for reverse in [false, true] {
        let base = hull.len();
        if reverse {
            points.reverse();
        }
        for &p in &points {
            while hull.len() >= base + 2
                && cross(hull[hull.len() - 2], hull[hull.len() - 1], p) <= 0.
            {
                hull.pop();
            }
            hull.push(p);
        }
        hull.pop();
    }
    if hull.len() < 4 {
        return None;
    }
    let mut best = f32::INFINITY;
    let mut result = None;
    for (&a, &b) in hull.iter().zip(hull.iter().cycle().skip(1)) {
        let (x, y) = (b.0 - a.0, b.1 - a.1);
        let len = x.hypot(y);
        let (c, s) = (x / len, y / len);
        let mut l = f32::INFINITY;
        let mut r = -l;
        let mut t = l;
        let mut b = r;
        for &(x, y) in &hull {
            let (u, v) = (x * c + y * s, y * c - x * s);
            l = l.min(u);
            r = r.max(u);
            t = t.min(v);
            b = b.max(v);
        }
        let (w, h) = (r - l, b - t);
        if w < 1. || h < 1. || w * h >= best {
            continue;
        }
        best = w * h;
        let d = best * ratio / (2. * (w + h));
        let mut p = [
            (l - d, t - d),
            (r + d, t - d),
            (r + d, b + d),
            (l - d, b + d),
        ]
        .map(|(u, v)| (u * c - v * s, u * s + v * c));
        p.sort_by(|a, b| a.1.total_cmp(&b.1));
        if p[0].0 > p[1].0 {
            p.swap(0, 1);
        }
        if p[2].0 < p[3].0 {
            p.swap(2, 3);
        }
        result = Some(p);
    }
    result
}

// 与原版相同，框分数只统计超过二值阈值的像素。
fn detect(map: &[f32], w: usize, h: usize, threshold: f32, score: f32, ratio: f32) -> Vec<f32> {
    if w == 0 || h == 0 || w.checked_mul(h) != Some(map.len()) {
        return vec![];
    }
    if !map.iter().all(|p| p.is_finite()) {
        return vec![];
    }
    // 有些检测模型输出 logits。只在整幅概率图超出原生判据时执行 sigmoid。
    let converted;
    let map = if map.iter().any(|p| !(-0.5..=1.5).contains(p)) {
        converted = map
            .iter()
            .map(|p| 1.0 / (1.0 + (-p).exp()))
            .collect::<Vec<f32>>();
        &converted[..]
    } else {
        map
    };
    let mask = map.iter().map(|&p| p > threshold).collect::<Vec<_>>();
    let external = crate::recognition::external_mask(&mask, w);
    let mut seen = vec![false; map.len()];
    let mut boxes = Vec::new();
    let mut stack = Vec::new();
    for start in 0..map.len() {
        if seen[start] || !external[start] {
            continue;
        }
        stack.push(start);
        seen[start] = true;
        let mut edge = Vec::new();
        let (mut l, mut t, mut r, mut b) = (w, h, 0, 0);
        while let Some(i) = stack.pop() {
            let (x, y) = (i % w, i / w);
            l = l.min(x);
            r = r.max(x);
            t = t.min(y);
            b = b.max(y);
            let mut border = x == 0 || y == 0 || x + 1 == w || y + 1 == h;
            for ny in y.saturating_sub(1)..=(y + 1).min(h - 1) {
                for nx in x.saturating_sub(1)..=(x + 1).min(w - 1) {
                    let j = ny * w + nx;
                    if !external[j] {
                        border = true;
                    } else if !seen[j] {
                        stack.push(j);
                        seen[j] = true;
                    }
                }
            }
            if border {
                edge.push((x as f32, y as f32));
            }
        }
        if (r - l) * (b - t) < 4 || crate::recognition::contour2(&external, w, start) < 8 {
            continue;
        }
        let (mut sum, mut count) = (0., 0);
        for y in t..=b {
            for &v in &map[y * w + l..=y * w + r] {
                if v > threshold {
                    sum += v;
                    count += 1;
                }
            }
        }
        if count > 0 && sum / count as f32 >= score {
            if let Some(p) = oriented(edge, ratio) {
                boxes.push(p);
            }
        }
    }
    // 行间距的 20 像素阈值是原图单位，由平台撤销 letterbox 后排序。
    boxes
        .into_iter()
        .flatten()
        .flat_map(|(x, y)| [x, y])
        .collect()
}

// 首项存百万分比置信度，其余为去重并跳过 blank 后的字典下标。
fn ctc(data: &[f32], classes: usize) -> Vec<i32> {
    if classes < 2 || !data.len().is_multiple_of(classes) {
        return vec![];
    }
    let mut result = vec![0];
    let mut prev = 0;
    let mut sum = 0.;
    for row in data.chunks_exact(classes) {
        let mut index = 0;
        // K70 原版按四个 NEON 通道独立求最大值，同值取靠前的通道。
        let end = if classes >= 16 { classes / 4 * 4 } else { 0 };
        if end > 0 {
            for lane in 0..4 {
                for i in (lane..end).step_by(4) {
                    if row[i] > row[index] {
                        index = i
                    }
                }
            }
        }
        for i in end..classes {
            if row[i] > row[index] {
                index = i
            }
        }
        if index != 0 && index != prev {
            sum += row[index];
            result.push(index as i32 - 1);
        }
        prev = index;
    }
    if result.len() > 1 {
        result[0] = (sum / (result.len() - 1) as f32 * 1_000_000.).round() as i32;
    }
    result
}

// 定向矩形在图像等比还原后仍是平行四边形。以首末像素中心作为变换端点，
// 使用 OpenCV INTER_LINEAR 的 1/32 权重表与 BORDER_REPLICATE 边缘策略。
fn warp(src: &[i32], sw: usize, p: &[f32], width: usize, pad: usize) -> Vec<i32> {
    if sw == 0
        || src.is_empty()
        || !src.len().is_multiple_of(sw)
        || p.len() != 8
        || !p.iter().all(|v| v.is_finite())
        || !(1..=8192).contains(&pad)
        || width == 0
        || width > pad
    {
        return vec![];
    }
    let h = src.len() / sw;
    let mut result = vec![0; pad * 48];
    for y in 0..48 {
        for x in 0..width {
            let u = x as f64 / (width.saturating_sub(1).max(1) as f64);
            let v = y as f64 / 47.;
            let coord = |k: usize, n: usize| {
                let a = p[k] as f64 * (1. - u) + p[k + 2] as f64 * u;
                let b = p[k + 6] as f64 * (1. - u) + p[k + 4] as f64 * u;
                let q = ((a * (1. - v) + b * v).clamp(0., (n - 1) as f64) * 32.).round_ties_even()
                    as usize;
                (q / 32, (q / 32 + 1).min(n - 1), q % 32)
            };
            let (l, r, dx) = coord(0, sw);
            let (t, b, dy) = coord(1, h);
            let channel = |shift: u32| {
                let val = |col: usize, row: usize| ((src[row * sw + col] >> shift) & 255) as usize;
                let blend = |row| val(l, row) * (32 - dx) + val(r, row) * dx;
                ((blend(t) * (32 - dy) + blend(b) * dy + 512) / 1024) as i32
            };
            result[y * pad + x] = channel(16) << 16 | channel(8) << 8 | channel(0)
        }
    }
    result
}

#[cfg(target_os = "android")]
mod android {
    use super::*;
    use jni::{
        objects::{JFloatArray, JObject},
        sys::{jfloatArray, jintArray},
        JNIEnv,
    };
    fn floats(env: &JNIEnv, a: JFloatArray) -> jni::errors::Result<Vec<f32>> {
        let mut v = vec![0.; env.get_array_length(&a)? as usize];
        env.get_float_array_region(a, 0, &mut v)?;
        Ok(v)
    }
    #[no_mangle]
    pub extern "system" fn Java_org_touchtool_next_OcrBridge_warp(
        env: JNIEnv,
        _: JObject,
        pixels: jni::objects::JIntArray,
        sw: i32,
        points: JFloatArray,
        width: i32,
        pad: i32,
    ) -> jintArray {
        let output = (|| {
            let len = env.get_array_length(&pixels).ok()? as usize;
            if len > 16_000_000 {
                return None;
            }
            let mut src = vec![0; len];
            env.get_int_array_region(pixels, 0, &mut src).ok()?;
            let p = floats(&env, points).ok()?;
            let data = warp(&src, sw as usize, &p, width as usize, pad as usize);
            let a = env.new_int_array(data.len() as i32).ok()?;
            env.set_int_array_region(&a, 0, &data).ok()?;
            Some(a.into_raw())
        })();
        output.unwrap_or(std::ptr::null_mut())
    }
    #[no_mangle]
    pub extern "system" fn Java_org_touchtool_next_OcrBridge_boxes(
        env: JNIEnv,
        _: JObject,
        a: JFloatArray,
        w: i32,
        h: i32,
        threshold: f32,
        score: f32,
        ratio: f32,
    ) -> jfloatArray {
        let Ok(data) = floats(&env, a) else {
            return std::ptr::null_mut();
        };
        let points = detect(&data, w as usize, h as usize, threshold, score, ratio);
        let Ok(out) = env.new_float_array(points.len() as i32) else {
            return std::ptr::null_mut();
        };
        if env.set_float_array_region(&out, 0, &points).is_err() {
            return std::ptr::null_mut();
        }
        out.into_raw()
    }
    #[no_mangle]
    pub extern "system" fn Java_org_touchtool_next_OcrBridge_decode(
        env: JNIEnv,
        _: JObject,
        a: JFloatArray,
        classes: i32,
    ) -> jintArray {
        let Ok(data) = floats(&env, a) else {
            return std::ptr::null_mut();
        };
        let text = ctc(&data, classes as usize);
        let Ok(out) = env.new_int_array(text.len() as i32) else {
            return std::ptr::null_mut();
        };
        if env.set_int_array_region(&out, 0, &text).is_err() {
            return std::ptr::null_mut();
        }
        out.into_raw()
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn ctc_blank_repeated_classes_and_score() {
        assert_eq!(
            ctc(
                &[0., 0.8, 0., 0., 0.9, 0., 1., 0., 0., 0., 0.6, 0., 0., 0., 1.],
                3
            ),
            [800000, 0, 0, 1]
        );
        assert!(ctc(&[1.], 0).is_empty());
    }
    #[test]
    fn threshold_and_expansion() {
        let mut v = vec![0.; 144];
        for y in 3..=7 {
            v[y * 12 + 3..=y * 12 + 7].fill(0.6);
        }
        assert_eq!(
            detect(&v, 12, 12, 0.1, 0.3, 1.),
            [2., 2., 8., 2., 8., 8., 2., 8.]
        );
        assert!(detect(&v, 12, 12, 0.1, 0.8, 1.).is_empty());
    }

    #[test]
    fn detection_logits_holes_and_tiny_contours() {
        let mut map = vec![-8.; 400];
        for y in 2..18 {
            map[y * 20 + 2..y * 20 + 18].fill(4.)
        }
        for y in 4..16 {
            map[y * 20 + 4..y * 20 + 16].fill(-8.)
        }
        for y in 7..13 {
            map[y * 20 + 7..y * 20 + 13].fill(4.)
        }
        assert_eq!(detect(&map, 20, 20, 0.1, 0.95, 1.).len(), 8);
        assert!(detect(&map, 20, 20, 0.1, 0.99, 1.).is_empty());
        let mut diagonal = vec![0.; 400];
        for i in 2..16 {
            diagonal[i * 21] = 0.9
        }
        assert!(detect(&diagonal, 20, 20, 0.1, 0.3, 1.).is_empty());
        diagonal[0] = f32::NAN;
        assert!(detect(&diagonal, 20, 20, 0.1, 0.3, 1.).is_empty());
    }
    #[test]
    fn ctc_lane_tie_and_tail() {
        let mut data = [0.; 34];
        data[3] = 1.;
        data[4] = 1.;
        data[33] = 0.9;
        assert_eq!(ctc(&data, 17), vec![950000, 3, 15]);
    }

    #[test]
    fn line_rectification_repeats_edges_and_zero_pads() {
        let src = [0xff0000, 0x00ff00, 0x0000ff, 0xffffff];
        let row = warp(&src, 2, &[-1., 0., 1., 0., 1., 1., -1., 1.], 5, 6);
        assert_eq!(
            &row[..6],
            &[0xff0000, 0xff0000, 0xff0000, 0x808000, 0x00ff00, 0]
        );
        assert_eq!(&row[47 * 6..], &[0xff, 0xff, 0xff, 0x8080ff, 0xffffff, 0]);
        let rotated = warp(&src, 2, &[0., 1., 0., 0., 1., 0., 1., 1.], 2, 2);
        assert_eq!(&rotated[..2], &[0xff, 0xff0000]);
        assert!(warp(&src, 2, &[], 0, 48).is_empty());
    }
}
