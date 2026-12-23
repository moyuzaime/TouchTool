//! Debug 导出的原版动作、针脚模板与连线类型。只加载一次，实例不共享编辑状态。
use super::{
    graph::*,
    scene::{rect, Rect},
};
use serde::{Deserialize, Serialize};
#[path = "temporal.rs"]
pub(crate) mod temporal;
use std::{collections::BTreeMap, sync::LazyLock};
#[derive(Deserialize)]
pub struct Group {
    pub title: String,
    pub items: Vec<String>,
}
#[derive(Deserialize)]
pub struct Rule {
    pub pin: usize,
    pub states: Vec<String>,
}
#[derive(Deserialize)]
pub struct Definition {
    pub id: String,
    pub title: String,
    pub pinyin: String,
    #[serde(default)]
    pub desc: String,
    pub icon: String,
    pub single: bool,
    pub start: bool,
    pub width: f32,
    pub height: f32,
    pub layout: String,
    pub pins: Vec<Pin>,
    pub rules: Vec<Rule>,
}
#[derive(Deserialize)]
pub struct Catalog {
    pub groups: Vec<Group>,
    pub cards: Vec<Definition>,
    pub links: BTreeMap<String, Vec<String>>,
}
pub static CAT: LazyLock<Catalog> =
    LazyLock::new(|| serde_json::from_str(include_str!("cards.json")).expect("已校验的卡片目录"));
