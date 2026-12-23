//! 蓝图编辑状态。卡片坐标为 12 dp 整格，拖动余量不写入任务。
use super::scene::{Rect, Scene};
use std::{
    collections::BTreeMap,
    time::{Duration, Instant},
};
pub const CELL: f32 = 12.;
pub const BASE: i32 = 10000;
pub const BODY: i32 = 0;
pub const EYE: i32 = 1;
pub const LOCK: i32 = 2;
pub const COPY: i32 = 3;
pub const DELETE: i32 = 4;
pub const NOTE: i32 = 5;
pub const INPUT: i32 = 6;
pub const OUTPUT: i32 = 7;
pub const ENABLE: i32 = 8;
pub const INTERRUPT: i32 = 9;
pub const SHOW: i32 = 10;
pub const EXPAND: i32 = 11;
pub const RESTART: i32 = 12;
pub const DISPLAY: i32 = 13;
pub const LENGTH: i32 = 14;
pub const CONTENT: i32 = 15;
pub const FIXED: i32 = 16;
pub const ANCHOR: i32 = 17;
pub const GRAVITY: i32 = 18;
pub const CLIP: i32 = 32;
pub const OPTIONS: [&[&str]; 5] = [
    &["重新执行", "放弃执行", "并行执行"],
    &["集合显示", "单独显示"],
    &["短", "长"],
    &["左上", "上", "右上", "左", "中", "右", "左下", "下", "右下"],
    &["左上", "上", "右上", "左", "中", "右", "左下", "下", "右下"],
];
pub fn choices(field: i32) -> &'static [&'static str] {
    OPTIONS[match field {
        RESTART => 0,
        DISPLAY => 1,
        LENGTH => 2,
        ANCHOR => 3,
        _ => 4,
    }]
}
pub fn key(i: i32, f: i32) -> i32 {
    BASE + i * 64 + f
}
pub fn decode(k: i32) -> (i32, i32) {
    ((k - BASE) / 64, (k - BASE) % 64)
}
#[derive(Clone, PartialEq, Debug)]
pub struct Action {
    pub manual: bool,
    pub pos: [i32; 2],
    pub level: u8,
    pub locked: bool,
    pub next: Option<i32>,
    pub values: [usize; 19],
    pub menus: [i32; 19],
    pub note: String,
    pub content: String,
}
impl Action {
    pub fn new(manual: bool, pos: [i32; 2]) -> Self {
        let mut values = [0; 19];
        values[ENABLE as usize] = 1;
        values[ANCHOR as usize] = 4;
        Self {
            manual,
            pos,
            level: 2,
            locked: false,
            next: None,
            values,
            menus: std::array::from_fn(|i| i as i32),
            note: String::new(),
            content: String::new(),
        }
    }
    pub fn options(&self, f: i32) -> &'static [&'static str] {
        choices(self.menus[f as usize])
    }
    pub fn single(&self) -> bool {
        self.values[DISPLAY as usize] == 1
    }
    pub fn rows(&self) -> usize {
        match (self.manual, self.level) {
            (_, 0) => 0,
            (false, _) => 2,
            (true, 1) => 4,
            _ if self.single() => 10,
            _ => 7,
        }
    }
    pub fn note_height(&self) -> f32 {
        if self.note.is_empty() {
            0.
        } else {
            24.
        }
    }
    pub fn size(&self, incoming: bool) -> [f32; 2] {
        let top = !self.manual && (self.level != 0 || incoming);
        let bottom = self.level != 0 || self.next.is_some();
        let width = if self.rows() == 0 {
            156.
        } else if self.manual {
            312.
        } else {
            168. + (self.content.chars().count().saturating_sub(3).min(10) * 12) as f32
        };
        [
            width,
            90. + 36. * (self.rows() as f32 + top as u8 as f32 + bottom as u8 as f32)
                + self.note_height(),
        ]
    }
}
type Change = Vec<(i32, Option<Action>)>;
#[derive(Default)]
pub struct Graph {
    pub group: usize,
    pub jump: Option<[f32; 2]>,
    pub branches: Vec<i32>,
    pub area: Option<Rect>,
    pub moving: bool,
    pub front: Option<i32>,
    pub cards: BTreeMap<i32, Action>,
    serial: i32,
    undo: Vec<Change>,
    redo: Vec<Change>,
    pub selected: Vec<i32>,
    pub confirm: BTreeMap<i32, Instant>,
    pub offset: [f32; 2],
    pub wire: Option<(i32, [f32; 2])>,
    pub popup: i32,
    pub source: Option<i32>,
    pub place: Option<[i32; 2]>,
    pub last_pin: Option<(i32, Instant)>,
}
impl Graph {
    pub fn sample() -> Self {
        let mut g = Self::default();
        let mut start = Action::new(true, [0, 0]);
        start.next = Some(1);
        let mut end = Action::new(false, [0, 36]);
        end.content = "运行成功".into();
        g.cards.insert(0, start);
        g.cards.insert(1, end);
        g.serial = 2;
        g
    }
    pub fn incoming(&self, i: i32) -> Option<i32> {
        self.cards
            .iter()
            .find_map(|(&id, a)| (a.next == Some(i)).then_some(id))
    }
    // 每条历史只交换变动的卡片，删除和恢复同时处理指向它的执行线。
    fn swap(&mut self, delta: Change) -> Change {
        let mut old = vec![];
        for (id, new) in delta {
            if self.cards.get(&id) == new.as_ref() {
                continue;
            }
            old.push((
                id,
                if let Some(card) = new {
                    self.cards.insert(id, card)
                } else {
                    self.cards.remove(&id)
                },
            ));
        }
        self.selected.retain(|i| self.cards.contains_key(i));
        old
    }
    fn apply(&mut self, delta: Change) {
        let old = self.swap(delta);
        if old.is_empty() {
            return;
        }
        if self.undo.len() == 50 {
            self.undo.remove(0);
        }
        self.undo.push(old);
        self.redo.clear();
    }
    pub fn clear(&mut self) {
        self.jump = None;
        self.branches.clear();
        self.undo.clear();
        self.redo.clear();
        self.selected.clear();
        self.confirm.clear();
        self.popup = 0;
        self.offset = [0.; 2];
        self.wire = None;
        self.last_pin = None;
        self.moving = false;
        self.area = None;
        self.source = None;
        self.place = None;
    }
    pub fn history(&mut self, redo: bool) {
        let Some(delta) = (if redo {
            self.redo.pop()
        } else {
            self.undo.pop()
        }) else {
            return;
        };
        let inverse = self.swap(delta);
        self.confirm.clear();
        if redo {
            self.undo.push(inverse)
        } else {
            self.redo.push(inverse)
        }
    }
    pub fn available(&self, redo: bool) -> bool {
        if redo {
            !self.redo.is_empty()
        } else {
            !self.undo.is_empty()
        }
    }
    pub fn update(&mut self, i: i32, edit: impl FnOnce(&mut Action)) {
        if let Some(mut a) = self.cards.get(&i).cloned() {
            edit(&mut a);
            self.apply(vec![(i, Some(a))]);
        }
    }
    pub fn armed(&self, i: i32) -> bool {
        self.confirm
            .get(&i)
            .is_some_and(|at| at.elapsed() < Duration::from_millis(1500))
    }
    pub fn add(&mut self, mut a: Action) {
        let id = self.serial;
        self.serial += 1;
        let mut delta = vec![];
        if let Some(pin) = self.source.take() {
            let (i, f) = decode(pin);
            if f == INPUT {
                a.next = Some(i)
            } else if let Some(mut c) = self.cards.get(&i).cloned() {
                c.next = Some(id);
                delta.push((i, Some(c)))
            }
        }
        delta.push((id, Some(a)));
        self.apply(delta);
    }
    // 第一次追踪连线时保存相机，连续跳转不覆盖原来的位置。
    pub fn focus(&mut self, i: i32, view: Rect, pan: &mut [f32; 2], zoom: f32) {
        if !self.cards.contains_key(&i) {
            return;
        }
        self.jump.get_or_insert(*pan);
        let b = self.bounds(i, [(view.w - 234.) / 2., 62.], zoom * 0.75);
        *pan = [(view.w - b.w) / 2. - b.x, (view.h - b.h) / 2. - b.y];
        self.selected = vec![i];
        self.front = Some(i);
        self.popup = 0;
    }
    pub fn follow(&mut self, view: Rect, pan: &mut [f32; 2], zoom: f32) {
        let Some((pin, _)) = self.last_pin.take() else {
            return;
        };
        let (i, f) = decode(pin);
        self.branches = if f == OUTPUT {
            self.cards
                .get(&i)
                .and_then(|c| c.next)
                .into_iter()
                .collect()
        } else {
            self.cards
                .iter()
                .filter_map(|(&id, a)| (a.next == Some(i)).then_some(id))
                .collect()
        };
        match self.branches.len() {
            0 => {}
            1 => self.focus(self.branches[0], view, pan, zoom),
            _ => self.popup = 74,
        }
    }
    pub fn pin(&mut self, k: i32) {
        if self
            .last_pin
            .take()
            .is_some_and(|(pin, t)| pin == k && t.elapsed() < Duration::from_millis(300))
        {
            let (i, f) = decode(k);
            let delta = self
                .cards
                .iter()
                .filter(|(id, a)| {
                    if f == OUTPUT {
                        **id == i
                    } else {
                        a.next == Some(i)
                    }
                })
                .map(|(&id, a)| {
                    let mut b = a.clone();
                    b.next = None;
                    (id, Some(b))
                })
                .collect();
            self.apply(delta);
        } else {
            self.last_pin = Some((k, Instant::now()))
        }
    }
    pub fn click(&mut self, k: i32) -> i32 {
        let (i, f) = decode(k);
        let Some(a) = self.cards.get(&i) else {
            return 0;
        };
        if f == BODY {
            self.confirm.remove(&-1);
        }
        match f {
            BODY => {
                if self.selected.contains(&i) {
                    self.selected.retain(|id| *id != i)
                } else {
                    if self.selected.len() == 1 {
                        self.selected.clear()
                    }
                    self.selected.push(i)
                }
            }
            EYE => self.update(i, |a| {
                a.level = match a.level {
                    2 => 0,
                    0 if a.manual => 1,
                    _ => 2,
                }
            }),
            LOCK => self.update(i, |a| a.locked = !a.locked),
            COPY => {
                let mut copy = a.clone();
                copy.pos[0] += 1;
                copy.pos[1] += 1;
                copy.locked = false;
                copy.next = None;
                self.add(copy)
            }
            DELETE => {
                if !self.armed(i) {
                    self.confirm.insert(i, Instant::now());
                    return 17;
                }
                self.confirm.remove(&i);
                let mut delta = vec![(i, None)];
                for (&id, card) in &self.cards {
                    if card.next == Some(i) {
                        let mut before = card.clone();
                        before.next = None;
                        delta.push((id, Some(before)))
                    }
                }
                self.apply(delta)
            }
            ENABLE..=EXPAND | FIXED => self.update(i, |a| a.values[f as usize] ^= 1),
            RESTART | DISPLAY | LENGTH | ANCHOR | GRAVITY | NOTE | CONTENT => self.popup = k,
            INPUT | OUTPUT => {
                self.pin(k);
                if self.last_pin.is_some() {
                    return 20;
                }
            }
            _ => return 0,
        }
        1
    }
    pub fn settle(&mut self) {
        let shift = self.offset.map(|v| (v / CELL + 0.5).floor() as i32);
        self.offset = [0.; 2];
        let delta = self
            .selected
            .iter()
            .filter_map(|&i| {
                let mut a = self.cards.get(&i)?.clone();
                if a.locked {
                    return None;
                }
                a.pos[0] += shift[0];
                a.pos[1] += shift[1];
                Some((i, Some(a)))
            })
            .collect();
        self.apply(delta);
    }
    pub fn connect(&mut self, k: i32, target: i32) {
        if target < BASE {
            return;
        }
        let (i, f) = decode(k);
        let (j, g) = decode(target);
        if i == j || !matches!((f, g), (INPUT, OUTPUT) | (OUTPUT, INPUT)) {
            return;
        }
        let (from, to) = if f == OUTPUT { (i, j) } else { (j, i) };
        if self.cards.get(&to).is_some_and(|c| !c.manual && !c.locked)
            && self.cards.get(&from).is_some_and(|c| !c.locked)
        {
            self.update(from, |a| a.next = Some(to))
        }
    }
    pub fn bounds(&self, i: i32, origin: [f32; 2], z: f32) -> Rect {
        let a = &self.cards[&i];
        let [w, h] = a.size(self.incoming(i).is_some());
        let d = if self.selected.contains(&i) && !a.locked {
            self.offset
        } else {
            [0.; 2]
        };
        super::scene::rect(
            origin[0] + (a.pos[0] as f32 * CELL + d[0]) * z,
            origin[1] + (a.pos[1] as f32 * CELL + d[1]) * z,
            w * z,
            h * z,
        )
    }
    // 长按已连接的执行槽位时，同一输入的所有上游一起迁移。
    pub fn move_endpoint(&mut self, k: i32, target: i32) {
        if target < BASE || target == k {
            return;
        }
        let (i, f) = decode(k);
        let (j, to) = decode(target);
        if f != to || self.cards.get(&j).is_none_or(|c| c.locked) {
            return;
        }
        if f == INPUT {
            if self.cards[&j].manual || self.cards[&j].next == Some(i) {
                return;
            }
            let changes = self
                .cards
                .iter()
                .filter(|(_, a)| a.next == Some(i))
                .map(|(&id, a)| {
                    let mut b = a.clone();
                    b.next = Some(j);
                    (id, Some(b))
                })
                .collect();
            self.apply(changes)
        } else if f == OUTPUT {
            let mut a = self.cards[&i].clone();
            let mut b = self.cards[&j].clone();
            if a.next.is_none() || a.next == Some(j) {
                return;
            }
            b.next = a.next.take();
            self.apply(vec![(i, Some(a)), (j, Some(b))])
        }
    }
    // 多选复制重建内部执行线，外部线不随副本带入。
    pub fn batch(&mut self, command: i32) -> i32 {
        let mut delta = vec![];
        match command {
            70 => {
                let lock = !self.selected.iter().any(|i| self.cards[i].locked);
                for &i in &self.selected {
                    let mut a = self.cards[&i].clone();
                    a.locked = lock;
                    delta.push((i, Some(a)))
                }
            }
            71 => {
                let map: BTreeMap<_, _> = self
                    .selected
                    .iter()
                    .map(|&i| {
                        self.serial += 1;
                        (i, self.serial - 1)
                    })
                    .collect();
                for (&i, &j) in &map {
                    let mut a = self.cards[&i].clone();
                    a.locked = false;
                    a.pos[0] += 1;
                    a.pos[1] += 1;
                    a.next = a.next.and_then(|id| map.get(&id).copied());
                    delta.push((j, Some(a)))
                }
                self.selected = map.values().copied().collect();
                self.front = None
            }
            72 => {
                if !self.armed(-1) {
                    self.confirm.insert(-1, Instant::now());
                    return 17;
                }
                for (&i, a) in &self.cards {
                    if self.selected.contains(&i) {
                        delta.push((i, None))
                    } else if a.next.is_some_and(|j| self.selected.contains(&j)) {
                        let mut b = a.clone();
                        b.next = None;
                        delta.push((i, Some(b)))
                    }
                }
            }
            _ => return 0,
        }
        self.confirm.remove(&-1);
        self.apply(delta);
        1
    }
    // 框选按相交判断，不要求整张卡落进框中。
    pub fn select(&mut self, from: [f32; 2], to: [f32; 2], origin: [f32; 2], z: f32) {
        let r = super::scene::rect(
            from[0].min(to[0]),
            from[1].min(to[1]),
            (from[0] - to[0]).abs(),
            (from[1] - to[1]).abs(),
        );
        self.area = Some(r);
        self.selected = self
            .cards
            .keys()
            .copied()
            .filter(|&i| r.clip(self.bounds(i, origin, z)).is_some())
            .collect();
        self.confirm.remove(&-1);
    }
    pub fn drop_wire(&mut self, scene: &Scene, x: f32, y: f32, pan: [f32; 2], zoom: f32) {
        let Some((k, _)) = self.wire.take() else {
            return;
        };
        let target = scene.hit(x, y);
        if std::mem::take(&mut self.moving) {
            self.move_endpoint(k, target);
            return;
        }
        if target == 0 {
            self.popup = 45;
            self.source = Some(k);
            self.place = Some(Self::position(scene, x, y, pan, zoom))
        } else {
            self.connect(k, target)
        }
    }
    // 从开始动作沿执行出口排列。原版默认留四格，无入口的卡不参与。
    pub fn arrange(&mut self) {
        let mut x = 0;
        let mut delta = vec![];
        let mut seen = std::collections::BTreeSet::new();
        for (&root, _) in self.cards.iter().filter(|(_, a)| a.manual) {
            let mut cur = Some(root);
            let mut y = 0;
            let mut width = 0;
            while let Some(i) = cur {
                if !seen.insert(i) {
                    break;
                }
                let mut c = self.cards[&i].clone();
                let [w, h] = c.size(!c.manual);
                width = width.max((w / CELL).round() as i32);
                cur = c.next;
                if !c.locked {
                    c.pos = [x, y];
                    delta.push((i, Some(c)))
                }
                y += (h / CELL).round() as i32 + 4;
            }
            x += width + 4;
        }
        self.apply(delta);
    }
    pub fn position(scene: &Scene, x: f32, y: f32, pan: [f32; 2], zoom: f32) -> [i32; 2] {
        let step = CELL * zoom * 0.75;
        [
            ((x - (scene.graph.w - 234.) / 2. - pan[0]) / step) as i32,
            ((y - 62. - pan[1]) / step) as i32,
        ]
    }
}

