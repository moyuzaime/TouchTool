//! 蓝图编辑状态。卡片坐标为 12 dp 整格，拖动余量不写入任务。
use super::catalog::*;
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
    if f >= FIELD {
        0x10000000 + i * 131072 + f
    } else {
        BASE + i * 64 + f
    }
}
pub fn decode(k: i32) -> (i32, i32) {
    if k >= 0x10000000 {
        ((k - 0x10000000) / 131072, k % 131072)
    } else {
        ((k - BASE) / 64, (k - BASE) % 64)
    }
}
#[derive(Clone, PartialEq, Debug, serde::Serialize, serde::Deserialize)]
pub struct Action {
    pub reference: Option<u64>,
    pub model: Option<Model>,
    pub point: Pin,
    pub wires: Vec<(i32, i32)>,
    #[serde(skip)]
    pub linked: Vec<i32>,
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
            model: None,
            point: if manual {
                let mut p = CAT.cards[index("MANUAL_START")].pins[8].clone();
                p.uid = 8;
                p
            } else {
                Pin::default()
            },
            reference: None,
            wires: vec![],
            linked: vec![],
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
        if let Some(m) = &self.model {
            let l = m.layout(self.level, self.note_height(), &self.linked);
            return [l.w, l.h];
        }
        let top = !self.manual && (self.level != 0 || incoming);
        let bottom =
            self.level != 0 || self.next.is_some() || self.wires.iter().any(|(f, _)| *f == OUTPUT);
        let width = if self.rows() == 0 {
            156.
        } else if self.manual {
            if self.single() {
                336.
            } else {
                312.
            }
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
    pub task_menu: crate::task_menu::TaskMenu,
    model_options: [Vec<String>; 2],
    pub picker: super::picker::Picker,
    pub clipboard: Option<Pin>,
    pub options_offset: f32,
    pub resizing: Option<(i32, f32, f32)>,
    pub temporal: [i64; 3],
    pub apps: Option<crate::apps::Picker>,
    pub task_id: u64,
    pub expanded: Option<crate::expanded::Dialog>,
    pub fields: crate::editors::Fields,
    pub icons: Option<crate::shortcut::Dialog>,
    pub gamepad: Option<crate::gamepad::Dialog>,
    pub drag_pin: Option<(i32, i32, f32, f32)>,
    pub group: usize,
    pub jump: Option<[f32; 2]>,
    pub branches: Vec<i32>,
    pub area: Option<Rect>,
    pub moving: bool,
    pub front: Option<i32>,
    pub cards: BTreeMap<i32, Action>,
    pub(crate) serial: i32,
    undo: Vec<Change>,
    redo: Vec<Change>,
    pub selected: Vec<i32>,
    pub confirm: BTreeMap<i32, Instant>,
    pub offset: [f32; 2],
    pub wire: Option<(i32, [f32; 2])>,
    pub popup: i32,
    pub source: Option<i32>,
    pub pending_move: Option<i32>,
    pub place: Option<[i32; 2]>,
    pub last_pin: Option<(i32, Instant)>,
}
impl Graph {
    // 复制子图时保留卡片编号分配位置，手势和撤销记录由新文档独立维护。
    pub(crate) fn copy_document(&self) -> Self {
        let mut task_menu = crate::task_menu::TaskMenu::default();
        task_menu.settings = self.task_menu.settings.clone();
        Self {
            task_menu,
            task_id: self.task_id,
            cards: self.cards.clone(),
            serial: self.serial,
            ..Default::default()
        }
    }

