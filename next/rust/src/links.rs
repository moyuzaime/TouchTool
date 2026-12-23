//! 新旧命中编号共用带方向的槽位，执行输出单连、数据输入单连。
use super::{catalog::*, graph::*};
use std::collections::BTreeMap;
impl Action {
    pub fn from_def(def: usize) -> Self {
        let d = &CAT.cards[def];
        let mut a = Action::new(d.id == "MANUAL_START", [0; 2]);
        if d.id != "MANUAL_START" && d.id != "SEND_TOAST" {
            a.model = Some(Model::new(def))
        }
        a
    }
    pub fn definition(&self) -> &'static Definition {
        &CAT.cards[self.model.as_ref().map_or_else(
            || {
                index(if self.manual {
                    "MANUAL_START"
                } else {
                    "SEND_TOAST"
                })
            },
            |m| m.def,
        )]
    }
    pub fn title(&self) -> &str {
        self.model
            .as_ref()
            .map_or_else(|| self.definition().title.as_str(), |m| m.title.as_str())
    }
    pub fn port(&self, f: i32) -> Option<&Pin> {
        if !is_slot(f) {
            return None;
        }
        if let Some(m) = &self.model {
            return m.pin(f).filter(|p| p.link && p.add.is_empty());
        }
        self.definition().pins.iter().find(|p| match f {
            INPUT => p.vertical && !p.out,
            OUTPUT => p.vertical && p.out,
            _ => {
                p.title
                    == match uid(f) {
                        0 => "内容",
                        1 => "时长",
                        2 => "中断条件",
                        3 => "触发界面",
                        4 => "自动展开",
                        _ => "",
                    }
            }
        })
    }
    pub fn ports(&self) -> Vec<i32> {
        if let Some(m) = &self.model {
            m.pins
                .iter()
                .filter(|p| p.link && p.add.is_empty() && m.visible(p, 2, false))
                .map(|p| field(p.uid, SLOT))
                .collect()
        } else if self.manual {
            vec![field(2, SLOT), OUTPUT, field(4, SLOT), field(3, SLOT)]
        } else {
            vec![INPUT, OUTPUT, field(0, SLOT), field(1, SLOT)]
        }
    }
    pub fn clicked_pin(&mut self, f: i32) {
        if let Some(m) = &mut self.model {
            match f % 8 {
                PLUS => m.insert(f),
                MINUS => m.remove(f),
                VALUE => {
                    if let Some(p) = m.pin_mut(f) {
                        p.value = (p.value != "true").to_string()
                    }
                }
                _ => {}
            }
        }
    }
}
impl Graph {
    pub fn port(&self, k: i32) -> Option<&Pin> {
        if k < BASE {
            return None;
        }
        let (i, f) = decode(k);
        self.cards.get(&i)?.port(f)
    }
    pub fn pairs(&self) -> Vec<(i32, i32)> {
        let mut pairs = vec![];
        for (&i, a) in &self.cards {
            if let Some(j) = a.next {
                pairs.push((key(i, OUTPUT), key(j, INPUT)))
            }
            for &(f, target) in &a.wires {
                pairs.push((key(i, f), target))
            }
        }
        pairs
    }
    pub fn opposite(&self, k: i32) -> Vec<i32> {
        self.pairs()
            .into_iter()
            .filter_map(|(a, b)| {
                if a == k {
                    Some(b)
                } else if b == k {
                    Some(a)
                } else {
                    None
                }
            })
            .collect()
    }
    pub fn linked(&self, k: i32) -> bool {
        !self.opposite(k).is_empty()
    }
    pub fn accepts(&self, k: i32, target: i32) -> bool {
        let Some(a) = self.port(k) else { return false };
        let Some(b) = self.port(target) else {
            return false;
        };
        decode(k).0 != decode(target).0 && a.can_pair(b) && !self.cards[&decode(target).0].locked
    }
    pub fn connect(&mut self, k: i32, target: i32) {
        self.rewire(k, target, false)
    }
    pub fn move_endpoint(&mut self, k: i32, target: i32) {
        self.rewire(k, target, true)
    }
    // 迁移和替换都在一次命令里完成。拒绝部分可连的多分支移动。
    fn rewire(&mut self, k: i32, target: i32, moving: bool) {
        if k == target || self.port(k).is_none() || self.cards[&decode(k).0].locked {
            return;
        }
        let other = if moving { self.opposite(k) } else { vec![k] };
        if other.is_empty() || !other.iter().all(|&p| self.accepts(p, target)) {
            return;
        }
        let mut pairs = self.pairs();
        if moving {
            pairs.retain(|&(a, b)| a != k && b != k)
        }
        for origin in other {
            let (from, to) = if self.port(origin).unwrap().out {
                (origin, target)
            } else {
                (target, origin)
            };
            let vertical = self.port(from).unwrap().vertical;
            pairs.retain(|&(a, b)| if vertical { a != from } else { b != to });
            pairs.push((from, to));
        }
        self.save_pairs(pairs)
    }
    pub fn disconnect(&mut self, k: i32) {
        let mut pairs = self.pairs();
        pairs.retain(|&(a, b)| a != k && b != k);
        self.save_pairs(pairs)
    }
    fn save_pairs(&mut self, pairs: Vec<(i32, i32)>) {
        self.apply_pairs(pairs, None)
    }
    // 切换实时模式时，原执行线的上下游直接相接。变量读写互换同时清空两侧数据线。
    fn change_mode(&mut self, i: i32, card: Action) {
        let variable = card.definition().id == "GET_OR_SET_VARIABLE";
        let mut pairs = self.pairs();
        let mut input = None;
        let mut output = None;
        pairs.retain(|&(a, b)| {
            if decode(a).0 == i {
                if self.port(a).is_some_and(|p| p.vertical) {
                    output = Some(b);
                    return false;
                }
                return !variable;
            }
            if decode(b).0 == i {
                if self.port(b).is_some_and(|p| p.vertical) {
                    input.get_or_insert(a);
                    return false;
                }
                return !variable;
            }
            true
        });
        if let (Some(a), Some(b)) = (input, output) {
            if decode(a).0 != decode(b).0 {
                pairs.push((a, b));
            }
        }
        self.apply_pairs(pairs, Some((i, card)));
    }
    fn apply_pairs(&mut self, pairs: Vec<(i32, i32)>, replacement: Option<(i32, Action)>) {
        let mut by_id: BTreeMap<i32, Vec<(i32, i32)>> = BTreeMap::new();
        for (k, to) in pairs {
            let (i, f) = decode(k);
            by_id.entry(i).or_default().push((f, to))
        }
        let mut delta = vec![];
        for (&i, a) in &self.cards {
            let mut edges = by_id.remove(&i).unwrap_or_default();
            let mut next = None;
            edges.retain(|&(f, to)| {
                if f == OUTPUT && decode(to).1 == INPUT {
                    next = Some(decode(to).0);
                    false
                } else {
                    true
                }
            });
            let new = replacement.as_ref().filter(|(id, _)| *id == i);
            if edges != a.wires || next != a.next || new.is_some() {
                let mut b = new.map_or(a, |(_, c)| c).clone();
                b.wires = edges;
                b.next = next;
                delta.push((i, Some(b)))
            }
        }
        self.apply(delta)
    }
    // 删除卡片或动态行时，同步记录所有受影响的上游。
    pub fn remove_or_update(&mut self, changes: Vec<(i32, Option<Action>)>) {
        let mut changes: BTreeMap<_, _> = changes.into_iter().collect();
        let mut affected = vec![];
        for (&id, a) in &self.cards {
            let Some(c) = changes.get(&id).map_or(Some(a), Option::as_ref) else {
                continue;
            };
            let keep = |(f, target): &(i32, i32)| {
                let (t, slot) = decode(*target);
                c.port(*f).is_some()
                    && changes
                        .get(&t)
                        .is_none_or(|a| a.as_ref().is_some_and(|d| d.port(slot).is_some()))
            };
            if !c.wires.iter().all(keep) {
                let mut b = c.clone();
                b.wires.retain(keep);
                affected.push((id, Some(b)))
            }
        }
        changes.extend(affected);
        self.apply(changes.into_iter().collect())
    }
    // 以手势开始时的行区间计算换位。越过相邻组的中线才交换，固定行截断拖动范围。
    pub fn drag_row(&mut self, start: i32, dx: f32, dy: f32, z: f32) {
        let (i, f) = decode(start);
        let Some(a) = self.cards.get(&i).filter(|a| !a.locked) else {
            return;
        };
        let Some(m) = a.model.as_ref() else { return };
        let Some(src) = m.pin(f).filter(|p| p.dynamic) else {
            return;
        };
        let l = m.layout(a.level, a.note_height(), &a.linked);
        let mut groups: Vec<(&Pin, f32, f32)> = vec![];
        for (j, b) in l.rows {
            let p = &m.pins[j];
            if (src.vertical, src.out) != (p.vertical, p.out) {
                continue;
            }
            let (lo, hi) = if src.vertical {
                (b.x, b.x + b.w)
            } else {
                (b.y, b.y + b.h)
            };
            if let Some((_, left, right)) = groups
                .last_mut()
                .filter(|(q, _, _)| q.bundle == p.bundle && q.dynamic && p.dynamic)
            {
                *left = left.min(lo);
                *right = right.max(hi);
            } else {
                groups.push((p, lo, hi));
            }
        }
        groups.sort_by(|a, b| a.1.total_cmp(&b.1));
        let Some(index) = groups
            .iter()
            .position(|(p, _, _)| p.bundle == src.bundle && p.dynamic)
        else {
            return;
        };
        let d = if src.vertical { dx } else { dy } / z;
        let mut target = start;
        let edge = if d < 0. {
            groups[index].1
        } else {
            groups[index].2
        };
        let mut n = index;
        while let Some(next) = n.checked_add_signed(if d < 0. { -1 } else { 1 }) {
            let Some(&(p, lo, hi)) = groups.get(next) else {
                break;
            };
            if !p.dynamic || (edge + d - (lo + hi) / 2.) * d.signum() < 0. {
                break;
            }
            target = key(i, field(p.uid, DRAG));
            n = next;
        }
        self.drag_pin = Some((start, target, dx, dy));
    }
    // 原版数字值直接在卡片中输入，复合坐标的每一项都是有符号整数。
    pub(crate) fn number_input(&self) -> i32 {
        if self.popup < BASE {
            return 14;
        }
        let (i, f) = decode(self.popup);
        if f < FIELD || (f < 65536 && f % 8 != VALUE) {
            return 14;
        }
        if f >= 65536 && uid(f) == 8 && self.cards.get(&i).is_some_and(|a| a.manual) {
            return 21;
        }
        let Some(p) = self
            .cards
            .get(&i)
            .and_then(|a| a.model.as_ref())
            .and_then(|m| m.pin(f))
        else {
            return 14;
        };
        if p.dynamic && p.title == "针脚名" || f >= 65536 && f % 8 >= 5 {
            return 14;
        }
        if f >= 65536 {
            return 21;
        }
        match p.class() {
            "PinInteger" | "PinLong" => 21,
            "PinDouble" | "PinFloat" => 22,
            _ => 14,
        }
    }
    // 编辑中间态（如单个负号）不覆盖上次有效值。整次输入只记一条撤销命令。
    pub(crate) fn commit_number(&mut self, text: &str) {
        let (i, f) = decode(self.popup);
        self.update(i, |a| {
            let Some(p) = (if a.manual && uid(f) == 8 {
                Some(&mut a.point)
            } else {
                a.model.as_mut().and_then(|m| m.pin_mut(f))
            }) else {
                return;
            };
            let v = text.trim();
            if f >= 65536 {
                if v.parse::<i32>().is_ok() {
                    p.set_part((f % 8) as usize, v);
                }
                return;
            }
            let valid = match p.class() {
                "PinInteger" => v.parse::<i32>().is_ok(),
                "PinLong" => v.parse::<i64>().is_ok(),
                "PinDouble" => v.parse::<f64>().is_ok_and(f64::is_finite),
                "PinFloat" => v.parse::<f32>().is_ok_and(f32::is_finite),
                _ => false,
            };
            if valid {
                p.value = v.to_string()
            }
        });
    }
    pub fn edit_pin(&mut self, k: i32) -> i32 {
        let (i, f) = decode(k);
        let Some(a) = self.cards.get(&i) else {
            return 0;
        };
        if is_slot(f) {
            self.pin(k);
            return if self.last_pin.is_some() { 20 } else { 1 };
        }
        if a.manual && uid(f) == 8 {
            self.popup = k;
            return if f >= 65536 { 14 } else { 31 };
        }
        let Some(pin) = a.model.as_ref().and_then(|m| m.pin(f)) else {
            return 0;
        };
        if f % 8 == VALUE && f < 65536 && crate::screen_picker::supported(pin) {
            self.popup = k;
            return 31;
        }
        if (f % 8 == VALUE || f >= 65536)
            && !(pin.dynamic && pin.title == "针脚名")
            && matches!(pin.class(), "PinDate" | "PinTime" | "PinPeriodic")
        {
            return self.open_temporal(k);
        }
        if f >= 65536 {
            if pin.class() == "PinValueArea" && f % 8 == 2 {
                self.update(i, |a| {
                    a.model
                        .as_mut()
                        .unwrap()
                        .pin_mut(f)
                        .unwrap()
                        .toggle_range_lock()
                });
                return 1;
            }
            self.popup = k;
            return 14;
        }
        match f % 8 {
            VALUE if pin.class() != "PinBoolean" || pin.dynamic && pin.title == "针脚名" => {
                self.popup = k;
                self.options_offset = 0.;
                return if pin.options.is_empty() || pin.dynamic && pin.title == "针脚名" {
                    14
                } else {
                    1
                };
            }
            PLUS | MINUS | VALUE => {
                let mut card = a.clone();
                card.clicked_pin(f);
                if f % 8 == VALUE
                    && pin.origin == 2
                    && matches!(
                        a.definition().id.as_str(),
                        "GET_OR_SET_VARIABLE"
                            | "GET_IMAGE"
                            | "GET_ALL_RUNNING_TASK"
                            | "GET_OCR_TEXT"
                    )
                {
                    self.change_mode(i, card);
                } else {
                    self.remove_or_update(vec![(i, Some(card))])
                }
            }
            DUP => {
                if let Some(value) = self.clipboard.take().filter(|p| p.class() == pin.class()) {
                    self.update(i, |a| {
                        let p = a.model.as_mut().unwrap().pin_mut(f).unwrap();
                        p.value = value.value;
                        p.object_id = value.object_id;
                        p.caption = value.caption;
                        p.icon = value.icon;
                        p.range_lock = None;
                        p.options = value.options;
                        p.index = value.index;
                        p.keys = value.keys;
                    });
                } else {
                    self.clipboard = Some(pin.clone())
                }
            }
            _ => {}
        }
        1
    }
}
