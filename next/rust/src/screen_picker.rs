//! 屏幕取样。预览、拖选与确认均由 Rust 驱动，平台仅按请求提供当前一帧。
use crate::{catalog::*, graph::*};
use serde_json::{json, Value};
pub(crate) fn supported(p: &Pin) -> bool {
    !(p.dynamic && p.title == "针脚名")
        && (matches!(
            p.class(),
            "PinPoint"
                | "PinArea"
                | "PinTouchPath"
                | "PinColor"
                | "PinNodePathString"
                | "PinNodePathTextString"
        ) || p.kind == "PinImage/IMAGE/NORMAL")
}

impl Graph {
    fn sample_pin(&self) -> Option<&Pin> {
        let (i, f) = decode(self.popup);
        if !(FIELD..65536).contains(&f) || f % 8 != VALUE {
            return None;
        }
        let a = self.cards.get(&i)?;
        if a.locked || a.linked.contains(&uid(f)) {
            return None;
        }
        if a.manual && uid(f) == 8 {
            return Some(&a.point);
        }
        a.model.as_ref()?.pin(f).filter(|p| supported(p))
    }
    pub(crate) fn screen_request_active(&self) -> bool {
        self.sample_pin().is_some()
    }
    pub(crate) fn screen_request(&self) -> String {
        self.sample_pin()
            .map(|p| json!({"key":self.popup,"kind":p.class(),"value":p.value}).to_string())
            .unwrap_or_default()
    }
    // 只允许写回打开浮窗时的同一卡片和针脚；取消不产生历史。
    pub(crate) fn screen_result(&mut self, reply: &str) -> i32 {
        if !self.screen_request_active() {
            return 0;
        }
        let (i, f) = decode(self.popup);
        if !reply.is_empty() {
            let Ok(data) = serde_json::from_str::<Value>(reply) else {
                return 0;
            };
            if data["key"].as_i64() != Some(self.popup as i64)
                || self.sample_pin().map(Pin::class) != data["kind"].as_str()
            {
                return 0;
            }
            let Some(value) = data["value"].as_str() else {
                return 0;
            };
            if self.sample_pin().is_some_and(|p| p.value != value) {
                self.update(i, |a| {
                    if a.manual && uid(f) == 8 {
                        a.point.value = value.to_owned();
                    } else if let Some(pin) = a.model.as_mut().and_then(|m| m.pin_mut(f)) {
                        pin.value = value.to_owned();
                    }
                });
            }
        }
        self.popup = 0;
        16
    }
}