// 48 dp 边缘带内按 16 ms 定时推进，停手时继续滚动。
pub fn edge(p: f32, size: f32) -> f32 {
    if size <= 0. {
        return 0.;
    }
    let zone = (size / 2.).min(48.);
    if p < zone {
        2. + 8. * ((zone - p) / zone).min(1.)
    } else if p > size - zone {
        -(2. + 8. * ((p - size + zone) / zone).min(1.))
    } else {
        0.
    }
}

// 与 PinView 的一次性复制值一致，选择型同时复制选项和选中项。
#[derive(Debug)]
pub enum Clip {
    Boolean(usize),
    Choice(i32, usize),
    Text(String),
}
impl Clip {
    pub fn compatible(&self, field: i32) -> bool {
        matches!(
            (self, field),
            (Self::Boolean(_), ENABLE..=EXPAND | FIXED)
                | (
                    Self::Choice(..),
                    RESTART | DISPLAY | LENGTH | ANCHOR | GRAVITY
                )
                | (Self::Text(_), CONTENT)
        )
    }
    pub fn use_on(cache: &mut Option<Self>, g: &mut Graph, i: i32, f: i32) {
        let a = &g.cards[&i];
        let j = f as usize;
        if cache.as_ref().is_some_and(|v| v.compatible(f)) {
            if let Some(item) = cache.take() {
                g.update(i, |card| match item {
                    Self::Boolean(v) => card.values[j] = v,
                    Self::Choice(menu, v) => {
                        card.menus[j] = menu;
                        card.values[j] = v
                    }
                    Self::Text(v) => card.content = v,
                })
            }
        } else {
            *cache = match f {
                ENABLE..=EXPAND | FIXED => Some(Self::Boolean(a.values[j])),
                RESTART | DISPLAY | LENGTH | ANCHOR | GRAVITY => {
                    Some(Self::Choice(a.menus[j], a.values[j]))
                }
                CONTENT => Some(Self::Text(a.content.clone())),
                _ => None,
            }
        }
    }
}
