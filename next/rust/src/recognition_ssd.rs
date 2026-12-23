//! 仅在上次未命中后尝试整数平方差排除。超预算、接近阈值或找到候选一律重新运行原搜索。
use super::Plane;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering::Relaxed};
pub(super) static PROBES: AtomicU64 = AtomicU64::new(0);
pub(super) static REJECTIONS: AtomicU64 = AtomicU64::new(0);
pub(super) static VECTOR_BLOCKS: AtomicU64 = AtomicU64::new(0);
use std::sync::{mpsc, Arc, LazyLock, Mutex};
type Job = Arc<dyn Fn(&mut dyn FnMut() -> bool) + Send + Sync>;
struct Workers(Vec<mpsc::Sender<(Job, mpsc::Sender<()>)>>);
static WORKERS: LazyLock<Mutex<Workers>> = LazyLock::new(|| {
    let mut workers = Vec::new();
    for i in 0..3 {
        let (tx, rx) = mpsc::channel::<(Job, mpsc::Sender<()>)>();
        if std::thread::Builder::new()
            .name(format!("vision-ssd-{i}"))
            .spawn(move || {
                while let Ok((job, finished)) = rx.recv() {
                    job(&mut || false);
                    // 先释放当前帧和模板的引用，常驻线程只保留消息通道。
                    drop(job);
                    let _ = finished.send(());
                }
            })
            .is_err()
        {
            break;
        }
        workers.push(tx)
    }
    Mutex::new(Workers(workers))
});

// 并发搜索不排队。当前台调用占用助手时，其他请求直接在自己的线程运行。
fn dispatch(threads: usize, job: Job, cancelled: &mut dyn FnMut() -> bool) -> bool {
    let Ok(pool) = WORKERS.try_lock() else {
        job(cancelled);
        return true;
    };
    let (tx, rx) = mpsc::channel();
    let count = pool
        .0
        .iter()
        .take(threads - 1)
        .filter(|sender| sender.send((job.clone(), tx.clone())).is_ok())
        .count();
    drop(tx);
    job(cancelled);
    (0..count).all(|_| rx.recv().is_ok())
}

pub(super) fn bgr(row: &[i32], out: &mut Vec<u8>) {
    #[cfg(all(target_arch = "aarch64", target_endian = "little"))]
    let row = {
        use std::arch::aarch64::*;
        let mut chunks = row.chunks_exact(16);
        for pixels in &mut chunks {
            // 安全：AArch64 默认启用 NEON。每轮读取 16 个小端 ARGB 整数，输出正好 48 字节。
            let start = out.len();
            out.resize(start + 48, 0);
            unsafe {
                let p = vld4q_u8(pixels.as_ptr().cast());
                vst3q_u8(out[start..].as_mut_ptr(), uint8x16x3_t(p.0, p.1, p.2));
            }
        }
        chunks.remainder()
    };
    for &v in row {
        out.extend_from_slice(&[v as u8, (v >> 8) as u8, (v >> 16) as u8])
    }
}
#[cfg_attr(test, derive(Clone))]
#[derive(Debug)]
struct Block {
    y: usize,
    x: usize,
    len: usize,
    masked: bool,
    sums: [u32; 3],
    priority: u32,
}
#[cfg_attr(test, derive(Clone))]
#[derive(Debug)]
pub(super) struct Statistics {
    count: u64,
    sums: [u64; 3],
    squares: [u64; 3],
    blocks: Vec<Block>,
    solid: bool,
}
impl Statistics {
    pub fn bytes(&self) -> usize {
        size_of::<Self>() + self.blocks.capacity() * size_of::<Block>()
    }
    pub fn new(t: &Plane) -> Self {
        let mut stats = Self {
            count: 0,
            sums: [0; 3],
            squares: [0; 3],
            blocks: Vec::new(),
            solid: false,
        };
        let mut spans = Vec::new();
        for y in 0..t.h {
            let mut start = None;
            for x in 0..=t.w {
                let i = y * t.w + x;
                if x == t.w || !t.mask.is_empty() && t.mask[i] == 0 {
                    if let Some(a) = start.take() {
                        spans.push((y, a, x))
                    }
                    continue;
                }
                start.get_or_insert(x);
                stats.count += 1;
                for c in 0..3 {
                    let v = t.bytes[i * 3 + c] as u64;
                    stats.sums[c] += v;
                    stats.squares[c] += v * v
                }
            }
        }
        stats.solid = stats.count == t.w as u64 * t.h as u64
            && (0..3).all(|c| {
                let v = t.bytes[c] as u64;
                stats.squares[c] + v * v * stats.count == 2 * v * stats.sums[c]
            });
        if stats.solid {
            return stats;
        }
        let masked =
            !t.mask.is_empty() && stats.count * 3 >= (t.w * t.h) as u64 && spans.len() > t.h * 2;
        if masked {
            spans = (0..t.h).map(|y| (y, 0, t.w)).collect()
        }
        for (y, start, end) in spans {
            for x in (start..end).step_by(16) {
                let mut block = Block {
                    y,
                    x,
                    len: (end - x).min(16),
                    masked,
                    sums: [0; 3],
                    priority: 0,
                };
                for i in y * t.w + x..y * t.w + x + block.len {
                    if masked && t.mask[i] == 0 {
                        continue;
                    }
                    for c in 0..3 {
                        let v = t.bytes[i * 3 + c] as u32;
                        block.sums[c] += v;
                        block.priority += v.abs_diff(128).pow(2)
                    }
                }
                stats.blocks.push(block);
            }
        }
        stats
            .blocks
            .sort_unstable_by_key(|b| std::cmp::Reverse(b.priority));
        stats
    }
}