type Box4 = [i32; 4];
fn n(v: &Value) -> i32 {
    v.as_i64().unwrap_or_default() as i32
}
fn text(v: &Value) -> &str {
    v.as_str().unwrap_or_default()
}
fn contains(r: Box4, x: i32, y: i32) -> bool {
    r[0] <= x && x < r[2] && r[1] <= y && y < r[3]
}
fn rgb(c: i32) -> String {
    format!("({},{},{})", c >> 16 & 255, c >> 8 & 255, c & 255)
}
pub(crate) fn color(value: &str) -> u32 {
    let bytes: Vec<_> = value
        .trim_matches(['(', ')'])
        .split(',')
        .filter_map(|s| s.parse::<u8>().ok())
        .collect();
    if let [r, g, b] = bytes[..] {
        u32::from_be_bytes([0, r, g, b])
    } else {
        0
    }
}
#[derive(Default)]
struct Picker {
    kind: String,
    value: String,
    full: bool,
    w: i32,
    h: i32,
    d: f32,
    rect: Box4,
    last: [i32; 2],
    mode: i32,
    picked: i32,
    nodes: Vec<Value>,
    selected: Option<usize>,
    points: Vec<[i32; 5]>,
    anchor: i32,
    moved: bool,
    tap: i64,
    first_time: i32,
    buttons: Vec<(Box4, i32)>,
    pressed: i32,
    dark: bool,
    folded: bool,
    tree: bool,
    query: String,
    scroll: i32,
    zoom: bool,
    start: [i32; 2],
}
impl Picker {
    fn dp(&self, x: i32) -> i32 {
        (x as f32 * self.d).round() as i32
    }
    fn title(&self) -> (&'static str, &'static str) {
        match self.kind.as_str() {
            "PinPoint" => ("选择位置", "icon_my_location"),
            "PinArea" => ("选择区域", "icon_area"),
            "PinTouchPath" => ("采集手势", "icon_gesture"),
            "PinColor" => ("选择颜色", "icon_palette"),
            "PinImage" => ("选择图片", "icon_image"),
            _ => ("选择控件", "icon_widgets"),
        }
    }
    fn reset(&mut self) {
        self.mode = 0;
        self.tree = false;
        self.query.clear();
        self.scroll = 0;
        self.zoom = false;
        self.pressed = 0;
        self.selected = None;
        self.nodes.clear();
        self.rect = [0; 4];
        let nums: Vec<_> = self
            .value
            .rsplit('(')
            .next()
            .unwrap_or("")
            .trim_end_matches(')')
            .split(',')
            .filter_map(|v| v.parse::<i32>().ok())
            .collect();
        if self.kind == "PinPoint" && nums.len() == 2 {
            self.rect[..2].copy_from_slice(&nums)
        }
        if self.kind == "PinArea" && nums.len() == 4 {
            self.rect.copy_from_slice(&nums);
            if self.full && self.rect == [0, 0, self.w, self.h] {
                self.rect = [0; 4]
            }
        }
        if self.kind == "PinTouchPath" {
            let data = serde_json::from_str::<Value>(&self.value).unwrap_or_default();
            self.anchor = n(&data["anchor"]);
            self.points = serde_json::from_value(data["points"].clone()).unwrap_or_default();
        }
        self.picked = color(&self.value) as i32;
        if !self.full && self.kind == "PinColor" {
            self.rect = [
                self.picked >> 16,
                self.picked >> 8 & 255,
                self.picked & 255,
                0,
            ];
        }
    }
    // 拖动边角修正区域，整框移动保持宽高，反向拖选也返回合法矩形。
    fn area(&mut self, x: i32, y: i32, down: bool) {
        let [l, t, r, b] = self.rect;
        if down {
            let near = |a: i32, b: i32| (x - a).abs().max((y - b).abs()) < self.dp(22);
            self.mode = if r > l && b > t && near(l, t) {
                1
            } else if r > l && b > t && near(r, b) {
                2
            } else if contains(self.rect, x, y) {
                3
            } else {
                self.rect = [x, y, x, y];
                2
            };
        } else {
            match self.mode {
                1 => self.rect = [x.min(r - 1).max(0), y.min(b - 1).max(0), r, b],
                2 => self.rect = [l, t, x, y],
                3 => {
                    let dx = (x - self.last[0]).clamp(-l, (self.w - r).max(-l));
                    let dy = (y - self.last[1]).clamp(-t, (self.h - b).max(-t));
                    self.rect = [l + dx, t + dy, r + dx, b + dy];
                }
                _ => {}
            }
        }
        self.last = [x, y];
    }
    fn ordered(&self) -> Box4 {
        let [l, t, r, b] = self.rect;
        [
            l.min(r).clamp(0, self.w),
            t.min(b).clamp(0, self.h),
            l.max(r).clamp(0, self.w),
            t.max(b).clamp(0, self.h),
        ]
    }
    // 只处理平台提供的可见节点的类名、资源 ID、父子关系和屏幕边界。
    fn select_node(&mut self, index: usize) {
        if let Some(node) = self.nodes.get(index) {
            self.rect = std::array::from_fn(|i| n(&node[i]));
            self.selected = Some(index);
        }
    }
    fn node_path(&self) -> String {
        let mut parts = vec![];
        let mut i = self.selected;
        while let Some(node) = i.and_then(|k| self.nodes.get(k)) {
            parts.push(text(&node[5]));
            if parts.len() > 127 {
                return String::new();
            }
            i = node[4].as_u64().map(|v| v as usize);
        }
        parts.reverse();
        parts.join("\n")
    }
    fn button(&mut self, id: i32) -> Value {
        match id {
            1 if !self.full => return json!({"op":"cancel"}),
            1 => {
                self.full = false;
                self.reset();
            }
            2 if !self.full => return json!({"op":"save","value":self.value}),
            2 => {
                let [l, t, r, b] = self.ordered();
                match self.kind.as_str(){
                    "PinPoint"=>self.value=format!("({},{})",self.rect[0],self.rect[1]),
                    "PinArea" if l<r&&t<b=>self.value=format!("{}({l},{t},{r},{b})",self.w),
                    "PinImage" if l<r&&t<b=>return json!({"op":"crop","rect":[l,t,r,b]}),
                    "PinImage"|"PinArea"=>return self.draw(),
                    "PinColor"=>self.value=rgb(self.picked),
                    "PinTouchPath"=>self.value=json!({"anchor":self.anchor,"points":self.points,"width":self.w,"height":self.h}).to_string(),
                    _=>{let path=self.node_path();if path.is_empty(){return self.draw()}self.value=path;}
                }
                self.full = false;
                self.reset();
            }
            3 => return json!({"op":"sample"}),
            7 => return json!({"op":"play"}),
            8 => self.tree = true,
            9 => self.tree = false,
            18 => return json!({"op":"search","text":self.query,"y":self.h/4}),
            100.. => {
                self.select_node((id - 100) as usize);
                self.tree = false;
            }
            4 => {
                self.rect = if self.rect[0] == self.rect[2] || self.rect[1] == self.rect[3] {
                    [0, 0, self.w, self.h]
                } else {
                    [0; 4]
                }
            }
            5 => self.folded = !self.folded,
            6 => return json!({"op":"swap"}),
            10..=13 => self.anchor = id - 10,
            14..=17 => {
                if let Some(i) = self.selected {
                    let parent = n(&self.nodes[i][4]);
                    let next = match id {
                        14 if parent >= 0 => Some(parent as usize),
                        15 => self.nodes.iter().position(|v| n(&v[4]) == i as i32),
                        16 => (0..i).rev().find(|j| n(&self.nodes[*j][4]) == parent),
                        17 => (i + 1..self.nodes.len()).find(|j| n(&self.nodes[*j][4]) == parent),
                        _ => None,
                    };
                    if let Some(j) = next {
                        self.select_node(j)
                    }
                }
            }
            24 => return json!({"op":"copy","value":rgb(self.picked).trim_matches(['(',')'])}),
            25 => return json!({"op":"copy","value":format!("#{:06X}",self.picked)}),
            20..=23 => {
                return json!({"op":"edit","index":id-20,"value":self.rect[(id-20) as usize]})
            }
            _ => {}
        }
        self.draw()
    }
    // 轨迹标记后，框内拖动整体平移，框外拖动按五分之一微调，框外轻点清空。
    fn path_bounds(&self) -> Option<Box4> {
        let mut it = self.points.iter();
        let p = it.next()?;
        let mut r = [p[2], p[3], p[2], p[3]];
        for p in it {
            r = [
                r[0].min(p[2]),
                r[1].min(p[3]),
                r[2].max(p[2]),
                r[3].max(p[3]),
            ];
        }
        Some(r)
    }
    fn gesture(&mut self, e: &Value, x: i32, y: i32, action: i32) {
        if action == 0 {
            self.last = [x, y];
            self.moved = false;
            self.first_time = 0;
            self.mode = match self.path_bounds() {
                None => 1,
                Some([l, t, r, b]) => {
                    let pad = self.dp(12);
                    if contains([l - pad, t - pad, r + pad, b + pad], x, y) {
                        2
                    } else {
                        3
                    }
                }
            };
        }
        if self.mode == 1 {
            // 第二指按下后，从所有指针同时开始的那一帧记录。
            if action == 5 {
                self.points.clear();
                self.first_time = n(&e["t"])
            }
            if let Some(points) = e["points"].as_array() {
                for p in points
                    .iter()
                    .take(8192usize.saturating_sub(self.points.len()))
                {
                    self.points.push([
                        n(&e["t"]) - self.first_time,
                        n(&p[0]),
                        n(&p[1]),
                        n(&p[2]),
                        n(&p[3]),
                    ]);
                }
            }
        } else if action == 2 && self.last != [x, y] {
            self.moved = true;
            let divisor = if self.mode == 3 { 5 } else { 1 };
            let (dx, dy) = ((x - self.last[0]) / divisor, (y - self.last[1]) / divisor);
            if let Some([l, t, r, b]) = self.path_bounds() {
                if l + dx >= 0 && t + dy >= 0 && r + dx < self.w && b + dy < self.h {
                    for p in &mut self.points {
                        p[2] += dx;
                        p[3] += dy
                    }
                }
            }
            self.last = [x, y];
        } else if action == 1 && !self.moved {
            let now = e["time"].as_i64().unwrap_or(0);
            if self.mode == 3 {
                self.points.clear();
                self.tap = 0;
            } else if self.tap > 0 && now - self.tap < 300 {
                let mut ends = std::collections::BTreeSet::new();
                for p in &self.points {
                    if p[4] != 0 {
                        ends.insert(p[0]);
                    }
                }
                self.points.retain(|p| p[0] == 0 || ends.contains(&p[0]));
                self.tap = 0;
            } else {
                self.tap = now;
            }
        }
        if action == 1 {
            self.mode = 0;
        }
    }
    fn event(&mut self, e: &Value) -> Value {
        match text(&e["op"]) {
            "init" => {
                *self = Self {
                    kind: text(&e["kind"]).to_owned(),
                    value: text(&e["value"]).to_owned(),
                    w: n(&e["w"]).max(1),
                    h: n(&e["h"]).max(1),
                    d: (e["d"].as_f64().unwrap_or(1.) as f32).clamp(0.5, 8.),
                    dark: e["dark"] == true,
                    ..Default::default()
                };
                self.reset();
            }
            "edit" => {
                let i = n(&e["index"]) as usize;
                if self.kind == "PinColor" && i < 3 {
                    self.rect[i] = n(&e["value"]).clamp(0, 255);
                    self.picked = (self.rect[0] << 16) | (self.rect[1] << 8) | self.rect[2];
                    self.value = rgb(self.picked);
                } else if i < 4 {
                    self.rect[i] = n(&e["value"]).clamp(-1000000, 1000000);
                    let [l, t, r, b] = self.rect;
                    self.value = if self.kind == "PinPoint" {
                        format!("({l},{t})")
                    } else {
                        format!("{}({l},{t},{r},{b})", self.w)
                    };
                }
            }
            "full" => {
                self.full = true;
                self.w = n(&e["w"]).max(1);
                self.h = n(&e["h"]).max(1);
                self.reset();
                self.nodes = e["nodes"].as_array().cloned().unwrap_or_default();
            }
            "cropped" => {
                self.full = false;
                self.reset()
            }
            "search" => {
                self.query = text(&e["text"]).to_owned();
                self.scroll = 0;
            }
            "pixel" => self.picked = n(&e["pixel"]) & 0xffffff,
            "rotate" => return self.button(1),
            "back" if self.tree => return self.button(9),
            "back" => return self.button(1),
            "touch" => {
                let action = n(&e["a"]);
                let (x, y) = (n(&e["x"]), n(&e["y"]));
                if action == 3 {
                    self.pressed = 0;
                    self.zoom = false;
                    return self.draw();
                }
                if action == 0 {
                    self.last = [x, y];
                    self.pressed = self
                        .buttons
                        .iter()
                        .rev()
                        .find(|(r, _)| contains(*r, x, y))
                        .map_or(0, |(_, id)| *id);
                }
                if self.tree && action == 2 && (self.pressed >= 100 || self.pressed == -1) {
                    let dy = self.last[1] - y;
                    if self.pressed == -1 || dy.abs() > self.dp(5) {
                        self.scroll = (self.scroll + dy).max(0);
                        self.last = [x, y];
                        self.pressed = -1;
                    }
                }
                if self.pressed != 0 {
                    if action == 1 {
                        let id = std::mem::take(&mut self.pressed);
                        if self
                            .buttons
                            .iter()
                            .any(|(r, i)| *i == id && contains(*r, x, y))
                        {
                            return self.button(id);
                        }
                    }
                } else if self.tree {
                    if action == 1 && y < self.h / 4 {
                        return self.button(9);
                    }
                } else if !self.full {
                    return json!({"op":"drag"});
                } else if action != 3 {
                    let x = x.clamp(0, self.w - 1);
                    let y = y.clamp(0, self.h - 1);
                    match self.kind.as_str() {
                        "PinPoint" => self.rect = [x, y, x, y],
                        "PinColor" => {
                            // 拖动以五分之一速度精调；轻点直接改到触点。像素由当前冻结截图读取。
                            if action == 0 {
                                self.start = [x, y];
                                self.last = if self.rect[0] == 0 && self.rect[1] == 0 {
                                    [x, y]
                                } else {
                                    [self.rect[0], self.rect[1]]
                                };
                            }
                            if action == 2 && [x, y] != self.start {
                                self.zoom = true
                            }
                            let [px, py] = if self.zoom {
                                [
                                    (self.last[0] + (x - self.start[0]) / 5).clamp(0, self.w - 1),
                                    (self.last[1] + (y - self.start[1]) / 5).clamp(0, self.h - 1),
                                ]
                            } else {
                                [x, y]
                            };
                            if action == 1 {
                                self.zoom = false
                            }
                            self.rect = [px, py, px, py];
                            if px != x || py != y {
                                return json!({"op":"pixel","x":px,"y":py});
                            }
                            self.picked = n(&e["pixel"]) & 0xffffff;
                        }
                        "PinArea" | "PinImage" => {
                            self.area(x, y, action == 0);
                            if action == 1 {
                                self.rect = self.ordered()
                            }
                        }
                        "PinTouchPath" => self.gesture(e, x, y, action),
                        _ => {
                            if let Some(i) = self
                                .nodes
                                .iter()
                                .rposition(|v| contains(std::array::from_fn(|j| n(&v[j])), x, y))
                            {
                                self.select_node(i)
                            }
                        }
                    }
                }
            }
            _ => {}
        }
        self.draw()
    }
}

