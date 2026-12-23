//! 命名锁按运行实例和分支识别持有者；结束时释放本实例剩余的锁。
use super::*;
use std::sync::{
    atomic::{AtomicU64, Ordering},
    LazyLock,
};
#[derive(Default)]
struct Global {
    counters: HashMap<String, i64>,
    owners: HashMap<String, (u64, u64, u32)>,
}
static SHARED: LazyLock<Mutex<Global>> = LazyLock::new(Default::default);
static NEXT: AtomicU64 = AtomicU64::new(1);
pub(super) struct Owner(u64);
impl Default for Owner {
    fn default() -> Self {
        Self(NEXT.fetch_add(1, Ordering::Relaxed))
    }
}
impl Drop for Owner {
    fn drop(&mut self) {
        SHARED
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .owners
            .retain(|_, (id, ..)| *id != self.0);
    }
}
impl Owner {
    pub(super) fn add(&self, name: &str, delta: f64) -> i64 {
        let mut state = SHARED.lock().unwrap_or_else(|e| e.into_inner());
        let value = state
            .counters
            .entry(if name.is_empty() { "counter" } else { name }.into())
            .or_default();
        *value = value.wrapping_add((delta + 0.5).floor() as i64);
        *value
    }
    pub(super) fn lock(&self, name: &str, branch: u64, release: bool) -> bool {
        let name = if name.is_empty() { "lock" } else { name };
        let mut state = SHARED.lock().unwrap_or_else(|e| e.into_inner());
        if let Some((id, lane, count)) = state.owners.get_mut(name) {
            if (*id, *lane) != (self.0, branch) {
                return false;
            }
            if release {
                *count -= 1;
                if *count == 0 {
                    state.owners.remove(name);
                }
            } else {
                *count = count.saturating_add(1)
            }
        } else if !release {
            state.owners.insert(name.into(), (self.0, branch, 1));
        }
        true
    }
}
#[test]
fn lock_owner_reentrant_and_cleanup() {
    let a = Owner::default();
    let b = Owner::default();
    assert!(a.lock("test", 0, false) && a.lock("test", 0, false));
    assert!(!b.lock("test", 0, false) && !a.lock("test", 1, true));
    assert!(a.lock("test", 0, true));
    assert!(!b.lock("test", 0, false));
    drop(a);
    assert!(b.lock("test", 0, false));
    assert_eq!(b.add("unit", 2.), 2);
    assert_eq!(b.add("unit", -0.5), 2);
}