fn scalar_block(a: &[u8], b: &[u8], mask: Option<&[u8]>) -> u64 {
    let mut error = 0;
    for (i, (p, q)) in a.chunks_exact(3).zip(b.chunks_exact(3)).enumerate() {
        if mask.is_some_and(|m| m[i] == 0) {
            continue;
        }
        for c in 0..3 {
            error += u64::from(p[c].abs_diff(q[c])).pow(2)
        }
    }
    error
}
fn block_error(a: &[u8], b: &[u8], mask: Option<&[u8]>, block: &Block, remaining: u64) -> u64 {
    if block.len != 16 {
        return scalar_block(a, b, mask);
    }
    #[cfg(target_arch = "aarch64")]
    {
        use std::arch::aarch64::*;
        assert!(a.len() == 48 && b.len() == 48 && mask.is_none_or(|m| m.len() == 16));
        // 安全：先验证连续 RGB 与掩码长度，尾段走标量。单块最多 48×255²，32 位累加不会溢出。
        unsafe {
            let src = vld3q_u8(a.as_ptr());
            if mask.is_none() && remaining < 16 * 3 * 255 * 255 {
                let sums = [vaddlvq_u8(src.0), vaddlvq_u8(src.1), vaddlvq_u8(src.2)];
                let bound = (0..3)
                    .map(|c| u64::from((sums[c] as u32).abs_diff(block.sums[c])).pow(2))
                    .sum::<u64>();
                if bound > 16 * remaining {
                    return remaining + 1;
                }
            }
            let tmp = vld3q_u8(b.as_ptr());
            let valid = match mask {
                Some(m) => vcgtq_u8(vld1q_u8(m.as_ptr()), vdupq_n_u8(0)),
                None => vdupq_n_u8(255),
            };
            let mut sum = vdupq_n_u32(0);
            for (p, q) in [(src.0, tmp.0), (src.1, tmp.1), (src.2, tmp.2)] {
                let delta = vandq_u8(vabdq_u8(p, q), valid);
                let lo = vget_low_u8(delta);
                let hi = vget_high_u8(delta);
                sum = vpadalq_u16(sum, vmull_u8(lo, lo));
                sum = vpadalq_u16(sum, vmull_u8(hi, hi));
            }
            vaddvq_u32(sum) as u64
        }
    }
    #[cfg(not(target_arch = "aarch64"))]
    {
        let _ = remaining;
        scalar_block(a, b, mask)
    }
}
// 纯色模板按列维护滚动平方差和，窗口中每个源像素只进出一次。
fn column(row: &[u8], color: &[u8], out: &mut [u64], add: bool) {
    #[cfg(not(target_arch = "aarch64"))]
    let start = 0;
    #[cfg(target_arch = "aarch64")]
    let mut start = 0;
    #[cfg(target_arch = "aarch64")]
    {
        use std::arch::aarch64::*;
        for (data, col) in row.chunks_exact(48).zip(out.chunks_exact_mut(16)) {
            // 安全：每轮加载 16 个 BGR 像素，四个 32 位向量展开至 16 项。
            let mut values = [0u32; 16];
            unsafe {
                let p = vld3q_u8(data.as_ptr());
                let mut acc = [vdupq_n_u32(0); 4];
                for (v, &target) in [p.0, p.1, p.2].into_iter().zip(color) {
                    let diff = vabdq_u8(v, vdupq_n_u8(target));
                    for (j, half) in [vget_low_u8(diff), vget_high_u8(diff)]
                        .into_iter()
                        .enumerate()
                    {
                        let sq = vmull_u8(half, half);
                        acc[2 * j] = vaddw_u16(acc[2 * j], vget_low_u16(sq));
                        acc[2 * j + 1] = vaddw_high_u16(acc[2 * j + 1], sq);
                    }
                }
                for (v, slice) in acc.into_iter().zip(values.chunks_exact_mut(4)) {
                    vst1q_u32(slice.as_mut_ptr(), v)
                }
            }
            for (sum, v) in col.iter_mut().zip(values) {
                if add {
                    *sum += v as u64
                } else {
                    *sum -= v as u64
                }
            }
            start += 16;
        }
    }
    for (p, sum) in row[start * 3..].chunks_exact(3).zip(&mut out[start..]) {
        let err = scalar_block(p, color, None);
        if add {
            *sum += err
        } else {
            *sum -= err
        }
    }
}
struct Probe {
    s: Arc<Plane>,
    t: Arc<Plane>,
    stats: Arc<Statistics>,
    limit: u64,
    budget: usize,
    used: AtomicUsize,
    stop: AtomicBool,
}
impl Probe {
    fn strip(&self, begin: usize, end: usize) -> bool {
        let (s, t) = (&self.s, &self.t);
        let cols = s.w - t.w + 1;
        if self.stats.solid {
            let mut sums = vec![0u64; s.w];
            let row = |y: usize| &s.bytes[y * s.w * 3..(y + 1) * s.w * 3];
            for y in begin..end + t.h - 1 {
                column(row(y), &t.bytes[..3], &mut sums, true);
                if y >= begin + t.h {
                    column(row(y - t.h), &t.bytes[..3], &mut sums, false)
                }
                if y + 1 < begin + t.h {
                    continue;
                }
                let mut sum = 0;
                for x in 0..s.w {
                    sum += sums[x];
                    if x >= t.w {
                        sum -= sums[x - t.w]
                    }
                    if x + 1 >= t.w && sum <= self.limit {
                        return false;
                    }
                }
            }
            if cfg!(target_arch = "aarch64") {
                VECTOR_BLOCKS.fetch_add(((s.w / 16) * (end - begin)) as u64, Relaxed);
            }
            return true;
        }
        let mut pixels = 0;
        let mut vectors = 0;
        for y in begin..end {
            if self.stop.load(Relaxed) {
                return false;
            }
            for x in 0..cols {
                let mut error = 0;
                for b in &self.stats.blocks {
                    let ti = b.y * t.w + b.x;
                    let si = (y + b.y) * s.w + x + b.x;
                    let mask = b.masked.then(|| &t.mask[ti..ti + b.len]);
                    pixels += b.len;
                    vectors += u64::from(b.len == 16);
                    error += block_error(
                        &s.bytes[si * 3..(si + b.len) * 3],
                        &t.bytes[ti * 3..(ti + b.len) * 3],
                        mask,
                        b,
                        self.limit - error,
                    );
                    if error > self.limit {
                        break;
                    }
                }
                if error <= self.limit || pixels >= self.budget {
                    return false;
                }
            }
        }
        if cfg!(target_arch = "aarch64") {
            VECTOR_BLOCKS.fetch_add(vectors, Relaxed);
        }
        self.used.fetch_add(pixels, Relaxed) + pixels < self.budget
    }
}
pub(super) fn reject(
    s: Arc<Plane>,
    t: Arc<Plane>,
    stats: Arc<Statistics>,
    percent: usize,
    low_power: bool,
    cancelled: &mut dyn FnMut() -> bool,
) -> bool {
    if !(90..100).contains(&percent)
        || stats.count == 0
        || s.w < t.w
        || s.h < t.h
        || s.c != 3
        || t.c != 3
    {
        return false;
    }
    PROBES.fetch_add(1, Relaxed);
    // 多留一个百分点，边界附近候选由原始评分路径判定。
    let d = 255 * (101 - percent) as u64;
    let probe = Arc::new(Probe {
        s: s.clone(),
        t: t.clone(),
        stats: stats.clone(),
        limit: stats.count * 3 * d * d / 10000,
        budget: s.w * s.h * 48,
        used: AtomicUsize::new(0),
        stop: AtomicBool::new(false),
    });
    let rows = s.h - t.h + 1;
    let cols = s.w - t.w + 1;
    let weight = if stats.solid {
        1
    } else if stats.count * 3 < (t.w * t.h) as u64 {
        2
    } else {
        3
    };
    let cost = rows * cols * weight;
    let threads = if low_power || rows < 64 || cost < 720000 {
        1
    } else if cost < 1100000 {
        2
    } else {
        4
    };
    let mut step = (rows / (threads * 16)).clamp(4, 32);
    if stats.solid {
        step = step.max(t.h.min(128))
    }
    // 首带过密或已有候选时停止排除，不必唤醒额外线程。
    let mut start = 0;
    if cancelled() {
        return false;
    }
    if threads == 1 && !low_power && rows * cols < 200000 {
        if !probe.strip(0, rows) {
            return false;
        }
        start = rows
    } else if !low_power {
        let end = step.min(rows);
        if !probe.strip(0, end) || probe.used.load(Relaxed) > 48 * cols * end {
            return false;
        }
        start = end;
    }
    let next = AtomicUsize::new(start);
    let worker = probe.clone();
    let work = move |check: &mut dyn FnMut() -> bool| {
        while !worker.stop.load(Relaxed) {
            if check() {
                worker.stop.store(true, Relaxed);
                break;
            }
            let y = next.fetch_add(step, Relaxed);
            if y >= rows {
                break;
            }
            if !worker.strip(y, rows.min(y + step)) {
                worker.stop.store(true, Relaxed);
                break;
            }
        }
    };
    if threads > 1 && start < rows {
        if !dispatch(threads, Arc::new(work), cancelled) {
            return false;
        }
    } else {
        work(cancelled)
    }
    if probe.stop.load(Relaxed) {
        return false;
    }
    REJECTIONS.fetch_add(1, Relaxed);
    true
}

