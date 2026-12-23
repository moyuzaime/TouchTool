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
    let mut seen = vec![false; map.len()];
    let mut boxes = Vec::new();
    let mut stack = Vec::new();
    for start in 0..map.len() {
        if seen[start] || map[start] <= threshold {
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
                    if map[j] <= threshold {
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
        if (r - l) * (b - t) < 4 {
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
        if sum >= score * count as f32 {
            if let Some(p) = oriented(edge, ratio) {
                boxes.push(p);
            }
        }
    }
    // 先按中心纵坐标排序，同一行内从左向右，避免不传递的近似比较。
    let center = |p: &[Point; 4]| ((p[0].0 + p[2].0) * 0.5, (p[0].1 + p[2].1) * 0.5);
    boxes.sort_by(|a, b| center(a).1.total_cmp(&center(b).1));
    let mut rows = boxes.as_mut_slice();
    while let Some(first) = rows.first() {
        let top = center(first).1;
        let n = rows.partition_point(|p| center(p).1 < top + 20.);
        rows[..n].sort_by(|a, b| center(a).0.total_cmp(&center(b).0));
        rows = &mut rows[n..];
    }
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
        for i in 1..classes {
            if row[i] > row[index] {
                index = i;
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
}