pub fn index(id: &str) -> usize {
    CAT.cards
        .iter()
        .position(|d| d.id == id)
        .expect("动作注册缺失")
}
pub fn matches(name: &str, pinyin: &str, query: &str) -> bool {
    let q = query.to_lowercase();
    let p = pinyin.to_lowercase();
    name.to_lowercase().contains(&q)
        || p.contains(&q)
        || p.replace(',', "").contains(&q)
        || p.split(',')
            .filter_map(|s| s.chars().next())
            .collect::<String>()
            .contains(&q)
}
// 额外命中编号与旧版双卡控件编号分离。针脚排序不会改变槽位身份。
pub const FIELD: i32 = 64;
pub const SLOT: i32 = 0;
pub const VALUE: i32 = 1;
pub const PLUS: i32 = 2;
pub const MINUS: i32 = 3;
pub const DRAG: i32 = 4;
pub const DUP: i32 = 5;
pub fn field(uid: i32, part: i32) -> i32 {
    FIELD + uid * 8 + part
}
// 复合值的子控件使用独立号段，避免第零项被当作可连线的槽位。
pub fn component(uid: i32, index: usize) -> i32 {
    65536 + uid * 8 + index as i32
}
pub fn uid(f: i32) -> i32 {
    if f >= 65536 {
        (f - 65536) / 8
    } else {
        (f - FIELD) / 8
    }
}
pub fn is_slot(f: i32) -> bool {
    matches!(f, INPUT | OUTPUT) || (FIELD..65536).contains(&f) && f % 8 == SLOT
}
#[derive(Default, Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(default)]
pub struct Pin {
    #[serde(rename = "type")]
    pub kind: String,
    pub title: String,
    pub out: bool,
    pub vertical: bool,
    pub dynamic: bool,
    pub hidden: bool,
    pub always: bool,
    pub visible: bool,
    pub link: bool,
    pub color: u32,
    pub add: Vec<Pin>,
    pub options: Vec<String>,
    pub keys: Vec<String>,
    pub descriptions: Vec<String>,
    pub index: i32,
    pub value: String,
    #[serde(rename = "box")]
    pub frame: Vec<f32>,
    pub slot: Vec<f32>,
    #[serde(rename = "titleBox")]
    pub label: Vec<f32>,
    pub widget: Vec<f32>,
    pub copy: Vec<f32>,
    pub remove: Vec<f32>,
    pub uid: i32,
    pub bundle: i32,
    #[serde(with = "pin_origin")]
    pub origin: usize,
    pub range_lock: Option<bool>,
    pub object_id: Option<u64>,
    pub caption: String,
    pub icon: String,
}
// 动态行的占位值跨 Android JSON 往返时必须落在有符号整数范围内。
mod pin_origin {
    use super::*;
    pub fn serialize<S: serde::Serializer>(value: &usize, s: S) -> Result<S::Ok, S::Error> {
        s.serialize_i64(if *value == usize::MAX {
            -1
        } else {
            *value as i64
        })
    }
    pub fn deserialize<'de, D: serde::Deserializer<'de>>(d: D) -> Result<usize, D::Error> {
        let value = i64::deserialize(d)?;
        if value < -1 {
            return Err(serde::de::Error::custom("原始针脚索引无效"));
        }
        Ok(if value < 0 {
            usize::MAX
        } else {
            value as usize
        })
    }
}
pub(crate) fn text_width(text: &str) -> f32 {
    text.chars()
        .map(|c| if c.is_ascii() { 6.5 } else { 12.5 })
        .sum()
}
impl Pin {
    pub(crate) fn init_temporal(&mut self) {
        temporal::init(self)
    }
    pub fn class(&self) -> &str {
        self.kind.split('/').next().unwrap_or("")
    }
    // 区域保留分辨率前缀，位置与数值范围分别按原控件的括号格式回写。
    pub fn parts(&self) -> Vec<String> {
        self.value
            .rsplit('(')
            .next()
            .unwrap_or_default()
            .trim_end_matches(')')
            .split(',')
            .map(|v| v.trim().to_owned())
            .collect()
    }
    pub fn range_locked(&self) -> bool {
        self.range_lock
            .unwrap_or_else(|| self.value.split_once(',').is_some_and(|(a, b)| a == b))
    }
    pub fn toggle_range_lock(&mut self) {
        if self.class() == "PinValueArea" {
            let locked = self.range_locked();
            if let Some((low, _)) = self.value.split_once(',') {
                self.value = format!("{low},{low}");
                self.range_lock = Some(!locked);
            }
        }
    }
    pub fn set_part(&mut self, index: usize, value: &str) {
        let mut parts = self.parts();
        if index >= parts.len() {
            return;
        }
        parts[index] = value.trim().parse::<i32>().unwrap_or_default().to_string();
        if let Some((prefix, _)) = self.value.split_once('(') {
            self.value = format!("{}({})", prefix, parts.join(","));
        } else if self.class() == "PinValueArea" && parts.len() == 2 {
            let locked = self.range_locked();
            if locked {
                parts[1] = parts[0].clone();
            }
            self.range_lock = Some(locked);
            self.value = parts.join(",");
        }
    }
    pub fn choice(&self) -> usize {
        if self.class() == "PinBoolean" {
            usize::from(self.value == "true")
        } else {
            self.index.max(0) as usize
        }
    }
    pub fn multi(&self) -> bool {
        self.class().starts_with("PinMultiSelect")
    }
    pub fn show(&self) -> &str {
        if !self.caption.is_empty() {
            return &self.caption;
        }
        if self.multi() {
            &self.value
        } else {
            self.options.get(self.index as usize).unwrap_or(&self.value)
        }
    }
    // 首次显现的针脚没有原始测量值，沿用对应控件在 320dpi 下的宽度。
    pub fn widget_width(&self) -> f32 {
        match self.class() {
            "PinPoint" => 148.,
            "PinArea" => 196.,
            "PinBoolean" => 52.,
            "PinValueArea" => 120.,
            "PinMultiSelect" => 36. + text_width(self.show()).min(196.),
            "PinSingleSelect" => 42. + text_width(self.show()),
            "PinMultiSelectDropdown" => {
                42. + if self.value.is_empty() {
                    25.
                } else {
                    text_width(&self.value)
                }
            }
            "PinNodePathTextString" => 92.,
            "PinList" => 0.,
            "PinNodeFilterList" => 110.,
            _ => 56.,
        }
    }
    // 选项变宽时，行内其他按钮也须同步后移。
    pub fn growth(&self, def: usize) -> f32 {
        if matches!(self.class(), "PinApplication" | "PinApplications") {
            return crate::apps::growth(self);
        }
        if self.widget.len() != 4
            || !matches!(
                self.class(),
                "PinMultiSelect"
                    | "PinSingleSelect"
                    | "PinMultiSelectDropdown"
                    | "PinString"
                    | "PinSingleLineString"
            )
        {
            return 0.;
        }
        if CAT.cards[def]
            .pins
            .get(self.origin)
            .is_some_and(|p| p.value == self.value && p.index == self.index)
        {
            return 0.;
        }
        let w = if self.options.is_empty() {
            (text_width(self.show()) + 16.).clamp(56., 240.)
        } else {
            self.widget_width().min(240.)
        };
        w - self.widget[2] * 0.5
    }
    pub fn can_pair(&self, other: &Pin) -> bool {
        if self.out == other.out
            || !self.link
            || !other.link
            || !self.add.is_empty()
            || !other.add.is_empty()
        {
            return false;
        }
        let (a, b) = if self.out {
            (self, other)
        } else {
            (other, self)
        };
        if a.class() == b.class()
            && matches!(a.class(), "PinList" | "PinMap")
            && a.keys
                .iter()
                .zip(&b.keys)
                .any(|(x, y)| !x.is_empty() && !y.is_empty() && x != y)
        {
            return false;
        }
        CAT.links.get(&a.kind).is_some_and(|v| v.contains(&b.kind))
    }
    pub fn change(&mut self, idx: usize) {
        if idx >= self.options.len() {
            return;
        }
        if self.multi() {
            let mut set: Vec<&str> = self.value.lines().collect();
            let option = self.options[idx].as_str();
            if set.contains(&option) {
                set.retain(|v| *v != option)
            } else {
                set.push(option);
                set.sort_by_key(|s| self.options.iter().position(|o| o == s))
            }
            self.value = set.join("\n")
        } else {
            self.index = idx as i32
        }
    }
}
// 存档用动作标识，目录顺序改变不影响已有蓝图。
mod action_key {
    use super::*;
    pub fn serialize<S: serde::Serializer>(def: &usize, serializer: S) -> Result<S::Ok, S::Error> {
        let item = CAT
            .cards
            .get(*def)
            .ok_or_else(|| serde::ser::Error::custom("动作不存在"))?;
        serializer.serialize_str(&item.id)
    }
    pub fn deserialize<'de, D: serde::Deserializer<'de>>(d: D) -> Result<usize, D::Error> {
        let id = String::deserialize(d)?;
        CAT.cards
            .iter()
            .position(|a| a.id == id)
            .ok_or_else(|| serde::de::Error::custom("未知动作"))
    }
}
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Model {
    #[serde(with = "action_key")]
    pub def: usize,
    pub pins: Vec<Pin>,
    pub title: String,
    pub(crate) serial: i32,
    pub text_size: Option<[f32; 2]>,
}
impl Model {
    pub fn new(def: usize) -> Self {
        let d = &CAT.cards[def];
        let mut pins = d.pins.clone();
        let count = pins.len() as i32;
        let mut grouped = 0;
        let mut bundle = 0;
        let size = pins.iter().map(|p| p.add.len()).max().unwrap_or(1).max(1);
        for (i, p) in pins.iter_mut().enumerate() {
            p.uid = i as i32;
            temporal::init(p);
            p.origin = i;
            if p.dynamic {
                if grouped % size == 0 {
                    bundle = i as i32 + 1
                }
                grouped += 1;
                p.bundle = bundle
            }
        }
        let mut model = Self {
            def,
            pins,
            title: d.title.clone(),
            serial: count,
            text_size: None,
        };
        model.init_fixed_collection();
        model
    }
    pub fn pin(&self, f: i32) -> Option<&Pin> {
        self.pins.iter().find(|p| p.uid == uid(f))
    }
    pub fn pin_mut(&mut self, f: i32) -> Option<&mut Pin> {
        self.pins.iter_mut().find(|p| p.uid == uid(f))
    }
    // 一次添加的键值对或位置与时长作为一组，固定项永远不参与排序。
    pub fn insert(&mut self, f: i32) {
        let Some(i) = self.pins.iter().position(|p| p.uid == uid(f)) else {
            return;
        };
        let mut new = self.pins[i].add.clone();
        if self.serial + new.len() as i32 > 8184 {
            return;
        }
        let bundle = self.serial + 1;
        for p in &mut new {
            p.dynamic = true;
            p.origin = usize::MAX;
            p.uid = self.serial;
            self.serial += 1;
            p.bundle = bundle;
            // 默认行被全部删除后仍从不可变模板取尺寸。位置和时长等首组不可删，
            // 新增行在原值控件与复制按钮之后再排移除按钮及拖柄。
            if let Some(proto) = CAT.cards[self.def]
                .pins
                .iter()
                .filter(|v| {
                    v.kind == p.kind && v.out == p.out && v.title == p.title && !v.frame.is_empty()
                })
                .max_by_key(|v| v.dynamic)
            {
                p.frame = proto.frame.clone();
                p.slot = proto.slot.clone();
                p.widget = proto.widget.clone();
                p.copy = proto.copy.clone();
                p.label = proto.label.clone();
                p.remove = proto.remove.clone();
                if !p.vertical && p.remove.is_empty() && p.copy.len() == 4 {
                    let x = p.copy[0] + p.copy[2];
                    p.remove = vec![x, p.copy[1], 72., 72.];
                    p.frame[2] = x + 144. - p.frame[0];
                }
            } else if p.class() == "PinStringExecute" {
                // 开关的分支无默认行，底部依次为操作行、文本框和槽位。
                p.frame = vec![0., 0., 144., 180.];
                p.remove = vec![0., 0., 72., 72.];
                p.widget = vec![24., 72., 96., 72.];
                p.slot = vec![54., 144., 36., 36.];
            }
            if matches!(
                CAT.cards[self.def].id.as_str(),
                "MAP_APPEND" | "LIST_APPEND"
            ) {
                p.refresh_collection_title();
            }
        }
        self.pins.splice(i..i, new);
    }
    pub fn remove(&mut self, f: i32) {
        if let Some(b) = self.pin(f).map(|v| v.bundle).filter(|v| *v != 0) {
            self.pins.retain(|p| p.bundle != b)
        }
    }
    pub fn reorder(&mut self, from: i32, to: i32) {
        let Some(a) = self.pin(from) else { return };
        let Some(b) = self.pin(to) else { return };
        if !a.dynamic
            || !b.dynamic
            || a.bundle == b.bundle
            || a.out != b.out
            || a.vertical != b.vertical
        {
            return;
        }
        let (src, dst, side) = (a.bundle, b.bundle, (a.out, a.vertical));
        let lo = self
            .pins
            .iter()
            .position(|p| p.bundle == src || p.bundle == dst)
            .unwrap();
        let hi = self
            .pins
            .iter()
            .rposition(|p| p.bundle == src || p.bundle == dst)
            .unwrap();
        let mut order: Vec<_> = self.pins[lo..=hi]
            .iter()
            .filter(|p| (p.out, p.vertical) == side)
            .cloned()
            .collect();
        if order.iter().any(|p| !p.dynamic) {
            return;
        }
        let n = order.iter().filter(|p| p.bundle == src).count();
        if order[0].bundle == src {
            order.rotate_left(n)
        } else {
            order.rotate_right(n)
        }
        for (p, item) in self.pins[lo..=hi]
            .iter_mut()
            .filter(|p| (p.out, p.vertical) == side)
            .zip(order)
        {
            *p = item
        }
        self.sync_config_order();
    }
    pub(crate) fn visible(&self, p: &Pin, level: u8, linked: bool) -> bool {
        if p.always || linked {
            return true;
        }
        if CAT.cards[self.def].layout == "CustomActionCard"
            || CAT.cards[self.def].id == "INPUT_CONFIG" && p.dynamic
        {
            return true;
        }
        if level == 0 {
            return false;
        }
        let mut visible = p.visible;
        for rule in &CAT.cards[self.def].rules {
            let Some(control) = self.pins.iter().find(|q| q.origin == rule.pin) else {
                continue;
            };
            if let Some(bit) = rule
                .states
                .get(control.choice())
                .and_then(|v| v.as_bytes().get(p.origin))
            {
                visible = *bit == b'1'
            }
        }
        if p.out && CAT.cards[self.def].id == "GET_NODE_INFO" {
            if let Some(filter) = self.pins.iter().find(|q| q.multi() && !q.value.is_empty()) {
                return filter.options.iter().zip(&filter.keys).any(|(label, k)| {
                    filter.value.lines().any(|s| s == label)
                        && p.kind
                            .split_once('/')
                            .is_some_and(|(_, kind)| kind.replace('/', "|") == *k)
                });
            }
        }
        visible && (level == 2 || !p.hidden)
    }
}
#[derive(Default)]
pub struct Layout {
    pub w: f32,
    pub h: f32,
    pub top: f32,
    pub bottom: f32,
    pub rows: Vec<(usize, Rect)>,
}
impl Model {
    // 默认状态保留原布局的逐控件实测坐标。显隐和增删后按四个方位各自重排。
    pub fn layout(&self, level: u8, note: f32, linked: &[i32]) -> Layout {
        let d = &CAT.cards[self.def];
        if d.id == "SHOW_TEXT" {
            let [w, h] = self.text_size.unwrap_or([d.width / 2., d.height / 2.]);
            return Layout {
                w,
                h,
                ..Default::default()
            };
        }
        let extra = if d.id == "GAMEPAD_START" { 48. } else { 0. };
        let mut l = Layout {
            w: d.width / 2.,
            ..Default::default()
        };
        let mut ext = [0f32; 4];
        let mut side = [0f32; 4];
        let mut natural = level == 2
            && self.pins.len() == d.pins.len()
            && self
                .pins
                .iter()
                .zip(&d.pins)
                .all(|(p, q)| p.frame == q.frame);
        let mut placed = vec![];
        for (i, p) in self.pins.iter().enumerate() {
            let show = self.visible(p, level, linked.contains(&p.uid));
            natural &= show != p.frame.is_empty() && p.origin == i;
            if !show {
                continue;
            }
            let col = usize::from(p.out) + 2 * usize::from(p.vertical);
            let (w, h) = if p.frame.len() == 4 {
                (p.frame[2] / 2., p.frame[3] / 2.)
            } else if p.vertical {
                (
                    if p.dynamic { 90. } else { 48. },
                    if p.dynamic { 78. } else { 36. },
                )
            } else {
                let name = text_width(&p.title);
                (name + if p.out { 34. } else { 70. + p.widget_width() }, 36.)
            };
            let growth = p.growth(self.def);
            natural &= growth == 0.;
            let w = if growth == 0. {
                w
            } else {
                // 同列针脚的 frame 可能被最长行撑开，先扣掉末尾空白。
                p.remove
                    .first()
                    .map(|x| x / 2. + 72.)
                    .or_else(|| p.copy.first().map(|x| x / 2. + 36.))
                    .unwrap_or(w)
                    + growth
            };
            let ww = if p.dynamic && !p.vertical && p.remove.is_empty() && p.frame.is_empty() {
                w + 54.
            } else {
                w
            };
            let pos = side[col];
            side[col] += if p.vertical { ww } else { h };
            ext[col] = ext[col].max(if p.vertical { h } else { ww });
            placed.push((i, pos, ww, h))
        }
        if d.layout == "CreateListActionCard" {
            l.w = l.w.max(self.collection_width());
        }
        l.top = ext[2];
        l.bottom = ext[3];
        l.w =
            l.w.max(side[2].max(side[3]) + 16.)
                .max(ext[0] + ext[1] + 8.);
        l.h = l.top + 72. + extra + note + side[0].max(side[1]) + 19. + l.bottom;
        if natural {
            l.w = d.width / 2.;
            l.h = d.height / 2. + note
        }
        for (i, offset, w, h) in placed {
            let p = &self.pins[i];
            let b = if natural {
                rect(
                    p.frame[0] / 2.,
                    p.frame[1] / 2. + if p.vertical && !p.out { 0. } else { note },
                    w,
                    h,
                )
            } else if p.vertical {
                rect(8. + offset, if p.out { l.h - h } else { 0. }, w, h)
            } else {
                rect(
                    if p.out { l.w - w } else { 0. },
                    l.top + 72. + extra + note + offset,
                    w,
                    h,
                )
            };
            l.rows.push((i, b))
        }
        l
    }
}