    // 仅从真实连线恢复针脚占用状态，不写入撤销历史。
    pub(crate) fn rebuild_links(&mut self) {
        self.swap(vec![]);
    }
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
        self.cards.iter().find_map(|(&id, a)| {
            (a.next == Some(i) || a.wires.iter().any(|(_, t)| *t == key(i, INPUT))).then_some(id)
        })
    }
    // 每条历史只交换变动的卡片，删除和恢复同时处理指向它的执行线。
    // 模型选项跟随已安装列表，撤销旧卡片也不能恢复已删除模型。
    pub(super) fn set_model_options(&mut self, options: &[Vec<String>; 2]) {
        self.model_options.clone_from(options);
        for card in self.cards.values_mut() {
            Self::bind_model(card, options);
        }
    }
    fn bind_model(card: &mut Action, options: &[Vec<String>; 2]) {
        let kind = match card.definition().id.as_str() {
            "GET_OCR_TEXT" | "FIND_OCR_TEXT" | "IS_OCR_TEXT_EXIST" => 0,
            "YOLO_DETECT" => 1,
            _ => return,
        };
        if let Some(pin) = card.model.as_mut().and_then(|m| {
            m.pins
                .iter_mut()
                .find(|p| p.title == "模型" && p.class() == "PinSingleSelect")
        }) {
            pin.options.clone_from(&options[kind]);
            if pin.index as usize >= pin.options.len() {
                pin.index = 0
            }
        }
    }
    fn swap(&mut self, delta: Change) -> Change {
        let mut old = vec![];
        for (id, new) in delta {
            if self.cards.get(&id) == new.as_ref() {
                continue;
            }
            old.push((
                id,
                if let Some(mut card) = new {
                    Self::bind_model(&mut card, &self.model_options);
                    self.cards.insert(id, card)
                } else {
                    self.cards.remove(&id)
                },
            ));
        }
        for a in self.cards.values_mut() {
            a.linked.clear()
        }
        for (a, b) in self.pairs() {
            for k in [a, b] {
                let (i, f) = decode(k);
                if f >= FIELD {
                    if let Some(card) = self.cards.get_mut(&i) {
                        card.linked.push(uid(f))
                    }
                }
            }
        }
        self.selected.retain(|i| self.cards.contains_key(i));
        old
    }
    pub(super) fn apply(&mut self, delta: Change) {
        // 公式的文本输入接线时不再保留字母行。与该次连线同一条命令回滚。
        let mut old = self.swap(delta);
        // 推导出的类型变化与本次接线共用同一条撤销记录。
        let inferred = self.collection_changes(&old);
        if !inferred.is_empty() {
            let touched: std::collections::BTreeSet<_> = old.iter().map(|(i, _)| *i).collect();
            old.extend(
                self.swap(inferred)
                    .into_iter()
                    .filter(|(i, _)| !touched.contains(i)),
            );
        }
        let mut candidates = std::collections::BTreeSet::new();
        for (id, prev) in &old {
            candidates.insert(*id);
            for card in prev.iter().chain(self.cards.get(id)) {
                for &(_, target) in &card.wires {
                    let (to, slot) = decode(target);
                    if slot == field(0, SLOT) {
                        candidates.insert(to);
                    }
                }
            }
        }
        let formula: Vec<_> = candidates
            .into_iter()
            .filter_map(|id| {
                let a = self.cards.get(&id)?;
                (a.definition().id == "MATH_EXPRESSION").then_some((id, a.linked.contains(&0)))
            })
            .collect();
        if !formula.is_empty() {
            let mut changes = BTreeMap::new();
            for (id, linked) in formula {
                let mut a = self.cards[&id].clone();
                a.model.as_mut().unwrap().expression(linked);
                changes.insert(id, a);
            }
            let mut clean = Vec::new();
            for (&id, a) in &self.cards {
                let keep = |&(_, k): &(i32, i32)| {
                    let (j, f) = decode(k);
                    changes.get(&j).is_none_or(|dest| dest.port(f).is_some())
                };
                if changes.contains_key(&id) || !a.wires.iter().all(keep) {
                    let mut c = changes.get(&id).unwrap_or(a).clone();
                    c.wires.retain(keep);
                    clean.push((id, Some(c)));
                }
            }
            let touched: std::collections::BTreeSet<_> = old.iter().map(|(id, _)| *id).collect();
            old.extend(
                self.swap(clean)
                    .into_iter()
                    .filter(|(id, _)| !touched.contains(id)),
            );
        }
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
        self.apps = None;
        self.icons = None;
        self.expanded = None;
        self.fields = Default::default();
        self.gamepad = None;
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
        self.drag_pin = None;
        self.resizing = None;
        self.picker.close();
        self.moving = false;
        self.area = None;
        self.source = None;
        self.pending_move = None;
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
        if self.serial >= 14000 {
            return;
        }
        if a.definition().single
            && self
                .cards
                .values()
                .any(|c| c.definition().id == a.definition().id)
        {
            return;
        }
        let id = self.serial;
        self.serial += 1;
        if a.definition().id == "OUT_CALL_START" {
            if let Some(p) = a
                .model
                .as_mut()
                .and_then(|m| m.pins.iter_mut().find(|p| p.class() == "PinUrlString"))
            {
                p.value = format!("tt://do_action?TASK_ID={}&ACTION_ID={id}", self.task_id);
            }
        }
        // 空白处加卡先落入画布，自动连接另记一次，找不到兼容槽位也保留新卡。
        let moving = self.pending_move.take();
        let source = self.source.take();
        self.apply(vec![(id, Some(a))]);
        let Some(k) = source else { return };
        let card = &self.cards[&id];
        let Some(slot) = card.ports().into_iter().find(|&f| {
            let target = key(id, f);
            if let Some(start) = moving {
                self.opposite(start)
                    .iter()
                    .all(|&end| self.accepts(end, target))
            } else {
                self.accepts(k, target)
            }
        }) else {
            return;
        };
        if let Some(start) = moving {
            self.move_endpoint(start, key(id, slot))
        } else {
            self.connect(k, key(id, slot))
        }
    }
    // 第一次追踪连线时保存相机，连续跳转不覆盖原来的位置。
    pub fn focus(&mut self, i: i32, view: Rect, pan: &mut [f32; 2], zoom: f32) {
        if !self.cards.contains_key(&i) {
            return;
        }
        self.jump.get_or_insert(*pan);
        let b = self.bounds(i, [(view.w - 234.) / 2., 62.], zoom * 0.75);
        *pan = [(view.w - b.w) / 2. - b.x, (view.h - b.h) / 3. - b.y];
        self.selected = vec![i];
        self.front = Some(i);
        self.popup = 0;
    }
    pub fn follow(&mut self, view: Rect, pan: &mut [f32; 2], zoom: f32) {
        let Some((pin, _)) = self.last_pin.take() else {
            return;
        };
        self.branches = self.opposite(pin).iter().map(|&p| decode(p).0).collect();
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
            self.disconnect(k);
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
                    0 if a.manual
                        || a.model
                            .as_ref()
                            .is_some_and(|m| m.pins.iter().any(|p| p.hidden)) =>
                    {
                        1
                    }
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
                copy.wires.clear();
                copy.linked.clear();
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
                self.remove_or_update(delta)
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
                if self.selected.len() > (14000 - self.serial) as usize {
                    return 0;
                }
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
                    a.wires = a
                        .wires
                        .iter()
                        .filter_map(|&(f, k)| {
                            let (t, slot) = decode(k);
                            map.get(&t).map(|id| (f, key(*id, slot)))
                        })
                        .collect();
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
        self.remove_or_update(delta);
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
        let moving = std::mem::take(&mut self.moving);
        if target == 0 {
            self.picker.open();
            self.popup = 45;
            self.pending_move = moving.then_some(k);
            self.source = if moving {
                self.opposite(k).first().copied()
            } else {
                Some(k)
            };
            self.place = Some(Self::position(scene, x, y, pan, zoom))
        } else if moving {
            self.move_endpoint(k, target)
        } else {
            self.connect(k, target)
        }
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
