//! 分支分别保存续点和就绪时间。等待分支不会占住 Android 工作线程。
use super::*;
use std::collections::VecDeque;
#[derive(Default)]
pub(super) struct Branches {
    serial: u64,
    pub(super) active: u64,
    pending: VecDeque<Lane>,
    pub(super) stop: bool,
}
struct Lane {
    id: u64,
    frames: Vec<Frame>,
    at: Instant,
}
impl Run {
    fn spawn_lane(&mut self, i: i32, n: usize) -> Option<u64> {
        let size = self.stack.len();
        self.branch(i, n);
        if self.stack.len() == size {
            return None;
        }
        self.branches.serial += 1;
        let id = self.branches.serial;
        self.branches.pending.push_back(Lane {
            id,
            frames: self.stack.split_off(size),
            at: Instant::now(),
        });
        Some(id)
    }
    pub(super) fn scheduled(&mut self, env: &Value) -> Result<Option<Value>, String> {
        let mut output = None;
        let mut delay = 0;
        if !self.stack.is_empty() {
            if let Some(event) = self.advance(env)? {
                delay = event["delay"]
                    .as_u64()
                    .unwrap_or_default()
                    .min(i32::MAX as u64);
                if event.get("delay").is_none() {
                    output = Some(event)
                }
            } else {
                self.stack.clear()
            }
        }
        if self.branches.stop {
            return Ok(None);
        }
        let scheduler = &mut self.branches;
        if !self.stack.is_empty() || delay > 0 {
            scheduler.pending.push_back(Lane {
                id: scheduler.active,
                frames: std::mem::take(&mut self.stack),
                at: Instant::now() + Duration::from_millis(delay),
            })
        }
        if let Some(idx) = scheduler
            .pending
            .iter()
            .enumerate()
            .min_by_key(|(_, l)| l.at)
            .map(|(n, _)| n)
        {
            let next = scheduler.pending.remove(idx).unwrap();
            if next.at <= Instant::now() {
                scheduler.active = next.id;
                self.stack = next.frames;
            } else {
                let ms = next
                    .at
                    .saturating_duration_since(Instant::now())
                    .as_millis()
                    .max(1);
                scheduler.pending.push_front(next);
                if output.is_none() {
                    return Ok(Some(json!({"delay":ms})));
                }
            }
            if output.is_none() {
                output = Some(json!({"delay":0}))
            }
        }
        Ok(output)
    }
    pub(super) fn parallel(&mut self, i: i32, count: i32, timeout: i32) -> Result<(), String> {
        let a = &self.graph.cards[&i];
        let last = a
            .ports()
            .iter()
            .filter(|&&f| a.port(f).is_some_and(|p| p.vertical && p.out))
            .count()
            .saturating_sub(1);
        if self.branches.pending.len() + last > 4096 {
            return Err("并行分支过多".into());
        }
        let ids = (0..last)
            .filter_map(|n| self.spawn_lane(i, n))
            .collect::<Vec<_>>();
        let need = if count <= 0 {
            ids.len()
        } else {
            ids.len().min(count as usize)
        };
        self.stack.push(Frame::Join {
            card: i,
            ids,
            need,
            start: Instant::now(),
            timeout,
            last,
        });
        Ok(())
    }
    pub(super) fn join_ready(&mut self, frame: Frame) -> bool {
        let Frame::Join {
            card,
            ref ids,
            need,
            start,
            timeout,
            last,
        } = frame
        else {
            unreachable!()
        };
        let left = self
            .branches
            .pending
            .iter()
            .filter(|lane| ids.contains(&lane.id))
            .count();
        let done = ids.len() - left >= need;
        if !done && (timeout <= 0 || start.elapsed().as_millis() < (timeout as u128)) {
            self.stack.push(frame);
            return false;
        }
        if last != usize::MAX {
            self.branches.pending.retain(|lane| !ids.contains(&lane.id));
        }
        if last == usize::MAX {
            self.put(card, "是否超时", (!done).to_string());
            self.branch(card, 0)
        } else {
            self.put(card, "结果", done.to_string());
            self.branch(card, last)
        }
        true
    }
    pub(super) fn asynchronous(
        &mut self,
        i: i32,
        kind: &str,
        handle: &str,
        timeout: i32,
    ) -> Result<bool, String> {
        if kind == "ASYNC" {
            if self.branches.pending.len() >= 4096 {
                return Err("异步分支过多".into());
            }
            let id = self
                .spawn_lane(i, 1)
                .map(|id| id.to_string())
                .unwrap_or_default();
            self.put(i, "句柄", id);
            return Ok(false);
        }
        let target = handle.parse::<u64>().ok();
        if kind == "CANCEL_ASYNC" {
            let before = self.branches.pending.len();
            self.branches
                .pending
                .retain(|lane| Some(lane.id) != target || lane.id == 0);
            self.put(
                i,
                "是否取消成功",
                (before != self.branches.pending.len()).to_string(),
            );
            return Ok(false);
        }
        let mut ids = self
            .branches
            .pending
            .iter()
            .filter_map(|l| (l.id != 0).then_some(l.id))
            .collect::<Vec<_>>();
        if let Some(n) = target.filter(|n| ids.contains(n)) {
            ids = vec![n]
        }
        self.stack.push(Frame::Join {
            card: i,
            need: ids.len(),
            ids,
            start: Instant::now(),
            timeout,
            last: usize::MAX,
        });
        Ok(true)
    }
}