impl Picker {
    fn draw(&mut self) -> Value {
        let mut items = Vec::new();
        self.buttons.clear();
        let (title, icon) = self.title();
        let (surface, ink, primary) = if self.dark {
            (0x29282e, 0xeeeeee, 0xd0bcff)
        } else {
            (0xf7f7f7, 0x1a1a1a, 0x000000)
        };
        let d = self.d;
        let dp = |v: i32| (d * v as f32).round() as i32;
        let ordered = self.ordered();
        let mut targets = vec![];
        let mut button = |x: i32, y: i32, id: i32, name: &str| {
            let r = dp(20);
            targets.push(([x - r, y - r, x + r, y + r], id));
            json!(["icon", x, y, name, primary])
        };
        let w = if self.full {
            self.w
        } else {
            dp(if self.kind == "PinPoint" { 176 } else { 280 }).min(self.w)
        };
        let h = if self.full {
            self.h
        } else if self.folded {
            dp(52)
        } else {
            dp(match self.kind.as_str() {
                "PinPoint" | "PinArea" => 136,
                "PinColor" => 222,
                _ => 204,
            })
            .min(self.h)
        };
        let cx = w / 2;
        if !self.full {
            items.push(json!(["fill", 0, 0, w, h, surface, 16]));
            items.push(json!(["text", dp(49), dp(25), title, 15, ink, dp(94)]));
            if !matches!(self.kind.as_str(), "PinPoint" | "PinTouchPath") {
                items.push(button(
                    w - dp(64),
                    dp(24),
                    5,
                    if self.folded {
                        "icon_zoom_out_map"
                    } else {
                        "icon_zoom_in_map"
                    },
                ));
                items.push(button(w - dp(22), dp(24), 6, "swap_horiz"));
            }
            if !self.folded {
                match self.kind.as_str() {
                    "PinPoint" | "PinArea" | "PinColor" => {
                        let titles: &[&str] = match self.kind.as_str() {
                            "PinPoint" => &["X", "Y"],
                            "PinColor" => &["R", "G", "B"],
                            _ => &["左", "上", "右", "下"],
                        };
                        if self.kind == "PinColor" {
                            items.push(json!([
                                "fill",
                                dp(12),
                                dp(94),
                                dp(74),
                                dp(162),
                                self.picked,
                                8
                            ]));
                            items.push(json!([
                                "text",
                                cx + dp(10),
                                dp(110),
                                rgb(self.picked).trim_matches(['(', ')']),
                                14,
                                ink,
                                w / 2
                            ]));
                            items.push(json!([
                                "text",
                                cx + dp(10),
                                dp(147),
                                format!("#{:06X}", self.picked),
                                14,
                                ink,
                                w / 2
                            ]));
                            items.push(button(w - dp(28), dp(110), 24, "copy"));
                            items.push(button(w - dp(28), dp(147), 25, "copy"));
                        }
                        let width = (w - dp(20)) / titles.len() as i32;
                        for (i, name) in titles.iter().enumerate() {
                            let x = dp(10) + width * i as i32;
                            items.push(json!(["box", x, dp(50), x + width, dp(84), ink, 16]));
                            items.push(json!([
                                "fill",
                                x + width / 2 - dp(10),
                                dp(42),
                                x + width / 2 + dp(10),
                                dp(57),
                                surface,
                                0
                            ]));
                            items.push(json!([
                                "text",
                                x + width / 2,
                                dp(49),
                                name,
                                11,
                                ink,
                                width
                            ]));
                            items.push(json!([
                                "text",
                                x + width / 2,
                                dp(68),
                                self.rect[i].to_string(),
                                13,
                                ink,
                                width
                            ]));
                            self.buttons
                                .push(([x, dp(48), x + width, dp(86)], 20 + i as i32));
                        }
                    }
                    "PinImage" => {
                        items.push(json!(["image", dp(12), dp(46), w - dp(12), h - dp(52)]))
                    }
                    "PinTouchPath" => items.push(json!([
                        "path",
                        self.points,
                        primary,
                        [dp(10), dp(46), w - dp(10), h - dp(52)]
                    ])),
                    _ => {
                        for (i, line) in self
                            .value
                            .lines()
                            .rev()
                            .take(5)
                            .collect::<Vec<_>>()
                            .into_iter()
                            .rev()
                            .enumerate()
                        {
                            items.push(json!([
                                "text",
                                cx,
                                dp(55 + i as i32 * 20),
                                line,
                                12,
                                ink,
                                w - dp(16)
                            ]));
                        }
                    }
                }
                if self.kind == "PinTouchPath" {
                    items.push(button(w - dp(24), dp(24), 7, "play_arrow"));
                }
                for (i, name) in ["arrow_back", "save", icon].iter().enumerate() {
                    items.push(button(
                        cx + (i as i32 - 1) * dp(46),
                        h - dp(24),
                        i as i32 + 1,
                        name,
                    ));
                }
            }
        } else {
            let [l, t, r, b] = ordered;
            let accent = 0x00a9c7;
            let mut tools = vec![(1, "arrow_back"), (2, "icon_check")];
            match self.kind.as_str() {
                "PinPoint" | "PinColor" => {
                    let (x, y) = if self.zoom {
                        (cx, h / 2)
                    } else {
                        (self.rect[0], self.rect[1])
                    };
                    items.push(json!(["cross", x, y, accent]));
                    let pos = x.max(dp(64)).min(w - dp(64));
                    let top = if y > dp(112) { y - dp(64) } else { y + dp(64) };
                    let color = self.kind == "PinColor";
                    items.push(json!([
                        "fill",
                        pos - dp(60),
                        top - dp(18),
                        pos + dp(60),
                        top + dp(18),
                        if color { self.picked } else { surface },
                        18
                    ]));
                    let label = if color {
                        format!("#{:06X}", self.picked)
                    } else {
                        format!("{x}, {y}")
                    };
                    items.push(json!([
                        "text",
                        pos,
                        top,
                        label,
                        14,
                        if color && self.picked & 0xff00 < 0x8000 {
                            0xffffff
                        } else {
                            ink
                        },
                        dp(118)
                    ]));
                }
                "PinTouchPath" => {
                    items.push(json!(["path", self.points, accent]));
                    if self.mode != 1 {
                        if let Some([l, t, r, b]) = self.path_bounds() {
                            let gap = dp(12);
                            items.push(json!([
                                "box",
                                l - gap,
                                t - gap,
                                r + gap,
                                b + gap,
                                accent,
                                0
                            ]));
                        }
                    }
                    for i in 0..4 {
                        items.push(button(
                            if i % 2 == 0 { dp(27) } else { w - dp(27) },
                            if i < 2 { dp(58) } else { h - dp(58) },
                            10 + i,
                            if self.anchor == i {
                                "icon_radio_button_checked"
                            } else {
                                "radio_button_unchecked"
                            },
                        ));
                    }
                }
                "PinArea" | "PinImage" => {
                    items.push(json!(["mask", l, t, r, b]));
                    if l < r && t < b {
                        items.push(json!(["box", l, t, r, b, accent, 0]));
                        items.push(json!(["icon", l, t, "icon_drag_left_top", accent]));
                        items.push(json!(["icon", r, b, "icon_drag_right_bottom", accent]));
                    }
                    tools.push((
                        4,
                        if l < r && t < b {
                            "icon_zoom_in_map"
                        } else {
                            "icon_zoom_out_map"
                        },
                    ));
                }
                _ => {
                    if let Some(i) = self.selected {
                        items.push(json!(["box", l, t, r, b, accent, 0]));
                        items.push(json!([
                            "fill",
                            dp(10),
                            dp(40),
                            w - dp(10),
                            dp(80),
                            surface,
                            12
                        ]));
                        items.push(json!([
                            "text",
                            cx,
                            dp(60),
                            self.nodes[i][5],
                            13,
                            ink,
                            w - dp(32)
                        ]));
                    }
                    tools.extend([
                        (8, "more_horiz"),
                        (14, "icon_keyboard_arrow_up"),
                        (15, "keyboard_arrow_down"),
                        (16, "icon_keyboard_arrow_left"),
                        (17, "icon_keyboard_arrow_right"),
                    ]);
                }
            }
            let cy = if t > h - dp(116) { dp(68) } else { h - dp(68) };
            let step = dp(44).min((w - dp(12)) / tools.len() as i32);
            let left = cx - step * tools.len() as i32 / 2;
            items.push(json!([
                "fill",
                left - dp(4),
                cy - dp(24),
                w - left + dp(4),
                cy + dp(24),
                surface,
                24
            ]));
            for (i, (id, name)) in tools.into_iter().enumerate() {
                items.push(button(left + step / 2 + step * i as i32, cy, id, name));
            }
        }
        self.buttons.extend(targets);
        if self.tree {
            self.buttons.clear();
            let top = h / 4;
            items.push(json!(["fill", 0, top, w, h, surface, 24]));
            items.push(json!(["icon", dp(28), top + dp(28), "search", ink]));
            items.push(json!([
                "text",
                cx,
                top + dp(28),
                if self.query.is_empty() {
                    "搜索"
                } else {
                    &self.query
                },
                14,
                ink,
                w - dp(100)
            ]));
            items.push(json!([
                "icon",
                w - dp(26),
                top + dp(28),
                "keyboard_arrow_down",
                ink
            ]));
            self.buttons.push(([0, top, w - dp(52), top + dp(56)], 18));
            self.buttons.push(([w - dp(52), top, w, top + dp(56)], 9));
            // 不额外请求节点内容，直接在当前快照的类名、ID、序号中筛选。
            let q = self.query.to_lowercase();
            let rows: Vec<_> = self
                .nodes
                .iter()
                .enumerate()
                .filter(|(_, node)| text(&node[5]).to_lowercase().contains(&q))
                .collect();
            let row_h = dp(44);
            let y0 = top + dp(56);
            self.scroll = self
                .scroll
                .min((rows.len() as i32 * row_h - (h - y0) + dp(48)).max(0));
            for (index, (id, node)) in rows.into_iter().enumerate() {
                let y = y0 + index as i32 * row_h - self.scroll;
                if y < y0 || y + row_h > h {
                    continue;
                }
                let mut depth = 0;
                let mut parent = n(&node[4]);
                while parent >= 0 && depth < 8 {
                    depth += 1;
                    parent = n(&self.nodes[parent as usize][4]);
                }
                let x = dp(16 + depth * 12);
                if self.selected == Some(id) {
                    items.push(json!(["box", dp(8), y, w - dp(8), y + row_h, primary, 10]));
                }
                items.push(json!(["icon", x, y + row_h / 2, "icon_visibility", ink]));
                items.push(json!([
                    "text",
                    (x + w) / 2,
                    y + row_h / 2,
                    node[5],
                    13,
                    ink,
                    w - x - dp(36)
                ]));
                self.buttons.push(([0, y, w, y + row_h], 100 + id as i32));
            }
        }
        json!({"op":"draw","w":w,"h":h,"full":self.full,"items":items,"zoom":self.zoom,"x":self.rect[0],"y":self.rect[1],"tree":self.tree})
    }
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_ScreenPickerBridge_frame(
    mut env: jni::JNIEnv,
    _: jni::objects::JObject,
    event: jni::objects::JString,
) -> jni::sys::jstring {
    static STATE: std::sync::LazyLock<std::sync::Mutex<Picker>> =
        std::sync::LazyLock::new(Default::default);
    let input: String = match env.get_string(&event) {
        Ok(v) => v.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let event: Value = serde_json::from_str(&input).unwrap_or_default();
    let mut s = STATE.lock().unwrap_or_else(|e| e.into_inner());
    let reply = if event["op"] == "release" {
        *s = Picker::default();
        json!({})
    } else {
        s.event(&event)
    };
    env.new_string(reply.to_string())
        .map(|v| v.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn tree_search_zoom_and_cancel() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinNodePathString","w":1080,"h":1920}));
        p.event(&json!({"op":"full","w":1080,"h":1920,"nodes":[[0,0,1080,1920,-1,"Root[0]"],[22,25,150,250,0,"Child[1]"]]}));
        p.button(8);
        p.event(&json!({"op":"search","text":"chIld"}));
        assert!(p.buttons.iter().any(|(_, id)| *id == 101));
        assert!(!p.buttons.iter().any(|(_, id)| *id == 100));
        p.event(&json!({"op":"back"}));
        assert!(!p.tree && p.full);
        p.event(&json!({"op":"init","kind":"PinColor","w":1080,"h":1920,"value":"(8,12,16)"}));
        p.event(&json!({"op":"full","w":1080,"h":1920}));
        p.event(&json!({"op":"touch","a":0,"x":100,"y":500}));
        let query = p.event(&json!({"op":"touch","a":2,"x":200,"y":400}));
        assert_eq!(query, json!({"op":"pixel","x":120,"y":480}));
        assert_eq!(
            p.event(&json!({"op":"pixel","pixel":0x123456}))["zoom"],
            true
        );
        p.event(&json!({"op":"back"}));
        assert!(!p.zoom);
        assert_eq!(p.value, "(8,12,16)");
    }
    #[test]
    fn manual_window_position_roundtrip() {
        let mut g = Graph::default();
        g.add(Action::from_def(index("MANUAL_START")));
        let k = key(0, field(8, VALUE));
        let original = g.cards[&0].point.value.clone();
        g.popup = k;
        let mut request: Value = serde_json::from_str(&g.screen_request()).unwrap();
        assert_eq!(request["kind"], "PinPoint");
        request["value"] = json!("(123,987)");
        assert_eq!(g.screen_result(&request.to_string()), 16);
        assert_eq!(g.cards[&0].point.value, "(123,987)");
        g.history(false);
        assert_eq!(g.cards[&0].point.value, original);
        g.history(true);
        assert_eq!(g.cards[&0].point.value, "(123,987)");
    }
    #[test]
    fn sample_reply_history_and_cancel() {
        let mut graph = Graph::default();
        graph.add(Action::from_def(index("POINT_TO_TOUCH")));
        let k = key(0, field(0, VALUE));
        assert_eq!(graph.edit_pin(k), 31);
        let mut data: Value = serde_json::from_str(&graph.screen_request()).unwrap();
        let original = data["value"].clone();
        data["value"] = json!("(24,46)");
        let mut stale = data.clone();
        stale["key"] = json!(k + 8);
        assert_eq!(graph.screen_result(&stale.to_string()), 0);
        assert_eq!(graph.screen_result(&data.to_string()), 16);
        graph.edit_pin(k);
        assert_eq!(graph.sample_pin().unwrap().value, "(24,46)");
        graph.screen_result("");
        graph.history(false);
        graph.edit_pin(k);
        assert_eq!(
            graph.sample_pin().unwrap().value,
            original.as_str().unwrap()
        );
    }
    #[test]
    fn area_cancel_reverse_resize_and_full() {
        let mut p = Picker::default();
        p.event(
            &json!({"op":"init","kind":"PinArea","w":1080,"h":1920,"value":"1080(0,0,1080,1920)"}),
        );
        let full = json!({"op":"full","w":1080,"h":1920});
        p.event(&full);
        assert_eq!(p.rect, [0; 4]);
        p.button(4);
        assert_eq!(p.rect, [0, 0, 1080, 1920]);
        p.button(4);
        assert_eq!(p.rect, [0; 4]);
        p.event(&json!({"op":"touch","a":0,"x":400,"y":600}));
        p.event(&json!({"op":"touch","a":1,"x":200,"y":300}));
        assert_eq!(p.rect, [200, 300, 400, 600]);
        p.button(2);
        assert_eq!(p.value, "1080(200,300,400,600)");
        p.event(&full);
        p.area(200, 300, true);
        p.area(100, 200, false);
        assert_eq!(p.rect, [100, 200, 400, 600]);
        p.button(1);
        assert_eq!(p.rect, [200, 300, 400, 600]);
    }
    #[test]
    fn recorded_path_moves_and_clears() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinTouchPath","w":1080,"h":1920}));
        p.event(&json!({"op":"full","w":1080,"h":1920}));
        p.gesture(&json!({"points":[[0,10,20,0]],"t":0}), 10, 20, 0);
        p.gesture(&json!({"points":[[0,110,220,1]],"t":650}), 110, 220, 1);
        p.gesture(&Value::Null, 50, 50, 0);
        p.gesture(&Value::Null, 80, 80, 2);
        p.gesture(&Value::Null, 80, 80, 1);
        assert_eq!(p.path_bounds(), Some([40, 50, 140, 250]));
        p.gesture(&Value::Null, 500, 500, 0);
        p.gesture(&Value::Null, 500, 500, 1);
        assert!(p.points.is_empty());
    }
    #[test]
    fn rgb_editor_and_node_paths() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinColor","w":1080,"h":1920,"value":"(8,12,16)"}));
        p.event(&json!({"op":"edit","index":1,"value":500}));
        assert_eq!(p.button(25)["value"], "#08FF10");
        assert_eq!(p.button(24)["value"], "8,255,16");
        p.event(&json!({"op":"init","kind":"PinNodePathString","w":1080,"h":1920}));
        p.event(&json!({"op":"full","w":1080,"h":1920,"nodes":[[0,0,1080,1920,-1,"Root[0]"],[22,25,150,250,0,"Child[1]"]]}));
        p.event(&json!({"op":"touch","a":0,"x":140,"y":240}));
        assert_eq!(p.node_path(), "Root[0]\nChild[1]");
        p.button(14);
        assert_eq!(p.node_path(), "Root[0]");
    }
}
