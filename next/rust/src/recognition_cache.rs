//! 模板缓存只保存模板字节与派生数据，不持有截屏、JNI 对象、坐标或识别结果。
use super::{ssd::Statistics, Image, Plane};
use std::{
    collections::VecDeque,
    mem::size_of,
    ops::Deref,
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, LazyLock, Mutex, MutexGuard,
    },
};

pub(super) const BUDGET: usize = 32 * 1024 * 1024;
pub(super) static CACHE: LazyLock<Cache> = LazyLock::new(|| Cache::new(BUDGET, 512));

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(super) enum Op {
    Original(u64),
    Gray,
    Scale(u64),
    Reduce(usize),
    Edge(i32),
    Statistics,
}
pub(super) struct Prepared {
    pub(super) image: Arc<Plane>,
    id: u64,
    epoch: u64,
    probe: AtomicBool,
}
pub(super) type Pattern = Arc<Prepared>;
impl Deref for Prepared {
    type Target = Plane;
    fn deref(&self) -> &Plane {
        &self.image
    }
}
impl Prepared {
    pub fn should_probe(&self) -> bool {
        self.probe.load(Ordering::Relaxed)
    }
    pub fn missed(&self, miss: bool) {
        self.probe.store(miss, Ordering::Relaxed)
    }
}
#[derive(Clone)]
enum Data {
    Image(Pattern),
    Stats(Arc<Statistics>),
}
struct Entry {
    parent: u64,
    op: Op,
    data: Data,
    rgba: Vec<i32>,
    bytes: usize,
}
#[derive(Default)]
struct State {
    lru: VecDeque<Entry>,
    used: usize,
    epoch: u64,
    next: u64,
    recent: [Option<u64>; 16],
    cursor: usize,
    hits: u64,
}
pub(super) struct Cache {
    state: Mutex<State>,
    budget: usize,
    limit: usize,
}
fn hint(im: Image) -> u64 {
    let mut hash = ((im.h as u64) << 32) | im.w as u64;
    for y in [0, im.h / 2, im.h - 1] {
        for x in [0, im.w / 2, im.w - 1] {
            hash = (hash ^ im.data[y * im.w + x] as u32 as u64).wrapping_mul(1099511628211);
        }
    }
    hash
}
impl State {
    // 九点指纹只用于跳过不同模板。原图必须再次核对全部 RGBA 和宽高。
    fn lookup(&mut self, parent: u64, op: Op, im: Option<Image>) -> Option<Data> {
        let idx = self.lru.iter().position(|e| {
            if e.op != op || e.parent != parent {
                return false;
            }
            if let Some(i) = im {
                matches!(&e.data,Data::Image(p)if p.w==i.w&&p.h==i.h&&e.rgba==i.data)
            } else {
                true
            }
        })?;
        let entry = self.lru.remove(idx)?;
        let result = entry.data.clone();
        self.lru.push_front(entry);
        self.hits += 1;
        Some(result)
    }
    fn publish(&mut self, entry: Entry, budget: usize, limit: usize) {
        while self.used + entry.bytes > budget || self.lru.len() >= limit {
            let old = self.lru.pop_back().expect("已检查单项预算");
            self.used -= old.bytes;
        }
        self.used += entry.bytes;
        self.lru.push_front(entry);
    }
}
impl Cache {
    pub fn new(budget: usize, limit: usize) -> Self {
        Self {
            state: Mutex::default(),
            budget,
            limit,
        }
    }
    fn lock(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }
    pub fn clear(&self) {
        let mut s = self.lock();
        let next = s.next;
        let epoch = s.epoch.wrapping_add(1);
        *s = State {
            epoch,
            next,
            ..State::default()
        };
    }
    pub fn snapshot(&self) -> [u64; 4] {
        let s = self.lock();
        [s.used as u64, s.lru.len() as u64, s.hits, s.epoch]
    }
    pub fn original(&self, im: Image, raw: bool) -> Pattern {
        let key = Op::Original(if raw { 0 } else { hint(im) });
        self.plane(None, key, Some(im), !raw, || {
            Some(Plane::from(im, [0, 0, im.w, im.h], false, true))
        })
        .unwrap()
    }
    pub fn derive(
        &self,
        p: &Pattern,
        op: Op,
        build: impl FnOnce() -> Option<Plane>,
    ) -> Option<Pattern> {
        self.plane(Some(p), op, None, p.id != 0, build)
    }
    // 耗时的转换在锁外进行。清理与构建并发时旧代数据只能服务在途请求。
    fn plane(
        &self,
        parent: Option<&Pattern>,
        op: Op,
        im: Option<Image>,
        enabled: bool,
        build: impl FnOnce() -> Option<Plane>,
    ) -> Option<Pattern> {
        let pid = parent.map_or(0, |p| p.id);
        let epoch = if enabled {
            let mut state = self.lock();
            if let Some(Data::Image(p)) = state.lookup(pid, op, im) {
                return Some(p);
            }
            parent.map_or(state.epoch, |p| p.epoch)
        } else {
            0
        };
        let image = build()?;
        let bytes = size_of::<Entry>()
            + size_of::<Prepared>()
            + size_of::<Plane>()
            + image.bytes.capacity()
            + image.mask.capacity()
            + im.map_or(0, |v| size_of_val(v.data));
        let make = |id| {
            Arc::new(Prepared {
                image: Arc::new(image),
                id,
                epoch,
                probe: AtomicBool::new(false),
            })
        };
        if !enabled || bytes > self.budget || self.limit == 0 {
            return Some(make(0));
        }
        let mut s = self.lock();
        if epoch != s.epoch {
            return Some(make(0));
        }
        if let Some(Data::Image(p)) = s.lookup(pid, op, im) {
            return Some(p);
        }
        if let Op::Original(code) = op {
            if s.used + bytes > self.budget || s.lru.len() >= self.limit {
                let frequent = s.recent.contains(&Some(code));
                let idx = s.cursor;
                s.recent[idx] = Some(code);
                s.cursor = (idx + 1) % s.recent.len();
                if !frequent {
                    return Some(make(0));
                }
            }
        }
        s.next += 1;
        let pattern = make(s.next);
        let rgba = im.map(|v| v.data.to_owned()).unwrap_or_default();
        s.publish(
            Entry {
                parent: pid,
                op,
                data: Data::Image(pattern.clone()),
                rgba,
                bytes,
            },
            self.budget,
            self.limit,
        );
        Some(pattern)
    }
    pub fn stats(&self, p: &Pattern) -> Arc<Statistics> {
        if p.id != 0 {
            if let Some(Data::Stats(stats)) = self.lock().lookup(p.id, Op::Statistics, None) {
                return stats;
            }
        }
        let stats = Arc::new(Statistics::new(p));
        let bytes = size_of::<Entry>() + stats.bytes();
        if p.id != 0 && bytes <= self.budget {
            let mut s = self.lock();
            if p.epoch == s.epoch {
                if let Some(Data::Stats(prior)) = s.lookup(p.id, Op::Statistics, None) {
                    return prior;
                }
                s.publish(
                    Entry {
                        parent: p.id,
                        op: Op::Statistics,
                        rgba: vec![],
                        bytes,
                        data: Data::Stats(stats.clone()),
                    },
                    self.budget,
                    self.limit,
                )
            }
        }
        stats
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn exact_content_and_shape_are_checked_after_fingerprint() {
        let cache = Cache::new(BUDGET, 512);
        let mut data = [-1; 128];
        let im = Image::new(&data, 16).unwrap();
        let first = cache.original(im, false);
        let hash = hint(im);
        assert!(Arc::ptr_eq(&first, &cache.original(im, false)));
        assert_eq!(cache.original(im, true).id, 0);
        assert_ne!(
            cache.original(Image::new(&data, 8).unwrap(), false).id,
            first.id
        );
        data[17] = 0;
        let second = Image::new(&data, 16).unwrap();
        assert_eq!(hint(second), hash);
        let changed = cache.original(second, false);
        assert_ne!(changed.id, first.id);
        assert_eq!(changed.mask[17], 0);
        assert!(first.mask.is_empty());
    }

    #[test]
    fn cache_admission_and_lru() {
        let cache = Cache::new(BUDGET, 2);
        let get = |n| cache.original(Image::new(&[n; 64], 8).unwrap(), false);
        let a = get(-1);
        let b = get(-2);
        assert_eq!(a.id, get(-1).id);
        assert_eq!(get(-3).id, 0);
        assert_ne!(get(-3).id, 0);
        assert_eq!(get(-1).id, a.id);
        assert_ne!(get(-2).id, b.id);
        assert_eq!(cache.snapshot()[1], 2);
        let tiny = Cache::new(100, 512);
        assert_eq!(
            tiny.original(Image::new(&[-1; 64], 8).unwrap(), false).id,
            0
        );
        assert_eq!(tiny.snapshot()[0], 0)
    }

    #[test]
    fn derived_versions_and_in_flight_clear() {
        let cache = Cache::new(BUDGET, 512);
        let p = cache.original(Image::new(&[-1; 256], 16).unwrap(), false);
        let get = || {
            cache
                .derive(&p, Op::Reduce(2), || Some(p.reduce(2)))
                .unwrap()
        };
        let child = std::thread::scope(|scope| {
            let a = scope.spawn(get);
            let b = get();
            assert!(Arc::ptr_eq(&b, &a.join().unwrap()));
            b
        });
        assert!(Arc::ptr_eq(&cache.stats(&p), &cache.stats(&p)));
        let scale = cache
            .derive(&p, Op::Scale(0.5f64.to_bits()), || Some(p.reduce(2)))
            .unwrap();
        assert_ne!(scale.id, child.id);
        assert_eq!(cache.snapshot()[1], 4);
        let stale = cache
            .derive(&p, Op::Reduce(4), || {
                cache.clear();
                Some(p.reduce(4))
            })
            .unwrap();
        assert_eq!(stale.id, 0);
        assert_eq!(get().id, 0);
        assert!(!Arc::ptr_eq(&cache.stats(&child), &cache.stats(&child)));
        assert_eq!(cache.snapshot(), [0, 0, 0, 1]);
    }
}