#[cfg(test)]
mod tests {
    #[cfg(not(target_os = "android"))]
    use super::super::search;
    fn reject(s: &Plane, t: &Plane, stats: &Statistics, percent: usize, low_power: bool) -> bool {
        super::reject(
            Arc::new(s.clone()),
            Arc::new(t.clone()),
            Arc::new(stats.clone()),
            percent,
            low_power,
            &mut || false,
        )
    }
    use super::*;
    fn fill(w: usize, h: usize, value: u8) -> Plane {
        Plane {
            bytes: vec![value; 3 * w * h],
            mask: vec![],
            w,
            h,
            c: 3,
        }
    }
    #[test]
    fn pixel_tails_and_rolling_sums() {
        let data: Vec<_> = (0..35).map(|i| i * 0x10203).collect();
        let mut packed = vec![];
        bgr(&data, &mut packed);
        assert_eq!(
            packed,
            data.iter()
                .flat_map(|p| p.to_le_bytes()[..3].to_vec())
                .collect::<Vec<_>>()
        );
        let color = [15, 55, 7];
        let mut cols = [0; 35];
        column(&packed, &color, &mut cols, true);
        column(&packed, &color, &mut cols, true);
        column(&packed, &color, &mut cols, false);
        for (i, c) in cols.iter().enumerate() {
            assert_eq!(*c, scalar_block(&packed[i * 3..i * 3 + 3], &color, None));
        }
    }
    #[test]
    fn never_excludes_near_threshold_or_last_window() {
        let t = fill(19, 17, 255);
        let stats = Statistics::new(&t);
        let mut s = fill(99, 70, 239);
        for single in [true, false] {
            assert!(reject(&s, &t, &stats, 95, single));
            assert!(!reject(&s, &t, &stats, 100, single));
            for y in s.h - t.h..s.h {
                s.bytes[((y + 1) * s.w - t.w) * 3..(y + 1) * s.w * 3].fill(240);
            }
            assert!(!reject(&s, &t, &stats, 95, single));
            s.bytes.fill(239);
        }
    }
    #[test]
    fn only_caller_checks_cancel_between_strips() {
        let owner = std::thread::current().id();
        let t = Arc::new(fill(16, 16, 254));
        let stats = Arc::new(Statistics::new(&t));
        let frame = Arc::new(fill(1184, 1024, 0));
        for single in [false, true] {
            let mut calls = 0;
            let rejected = super::reject(
                frame.clone(),
                t.clone(),
                stats.clone(),
                95,
                single,
                &mut || {
                    assert_eq!(owner, std::thread::current().id());
                    calls += 1;
                    calls >= 2
                },
            );
            assert!(!rejected);
            assert_eq!(calls, 2);
            assert_eq!(Arc::strong_count(&frame), 1);
        }
    }
    #[test]
    fn workers_cover_all_rows_and_release_jobs() {
        let t = fill(16, 16, 254);
        let stats = Statistics::new(&t);
        let mut s = fill(1184, 1024, 0);
        assert!(reject(&s, &t, &stats, 95, false));
        for y in s.h - t.h..s.h {
            s.bytes[((y + 1) * s.w - t.w) * 3..(y + 1) * s.w * 3].fill(254);
        }
        assert!(!reject(&s, &t, &stats, 95, false));
        let count = Arc::new(AtomicUsize::new(0));
        let token = count.clone();
        assert!(dispatch(
            4,
            Arc::new(move |_| {
                token.fetch_add(1, Relaxed);
            }),
            &mut || false
        ));
        assert!((1..=4).contains(&count.load(Relaxed)));
        assert_eq!(Arc::strong_count(&count), 1);
    }
    #[test]
    fn masks_conserve_error_and_budget() {
        for stride in [2, 7, 17] {
            let mut t = fill(35, 16, 200);
            t.mask = (0..t.w * t.h)
                .map(|i| if i % stride == 0 { 255 } else { 0 })
                .collect();
            let stats = Statistics::new(&t);
            let mut s = fill(107, 70, 0);
            assert!(reject(&s, &t, &stats, 95, false));
            for (i, &m) in t.mask.iter().enumerate() {
                if m != 0 {
                    let offset = ((s.h - t.h + i / t.w) * s.w + (s.w - t.w + i % t.w)) * 3;
                    s.bytes[offset..offset + 3].fill(200)
                }
            }
            assert!(!reject(&s, &t, &stats, 95, false));
            assert!(!reject(&s, &t, &stats, 95, true));
        }
        let mut t = fill(32, 32, 200);
        t.mask = vec![255; 32 * 32];
        t.mask[10] = 0;
        assert!(!reject(
            &fill(128, 96, 183),
            &t,
            &Statistics::new(&t),
            95,
            false
        ));
    }
    #[cfg(not(target_os = "android"))]
    #[test]
    fn repeated_miss_does_not_cache_screen() {
        let cfg = serde_json::json!({"width":96,"tw":16,"kind":"PinImage","rect":[0,0,96,64],
             "params":{"识别方式":"标准识别","相似度":"95"}});
        let target = [-1; 256];
        let mut pixels = vec![0; 96 * 64];
        assert!(search(&pixels, &target, &cfg).is_empty());
        assert!(search(&pixels, &target, &cfg).is_empty());
        for row in pixels.chunks_exact_mut(96).skip(48) {
            row[80..].fill(-1)
        }
        assert_eq!(search(&pixels, &target, &cfg), vec![[80, 48, 96, 64, 100]]);
    }
}
