//! 屏幕取样。预览、拖选与确认均由 Rust 驱动，平台仅按请求提供当前一帧。
use crate::{catalog::*, graph::*};
use serde_json::{json, Value};
#[path = "screen_nodes.rs"]
mod screen_nodes;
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
    fn sample_playable(&self, p: &Pin) -> bool {
        let card = &self.cards[&decode(self.popup).0];
        match card.definition().id.as_str() {
            "TOUCH" | "GESTURE" => p.class() == "PinTouchPath" && p.origin == 2,
            "TOUCH_POINT" => p.class() == "PinPoint" && p.origin == 2,
            "TOUCH_NODE_FIND" => {
                p.class() == "PinPoint"
                    && p.origin == 5
                    && card
                        .model
                        .as_ref()
                        .and_then(|m| m.pins.get(2))
                        .is_some_and(|mode| mode.index == 4)
            }
            _ => false,
        }
    }
    pub(crate) fn screen_request(&self) -> String {
        self.sample_pin()
            .map(|p| json!({"key":self.popup,"kind":p.class(),"value":p.value,"test":crate::recognition::request(self,p),"canPlay":self.sample_playable(p)}).to_string())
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
            if data["applied"].is_object() {
                let p = self.sample_pin().unwrap().clone();
                if !crate::recognition::save(self, &data, &p) {
                    return 0;
                }
            } else if self.sample_pin().is_some_and(|p| p.value != value) {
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
        .split('@')
        .next()
        .unwrap_or_default()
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
// 选项菜单在触发字段上下空间较大的一侧显示，保留背景预览和原始行序。
struct ChoiceMenu {
    frame: Value,
    config: Value,
    bounds: Box4,
    anchor: Box4,
    scroll: i32,
    limit: i32,
    row: i32,
    down: Option<usize>,
    last: i32,
}
impl Picker {
    fn show_choices(&mut self, config: Value, [l, t, r, b]: Box4, [x, y]: [i32; 2]) -> Value {
        let Some(rows) = config["list"].as_array().filter(|a| !a.is_empty()) else {
            return self.draw();
        };
        let row = self.dp(48);
        let pad = self.dp(8);
        let max_width = self.dp(320).min(self.w).max(1);
        let longest = rows
            .iter()
            .map(|s| {
                text(s)
                    .chars()
                    .map(|c| if c.is_ascii() { 7 } else { 14 })
                    .sum::<i32>()
            })
            .max()
            .unwrap_or(0);
        let width = (r - l)
            .max(self.dp(180))
            .max(self.dp(longest + 48))
            .min(max_width);
        let left = (x + l).clamp(0, self.w - width);
        let above = (y + t - self.dp(32)).max(0);
        let below = (self.h - y - b - self.dp(48)).max(0);
        let natural = rows.len() as i32 * row + 2 * pad;
        let height = natural.min(above.max(below).max(row)).min(self.h);
        let top = (if natural <= below || below >= above {
            y + b
        } else {
            y + t - height
        })
        .clamp(0, self.h - height);
        let limit = natural - height;
        let scroll = rows
            .iter()
            .position(|s| *s == config["value"])
            .map_or(0, |i| (i as i32 * row - height / 2).clamp(0, limit));
        let mut frame = self.draw();
        frame["full"] = json!(true);
        frame["choice"] = json!(true);
        frame["w"] = json!(self.w);
        frame["h"] = json!(self.h);
        let items = frame["items"].as_array_mut().unwrap();
        items.insert(0, json!(["offset", x, y]));
        items.push(json!(["offset", -x, -y]));
        self.popup = Some(ChoiceMenu {
            frame,
            config,
            bounds: [left, top, left + width, top + height],
            anchor: [x + l, y + t, x + r, y + b],
            scroll,
            limit,
            row,
            down: None,
            last: 0,
        });
        self.choice_frame()
    }
    fn choice_frame(&self) -> Value {
        let popup = self.popup.as_ref().unwrap();
        let [l, t, r, b] = popup.bounds;
        let mut frame = popup.frame.clone();
        let items = frame["items"].as_array_mut().unwrap();
        let (panel, ink, stroke, active) = if self.dark {
            (0x343338, 0xeeeeee, 0x59575f, 0x544f67)
        } else {
            (0xececec, 0x1b1b1b, 0xcdcdcd, 0xdcd7eb)
        };
        let [al, at, ar, ab] = popup.anchor;
        items.push(json!(["popup", l, t, r, b, al, at, ar, ab]));
        items.push(json!(["fill", l, t, r, b, panel, 16]));
        items.push(json!(["box", l, t, r, b, stroke, 16]));
        let selected = text(&popup.config["value"]);
        for (index, label) in popup.config["list"].as_array().unwrap().iter().enumerate() {
            let y = t + self.dp(8) + index as i32 * popup.row - popup.scroll;
            if y + popup.row / 2 < t + self.dp(7) || y + popup.row / 2 > b - self.dp(7) {
                continue;
            }
            if selected.lines().any(|s| s == text(label)) {
                items.push(json!([
                    "fill",
                    l + self.dp(8),
                    y.max(t),
                    r - self.dp(8),
                    (y + popup.row).min(b),
                    active,
                    14
                ]));
            }
            let room = (r - l - self.dp(48)).max(1);
            let width = self
                .dp(text(label)
                    .chars()
                    .map(|c| if c.is_ascii() { 7 } else { 14 })
                    .sum())
                .min(room);
            items.push(json!([
                "text",
                l + self.dp(24) + width / 2,
                y + popup.row / 2,
                label,
                14,
                ink,
                room
            ]));
        }
        if popup.limit > 0 {
            let track = b - t - self.dp(16);
            let len = (track * track / (track + popup.limit).max(1)).max(self.dp(10));
            let y = t + self.dp(8) + (track - len) * popup.scroll / popup.limit;
            items.push(json!([
                "fill",
                r - self.dp(11),
                y,
                r - self.dp(7),
                y + len,
                0x99989c,
                0
            ]));
        }
        frame
    }
    fn choice_touch(&mut self, e: &Value) -> Value {
        let (x, y, a) = (n(&e["x"]), n(&e["y"]), n(&e["a"]));
        let mut p = self.popup.take().unwrap();
        if a == 3 || a == 0 && !contains(p.bounds, x, y) {
            if p.config["multi"] == true && a != 3 {
                return self.event(
                    &json!({"op":"parameter","name":p.config["name"],"value":p.config["value"]}),
                );
            }
            return self.draw();
        }
        let pos = y - p.bounds[1] - self.dp(8) + p.scroll;
        let index = (pos >= 0 && contains(p.bounds, x, y)).then_some((pos / p.row) as usize);
        if a == 0 {
            p.down = index;
            p.last = y
        }
        if a == 2 && (p.down.is_none() || (y - p.last).abs() > self.dp(4)) {
            p.scroll = (p.scroll + p.last - y).clamp(0, p.limit);
            p.down = None;
            p.last = y;
        }
        if a == 1 && p.down == index {
            if let Some(label) = index
                .and_then(|i| p.config["list"].get(i))
                .and_then(Value::as_str)
            {
                if p.config["multi"] != true {
                    return self
                        .event(&json!({"op":"parameter","name":p.config["name"],"value":label}));
                }
                let mut selected: Vec<_> = text(&p.config["value"]).lines().collect();
                if selected.contains(&label) {
                    selected.retain(|s| *s != label)
                } else {
                    selected.push(label)
                }
                p.config["value"] = json!(selected.join("\n"));
            }
        }
        self.popup = Some(p);
        self.choice_frame()
    }
}

#[derive(Default)]
struct Picker {
    test: RecognitionPanel,
    test_scroll: i32,
    popup: Option<ChoiceMenu>,
    kind: String,
    value: String,
    full: bool,
    direct: bool,
    w: i32,
    h: i32,
    d: f32,
    rect: Box4,
    last: [i32; 2],
    mode: i32,
    picked: i32,
    limits: [i32; 2],
    range: [i32; 2],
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
    sheet_offset: i32,
    sheet_start: i32,
    query: String,
    node_mode: usize,
    node_filter: usize,
    menu: usize,
    menu_scroll: i32,
    expanded: std::collections::BTreeSet<usize>,
    details: screen_nodes::Detail,
    can_play: bool,
    frozen: bool,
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
        self.sheet_offset = 0;
        self.details = Default::default();
        self.expanded.clear();
        self.menu = 0;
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
            self.tap = 0;
            self.anchor = n(&data["anchor"]).clamp(0, 3);
            self.points = serde_json::from_value(data["points"].clone()).unwrap_or_default();
            // 与 PinTouchPath.getPathParts 相同，先取相对锚点的距离，再按屏幕短边还原。
            let old = [n(&data["width"]), n(&data["height"])];
            let new = [self.w, self.h];
            if old[0] > 0 && old[1] > 0 && old != new {
                let scale = self.w.min(self.h) as f32 / old[0].min(old[1]) as f32;
                for p in &mut self.points {
                    for k in 0..2 {
                        let far = (self.anchor >> k) & 1;
                        let offset = p[2 + k].saturating_sub(far * old[k]);
                        p[2 + k] = ((offset as f32 * scale) as i32).saturating_add(far * new[k]);
                    }
                }
            }
            // 异常导入数据不能回放，也不把越界手势自动改到屏幕边缘。
            if self.points.len() > 8192
                || self
                    .points
                    .iter()
                    .any(|p| p[2] < 0 || p[3] < 0 || p[2] >= self.w || p[3] >= self.h)
            {
                self.points.clear();
            }
        }
        self.picked = color(&self.value) as i32;
        self.limits = [0, 0];
        self.range = self
            .value
            .split_once('@')
            .and_then(|(_, r)| {
                let (lo, hi) = r.split_once("..")?;
                Some([lo.parse().ok()?, hi.parse().ok()?])
            })
            .unwrap_or([0, i32::MAX]);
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
            let radius = self.dp(16);
            let near = |a: i32, b: i32| (x - a).abs().max((y - b).abs()) < radius;
            self.start = [x, y];
            self.moved = false;
            self.mode = if r > l && b > t && near(l, t) {
                1
            } else if r > l && b > t && near(r, b) {
                2
            } else if contains(self.rect, x, y) {
                3
            } else if r > l && b > t {
                if y < self.h / 2 {
                    5
                } else {
                    4
                }
            } else {
                self.rect = [x, y, x, y];
                2
            };
        } else {
            self.moved |= self.start != [x, y];
            match self.mode {
                1 => self.rect = [x.min(r - 1).max(0), y.min(b - 1).max(0), r, b],
                4 | 5 => {
                    let dx = (x - self.last[0]) / 5;
                    let dy = (y - self.last[1]) / 5;
                    if dx == 0 && dy == 0 {
                        return;
                    }
                    if self.mode == 4 {
                        self.rect = [
                            l,
                            t,
                            (r + dx).max(l + 1).min(self.w),
                            (b + dy).max(t + 1).min(self.h),
                        ];
                    } else {
                        let dx = dx.clamp(-l, (self.w - r).max(-l));
                        let dy = dy.clamp(-t, (self.h - b).max(-t));
                        self.rect = [l + dx, t + dy, r + dx, b + dy];
                    }
                }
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
    // 仅选中当前冻结树中的节点，选中时更新其可视边界。
    fn select_node(&mut self, index: usize) {
        if let Some(node) = self.nodes.get(index) {
            self.rect = std::array::from_fn(|i| n(&node[i]));
            self.selected = Some(index);
        }
    }
    fn node_path(&self) -> String {
        self.path_from(self.selected)
    }
    fn path_from(&self, mut i: Option<usize>) -> String {
        let mut parts = vec![];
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
        if id <= -100 || self.test.region.is_some() && matches!(id, 1 | 2) {
            return self.test_button(id);
        }
        match id {
            1 if !self.full || self.direct => return json!({"op":"cancel"}),
            1 => {
                self.full = false;
                self.reset();
            }
            2 if !self.full => {
                return json!({"op":"save","value":self.value,"applied":self.test.applied()})
            }
            2 => {
                let [l, t, r, b] = self.ordered();
                match self.kind.as_str(){
                    "PinPoint"=>self.value=format!("({},{})",self.rect[0],self.rect[1]),
                    "PinArea" if l<r&&t<b=>self.value=format!("{}({l},{t},{r},{b})",self.w),
                    "PinImage" if l<r&&t<b=>return json!({"op":"crop","rect":[l,t,r,b]}),
                    "PinImage"|"PinArea"=>return self.draw(),
                    "PinColor"=>{
                        self.value=rgb(self.picked);
                        if self.range != [0,i32::MAX] {
                            self.value.push_str(&format!("@{}..{}",self.range[0],self.range[1]));
                        }
                    },
                    "PinTouchPath"=>self.value=json!({"anchor":self.anchor,"points":self.points,"width":self.w,"height":self.h}).to_string(),
                    _=>{let path=self.node_path();if path.is_empty(){return self.draw()}self.value=path;}
                }
                if self.direct {
                    return json!({"op":"save","value":self.value,"index":self.selected});
                }
                self.full = false;
                self.reset();
                if self.test.testing() {
                    return self.test_button(-106);
                }
            }
            3 => return json!({"op":"sample"}),
            7 if self.can_play && !self.full => {
                let points = if self.kind == "PinPoint" {
                    let [x, y, _, _] = self.rect;
                    vec![[0, 0, x, y, 0], [50, 0, x, y, 1]]
                } else {
                    self.points.clone()
                };
                return json!({"op":"play","points":points});
            }
            26 => return json!({"op":"export"}),
            27 => return json!({"op":"import"}),
            28 | 29 => {
                self.menu = (id - 27) as usize;
                self.menu_scroll = 0;
            }
            30..=41 => {
                if self.menu == 1 {
                    self.node_mode = (id - 30) as usize
                } else if self.menu == 2 {
                    self.node_filter = (id - 30) as usize
                }
                self.menu = 0;
                self.scroll = 0;
            }
            46 if self.test.node_preview.is_some() => {
                if let Some((nodes, selected, rect)) = self.test.node_preview.take() {
                    self.nodes = nodes;
                    self.selected = selected;
                    self.rect = rect;
                }
                return self.detail_button(id);
            }
            45..=48 | 50..=77 => return self.detail_button(id),
            44 => self.menu = 0,
            8 => {
                self.tree = true;
                self.sheet_offset = 0;
            }
            79 => {
                self.sheet_offset = if self.sheet_offset == 0 {
                    self.sheet_peek()
                } else {
                    0
                }
            }
            9 => self.tree = false,
            18 => {
                return json!({"op":"search","text":self.query,"y":self.h*3/10+self.sheet_offset+self.dp(48)})
            }
            20000.. => {
                let i = (id - 20000) as usize;
                if let Some(info) = self
                    .nodes
                    .get_mut(i)
                    .and_then(|row| row.get_mut(6))
                    .and_then(Value::as_object_mut)
                {
                    let visible = info.get("visible").and_then(Value::as_bool).unwrap_or(true);
                    info.insert("visible".into(), json!(!visible));
                }
            }
            10000..=19999 => {
                self.select_node((id - 10000) as usize);
                return self.detail_button(45);
            }
            100..=9999 => {
                let i = (id - 100) as usize;
                if !self.expanded.remove(&i) {
                    self.expanded.insert(i);
                }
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
                if let Some(j) = self.relative_node(id, !self.details.open) {
                    self.select_node(j);
                    self.details.scroll = 0;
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
    // 标记框包含四个 32dp 锚点和两侧各 8dp 留白。贴边时只挪框，不改变轨迹。
    fn mark_bounds(&self) -> Option<Box4> {
        let [l, t, r, b] = self.path_bounds()?;
        let pad = self.dp(40);
        let width = (r.saturating_sub(l).saturating_add(pad * 2)).min(self.w);
        let height = (b.saturating_sub(t).saturating_add(pad * 2)).min(self.h);
        let x = l.saturating_sub(pad).clamp(0, self.w - width);
        let y = t.saturating_sub(pad).clamp(0, self.h - height);
        Some([x, y, x + width, y + height])
    }
    // 按原录入节奏补 100ms 的长按帧。已抬起的手指不再出现在停顿中。
    fn record_frame(&mut self, e: &Value) {
        let Some(points) = e["points"].as_array() else {
            return;
        };
        let last = self.points.last().map_or(0, |p| p[0]);
        let time = n(&e["t"]).saturating_sub(self.first_time).max(last);
        if time - last > 100 {
            let mut active: Vec<_> = self
                .points
                .iter()
                .rev()
                .take_while(|p| p[0] == last)
                .filter(|p| p[4] == 0)
                .copied()
                .collect();
            active.reverse();
            if !active.is_empty() {
                let mut next = last;
                while time - next > 100 && self.points.len() + active.len() + points.len() <= 8192 {
                    next += 100;
                    for p in &mut active {
                        p[0] = next;
                    }
                    self.points.extend_from_slice(&active);
                }
            }
        }
        if points.len() + self.points.len() > 8192 {
            self.points.clear();
            self.mode = 4;
            return;
        }
        for p in points {
            self.points.push([
                time,
                n(&p[0]),
                n(&p[1]).clamp(0, self.w - 1),
                n(&p[2]).clamp(0, self.h - 1),
                n(&p[3]),
            ]);
        }
    }
    fn gesture(&mut self, e: &Value, x: i32, y: i32, action: i32) {
        if action == 0 {
            self.last = [x, y];
            self.moved = false;
            self.first_time = 0;
            self.mode = match self.mark_bounds() {
                None => 1,
                Some(mark) => {
                    if contains(mark, x, y) {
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
            self.record_frame(e);
        } else if self.mode == 4 {
            if action == 1 {
                self.mode = 0;
            }
            return;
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
        if self.popup.is_some() {
            match text(&e["op"]) {
                "touch" => return self.choice_touch(e),
                "back" | "rotate" => {
                    self.popup = None;
                    return self.draw();
                }
                "init" => self.popup = None,
                _ => {}
            }
        }
        match text(&e["op"]) {
            "init" => {
                *self = Self {
                    kind: text(&e["kind"]).to_owned(),
                    test: RecognitionPanel::new(e),
                    can_play: e["canPlay"] == true,
                    direct: e["direct"] == true
                        && matches!(text(&e["kind"]), "PinArea" | "PinNodePathString"),
                    value: text(&e["value"]).to_owned(),
                    w: n(&e["w"]).max(1),
                    h: n(&e["h"]).max(1),
                    d: (e["d"].as_f64().unwrap_or(1.) as f32).clamp(0.5, 8.),
                    dark: e["dark"] == true,
                    ..Default::default()
                };
                self.reset();
                // 手动选择动作不经过针脚编辑预览，确认和取消直接唤醒本次任务。
                if self.direct {
                    return json!({"op":"sample"});
                }
            }
            "tested" => {
                self.test.ocr_index = 0;
                self.test.expanded = false;
                self.test.raw_scroll = 0;
                self.test.result = e.clone();
                // 试点重新识别后，按实际点击框定位新列表中的匹配项。
                if let Some(bounds) = e["clickedBounds"].as_array().filter(|b| b.len() == 4) {
                    self.test.ocr_index = self
                        .test
                        .ocr_matches()
                        .iter()
                        .position(|row| {
                            ["left", "top", "right", "bottom"]
                                .iter()
                                .enumerate()
                                .all(|(i, key)| row[*key] == bounds[i])
                        })
                        .unwrap_or(0);
                }
            }
            "parameter"
                if matches!(text(&e["name"]), "控件身份" | "控件路径")
                    && matches!(
                        self.kind.as_str(),
                        "PinNodePathString" | "PinNodePathTextString"
                    ) =>
            {
                self.value = text(&e["value"]).to_owned();
                self.test.result = Value::Null;
            }
            "parameter" => {
                if e["name"] != "查找区域"
                    || crate::recognition::area(text(&e["value"]), self.w, self.h).is_some()
                {
                    if matches!(text(&e["name"]), "相似度" | "置信度")
                        && !self.test.edit
                        && !text(&e["value"]).parse::<u8>().is_ok_and(|v| v <= 100)
                    {
                        return self.draw();
                    }
                    self.test.set(text(&e["name"]), text(&e["value"]));
                    if !self.test.edit
                        && self.test.testing()
                        && matches!(text(&e["name"]), "识别方式" | "查找区域")
                    {
                        return self.test_button(-106);
                    }
                }
            }
            "back" if self.test.edit => return self.test_button(-102),
            "edit" => {
                let i = n(&e["index"]) as usize;
                if self.kind == "PinColor" && i < 3 {
                    self.rect[i] = n(&e["value"]).clamp(0, 255);
                    self.picked = (self.rect[0] << 16) | (self.rect[1] << 8) | self.rect[2];
                    self.value = rgb(self.picked);
                    if self.range != [0, i32::MAX] {
                        self.value
                            .push_str(&format!("@{}..{}", self.range[0], self.range[1]));
                    }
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
                self.frozen = e["frozen"] == true;
                self.w = n(&e["w"]).max(1);
                self.h = n(&e["h"]).max(1);
                self.reset();
                self.nodes = e["nodes"].as_array().cloned().unwrap_or_default();
            }
            "cropped" => {
                self.full = false;
                self.reset();
                if self.test.testing() {
                    return self.test_button(-106);
                }
            }
            "search" => {
                self.query = text(&e["text"]).to_owned();
                self.expanded.clear();
                if !self.query.is_empty() {
                    self.expanded.extend(0..self.nodes.len());
                }
                self.scroll = 0;
            }
            "colors" if self.full && self.kind == "PinColor" && n(&e["rgb"]) == self.picked => {
                let a = n(&e["lo"]).max(0);
                let b = n(&e["hi"]).max(a);
                self.limits = [a, b];
                if b > 0 {
                    self.range = [self.range[0].clamp(a, b), self.range[1].clamp(a, b)];
                }
            }
            "pixel" => self.picked = n(&e["pixel"]) & 0xffffff,
            "resize" | "rotate" => {
                self.w = n(&e["w"]).max(1);
                self.h = n(&e["h"]).max(1);
                if self.full {
                    return self.button(1);
                }
                if self.kind == "PinTouchPath" {
                    self.reset();
                }
            }
            "back" if self.details.open => return self.button(46),
            "back" if self.menu != 0 => return self.button(44),
            "back" if self.tree => return self.button(9),
            "back" => return self.button(1),
            "touch" => {
                let action = n(&e["a"]);
                let (x, y) = (n(&e["x"]), n(&e["y"]));
                if action == 3 {
                    if self.pressed == -3 {
                        self.sheet_offset = self.sheet_start;
                    }
                    if self.kind == "PinTouchPath" && self.full {
                        if self.mode == 1 {
                            self.points.clear();
                        }
                        self.tap = 0;
                        self.mode = 0;
                    }
                    self.pressed = 0;
                    self.zoom = false;
                    return self.draw();
                }
                if action == 0 {
                    self.last = [x, y];
                    self.sheet_start = self.sheet_offset;
                    self.pressed = self
                        .buttons
                        .iter()
                        .rev()
                        .find(|(r, _)| contains(*r, x, y))
                        .map_or(0, |(_, id)| *id);
                }
                if self.pressed == -119 {
                    let x0 = self.dp(30);
                    let length = self.dp(self.test.panel_width() - 60).max(1);
                    let level = ((x - x0).clamp(0, length) * 100 + length / 2) / length;
                    let key = if self.test.rows[self.test.row]["name"] == "OCR 测试" {
                        "置信度"
                    } else {
                        "相似度"
                    };
                    self.test.set(key, &level.to_string());
                    if action == 1 {
                        self.pressed = 0;
                    }
                    return self.draw();
                }
                if !self.full
                    && !self.details.open
                    && self.test.testing()
                    && !self.folded
                    && self.last[1] >= self.dp(46)
                {
                    if action == 0 && self.pressed == 0 {
                        self.pressed = -80;
                    }
                    if action == 2
                        && (matches!(self.pressed, -82 | -81)
                            || (self.last[1] - y).abs() > self.dp(5))
                    {
                        if (self.pressed <= -10000 || self.pressed == -82)
                            && self.test.raw_limit > 0
                        {
                            self.test.raw_scroll = self
                                .test
                                .raw_scroll
                                .saturating_add(self.last[1] - y)
                                .clamp(0, self.test.raw_limit);
                            self.pressed = -82;
                            self.last[1] = y;
                            return self.draw();
                        }
                        self.test_scroll = self.test_scroll.saturating_add(self.last[1] - y).max(0);
                        self.pressed = -81;
                        self.last[1] = y.max(self.dp(46));
                        return self.draw();
                    }
                }
                if self.full && self.kind == "PinColor" && self.limits[1] > self.limits[0] {
                    let [a, b] = self.limits;
                    let half = self.dp(144).min(self.w / 2 - self.dp(16)).max(1);
                    if action == 0
                        && (y - self.h + self.dp(152)).abs() < self.dp(24)
                        && (x - self.w / 2).abs() <= half + self.dp(14)
                    {
                        self.pressed = -70;
                    }
                    if (-72..=-70).contains(&self.pressed) {
                        let fraction =
                            ((x - self.w / 2 + half) as f64 / (2 * half) as f64).clamp(0., 1.);
                        let v = a + ((b - a) as f64 * fraction).round() as i32;
                        if self.pressed == -70 {
                            self.pressed = if (self.range[0] - v).abs() <= (self.range[1] - v).abs()
                            {
                                -71
                            } else {
                                -72
                            };
                        }
                        if self.pressed == -71 {
                            self.range[0] = v.min(self.range[1]);
                        } else {
                            self.range[1] = v.max(self.range[0]);
                        }
                        if action == 1 {
                            self.pressed = 0;
                        }
                        return self.draw();
                    }
                }
                if self.node_drag(x, y, action) {
                    return self.draw();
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
                            if self.tree && (100..10000).contains(&id) && n(&e["held"]) >= 500 {
                                self.select_node((id - 100) as usize);
                                return self.draw();
                            }
                            let anchor = self
                                .buttons
                                .iter()
                                .rev()
                                .find(|(r, i)| *i == id && contains(*r, x, y))
                                .map(|(r, _)| *r)
                                .unwrap_or_default();
                            let mut reply = self.button(id);
                            match text(&reply["op"]) {
                                "testChoice" => {
                                    return self.show_choices(
                                        reply,
                                        anchor,
                                        [n(&e["panelX"]), n(&e["panelY"])],
                                    )
                                }
                                "testEdit" | "edit" => reply["anchor"] = json!(anchor),
                                _ => {}
                            }
                            return reply;
                        }
                    }
                } else if self.tree {
                    if action == 1 && y < self.h * 3 / 10 + self.sheet_offset {
                        return self.button(9);
                    }
                } else if !self.full {
                    return json!({"op":"drag"});
                } else if action != 3 {
                    let x = x.clamp(0, self.w - 1);
                    let y = y.clamp(0, self.h - 1);
                    match self.kind.as_str() {
                        "PinPoint" | "PinColor" => {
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
                            if self.kind == "PinColor" {
                                self.limits = [0, 0];
                                self.range = [0, i32::MAX];
                                if px != x || py != y {
                                    return json!({"op":"pixel","x":px,"y":py});
                                }
                                self.picked = n(&e["pixel"]) & 0xffffff;
                            }
                        }
                        "PinArea" | "PinImage" => {
                            self.area(x, y, action == 0);
                            if action == 1 {
                                if !self.moved {
                                    if self.rect[0] == self.rect[2] || self.rect[1] == self.rect[3]
                                    {
                                        if let Some(i) = self.hit_node(x, y) {
                                            self.select_node(i)
                                        }
                                    } else {
                                        self.rect = [0; 4]
                                    }
                                }
                                self.rect = self.ordered();
                                self.mode = 0;
                            }
                        }
                        "PinTouchPath" => self.gesture(e, x, y, action),
                        _ => {
                            if let Some(i) = self.hit_node(x, y) {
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
            dp(if self.test.testing() {
                self.test.panel_width()
            } else if self.test.enabled() {
                264
            } else {
                match self.kind.as_str() {
                    "PinPoint" | "PinImage" => 128,
                    "PinTouchPath" => 144,
                    "PinArea" => 240,
                    "PinColor" => 224,
                    _ => 264,
                }
            })
            .min(self.w)
        };
        let h = if self.full {
            self.h
        } else if self.test.testing() && !self.folded {
            self.test_draw(&mut items, w, surface, ink)
        } else if self.folded {
            dp(52)
        } else {
            dp(match self.kind.as_str() {
                "PinPoint" | "PinArea" => {
                    if self.can_play {
                        134
                    } else {
                        118
                    }
                }
                "PinImage" if self.test.enabled() => 184,
                "PinImage" => 170,
                "PinTouchPath" => {
                    if self.can_play {
                        218
                    } else {
                        202
                    }
                }
                "PinColor" => 222,
                _ => 204,
            })
            .min(self.h)
        };
        let cx = w / 2;
        if !self.full && self.test.testing() && !self.folded {
            if !self.test.edit && !self.test.choose {
                for (i, name) in ["arrow_back", "save", icon].iter().enumerate() {
                    let x = cx + (i as i32 - 1) * dp(38);
                    let y = h - dp(26);
                    let mut cmd = button(x, y, i as i32 + 1, name);
                    if self.test.panel_width() != 264 {
                        items.push(json!([
                            "fill",
                            x - dp(14),
                            y - dp(14),
                            x + dp(14),
                            y + dp(14),
                            primary,
                            14
                        ]));
                        cmd[4] = json!(if self.dark { 0x333337 } else { 0xffffff });
                    }
                    items.push(cmd);
                }
            }
        } else if !self.full {
            let panel = if self.dark { 0x333337 } else { 0xe6e6e6 };
            let title_y = if self.can_play || self.test.enabled() {
                26
            } else {
                19
            };
            items.push(json!(["fill", 0, 0, w, h, panel, 16]));
            items.push(json!(["text", dp(41), dp(title_y), title, 16, ink, dp(66)]));

            if self.folded {
                items.push(button(w - dp(24), dp(24), 5, "icon_zoom_out_map"));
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
                        let width = (w - dp(16)) / titles.len() as i32;
                        let top = if self.kind == "PinColor" {
                            50
                        } else if self.can_play {
                            52
                        } else {
                            36
                        };
                        for (i, name) in titles.iter().enumerate() {
                            let x = dp(8) + width * i as i32;
                            items.push(json!([
                                "box",
                                x,
                                dp(top),
                                x + width,
                                dp(top + 36),
                                if self.dark { 0xaaaaaa } else { 0x797979 },
                                12
                            ]));
                            items.push(json!([
                                "fill",
                                x + width / 2 - dp(10),
                                dp(top - 7),
                                x + width / 2 + dp(10),
                                dp(top + 7),
                                panel,
                                0
                            ]));
                            items.push(json!([
                                "text",
                                x + width / 2,
                                dp(top),
                                name,
                                11,
                                ink,
                                width
                            ]));
                            items.push(json!([
                                "text",
                                x + width / 2,
                                dp(top + 18),
                                self.rect[i].to_string(),
                                13,
                                ink,
                                width
                            ]));
                            self.buttons
                                .push(([x, dp(top - 2), x + width, dp(top + 38)], 20 + i as i32));
                        }
                    }
                    "PinImage" if self.test.enabled() => {
                        items.push(json!(["image", dp(8), dp(44), w - dp(8), dp(140)]))
                    }
                    "PinImage" => items.push(json!(["image", dp(16), dp(30), w - dp(16), dp(126)])),
                    "PinTouchPath" => items.push(json!([
                        "path",
                        self.points,
                        primary,
                        [dp(8), h - dp(172), w - dp(8), h - dp(54)]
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
                if self.can_play {
                    let x = w - dp(26);
                    items.push(json!([
                        "fill",
                        x - dp(14),
                        dp(12),
                        x + dp(14),
                        dp(40),
                        primary,
                        14
                    ]));
                    let mut play = button(x, dp(26), 7, "play_arrow");
                    play[4] = json!(panel);
                    items.push(play);
                }
                for (i, name) in ["arrow_back", "save", icon].iter().enumerate() {
                    let x = cx + (i as i32 - 1) * dp(38);
                    let y = h - dp(26);
                    let mut cmd = button(x, y, i as i32 + 1, name);
                    if self.kind != "PinImage" {
                        items.push(json!([
                            "fill",
                            x - dp(14),
                            y - dp(14),
                            x + dp(14),
                            y + dp(14),
                            primary,
                            14
                        ]));
                        cmd[4] = json!(panel);
                    }
                    items.push(cmd);
                }
            }
        } else {
            let [l, t, r, b] = ordered;
            let accent = 0x00a9c7;
            let mut tools = vec![(1, "arrow_back"), (2, "icon_check")];
            match self.kind.as_str() {
                "PinPoint" | "PinColor" => {
                    let (x, y) = if self.zoom && (self.kind == "PinColor" || self.frozen) {
                        (cx, h / 2)
                    } else {
                        (self.rect[0], self.rect[1])
                    };
                    items.push(json!(["cross", x, y, accent]));
                    let pos = x.max(dp(64)).min(w - dp(64));
                    let top = if y > dp(112) { y - dp(64) } else { y + dp(64) };
                    let color = self.kind == "PinColor";
                    if color && !self.zoom && self.limits[1] > self.limits[0] {
                        let [a, b] = self.limits;
                        let half = dp(144).min(w / 2 - dp(16)).max(1);
                        let cy = h - dp(152);
                        let [lo, hi] = self.range.map(|v| {
                            cx - half + ((v - a) as i64 * (2 * half) as i64 / (b - a) as i64) as i32
                        });
                        items.push(json!([
                            "fill",
                            cx - half,
                            cy - dp(6),
                            cx + half,
                            cy + dp(6),
                            surface,
                            6
                        ]));
                        items.push(json!(["fill", lo, cy - dp(6), hi, cy + dp(6), accent, 6]));
                        for (i, tx) in [lo, hi].into_iter().enumerate() {
                            items.push(json!([
                                "fill",
                                tx - dp(2),
                                cy - dp(20),
                                tx + dp(2),
                                cy + dp(20),
                                accent,
                                2
                            ]));
                            if self.pressed == -71 - i as i32 {
                                items.push(json!([
                                    "fill",
                                    tx - dp(40),
                                    cy - dp(56),
                                    tx + dp(40),
                                    cy - dp(24),
                                    surface,
                                    16
                                ]));
                                items.push(json!([
                                    "text",
                                    tx,
                                    cy - dp(40),
                                    self.range[i].to_string(),
                                    13,
                                    ink,
                                    dp(76)
                                ]));
                            }
                        }
                    }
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
                        format!("{}, {}", self.rect[0], self.rect[1])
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
                    items.push(json!(["mask", 0, 0, 0, 0]));
                    items.push(json!(["path", self.points, accent]));
                    if self.mode == 0 {
                        if let Some([left, top, right, bottom]) = self.mark_bounds() {
                            items.push(json!(["box", left, top, right, bottom, accent, 0]));
                            for i in 0..4 {
                                let x = if i % 2 == 0 {
                                    left + dp(16)
                                } else {
                                    right - dp(16)
                                };
                                let y = if i < 2 { top + dp(16) } else { bottom - dp(16) };
                                let name = if self.anchor == i {
                                    "icon_radio_button_checked"
                                } else {
                                    "radio_button_unchecked"
                                };
                                items.push(json!(["icon", x, y, name, primary]));
                                self.buttons.push((
                                    [x - dp(16), y - dp(16), x + dp(16), y + dp(16)],
                                    10 + i,
                                ));
                            }
                            let [l, _, r, _] = self.path_bounds().unwrap();
                            let x = ((l + r) / 2).clamp(dp(44).min(w / 2), (w - dp(44)).max(w / 2));
                            let y = if bottom + dp(56) <= h {
                                bottom + dp(32)
                            } else if top >= dp(56) {
                                top - dp(32)
                            } else {
                                (top + bottom) / 2
                            };
                            for (i, (id, name)) in tools.iter().enumerate() {
                                let x = x + dp(if i == 0 { -22 } else { 22 });
                                items.push(json!([
                                    "fill",
                                    x - dp(20),
                                    y - dp(20),
                                    x + dp(20),
                                    y + dp(20),
                                    primary,
                                    20
                                ]));
                                items.push(json!(["icon", x, y, name, surface]));
                                self.buttons
                                    .push(([x - dp(21), y - dp(21), x + dp(21), y + dp(21)], *id));
                            }
                        }
                    }
                    return json!({"op":"draw","w":w,"h":h,"full":true,"items":items});
                }
                "PinArea" | "PinImage" => {
                    items.push(json!(["mask", l, t, r, b]));
                    for (y, name, symbol) in [
                        (h / 4, "位置微调区", "icon_my_location"),
                        (3 * h / 4, "大小微调区", "icon_zoom_out_map"),
                    ] {
                        if l >= r || t >= b || !contains([l, t, r, b], cx, y) {
                            items.push(json!([
                                "fill",
                                cx - dp(67),
                                y - dp(19),
                                cx + dp(67),
                                y + dp(19),
                                surface,
                                19
                            ]));
                            items.push(json!(["icon", cx - dp(39), y, symbol, ink]));
                            items.push(json!(["text", cx + dp(12), y, name, 14, ink, dp(81)]));
                        }
                    }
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
                            text(&self.nodes[i][6]["id"]),
                            13,
                            ink,
                            w - dp(32)
                        ]));
                    }
                    tools.push((8, "more_horiz"));
                }
            }
            let node = self.kind.starts_with("PinNode");
            let area =
                (node || matches!(self.kind.as_str(), "PinImage" | "PinArea")) && l < r && t < b;
            let cy = if area {
                if h < b - t + dp(56) {
                    b - dp(32)
                } else if h < b + dp(56) {
                    t - dp(32)
                } else {
                    b + dp(32)
                }
            } else if t > h - dp(116) {
                dp(68)
            } else {
                h - dp(88)
            };
            let cy = if node {
                let cy = if area && (b - t) * 2 > h {
                    b - dp(68)
                } else if area && b + dp(96) < h {
                    b + dp(32)
                } else if area && t >= dp(96) {
                    t - dp(64)
                } else {
                    h - dp(120)
                };
                let center = if area { (l + r) / 2 } else { cx };
                let step = dp(36).min(w / 5);
                let center = center.clamp(step * 5 / 2, w - step * 5 / 2);
                for (j, name) in [
                    "icon_keyboard_arrow_up",
                    "keyboard_arrow_down",
                    "icon_keyboard_arrow_left",
                    "icon_keyboard_arrow_right",
                    "icon_visibility",
                ]
                .iter()
                .enumerate()
                {
                    let x = center + (j as i32 - 2) * step;
                    let y = cy + dp(42);
                    items.push(json!([
                        "fill",
                        x - step / 2,
                        y - dp(17),
                        x + step / 2,
                        y + dp(17),
                        surface,
                        16
                    ]));
                    items.push(button(x, y, if j == 4 { 45 } else { 14 + j as i32 }, name));
                }
                cy
            } else {
                cy
            };
            let step = dp(44).min((w - dp(12)) / tools.len() as i32);
            let tw = step * tools.len() as i32;
            let left = if area {
                ((l + r - tw) / 2).clamp(0, w - tw)
            } else {
                cx - tw / 2
            };
            items.push(json!([
                "fill",
                left - dp(4),
                cy - dp(24),
                left + tw + dp(4),
                cy + dp(24),
                surface,
                24
            ]));
            for (i, (id, name)) in tools.into_iter().enumerate() {
                items.push(button(left + step / 2 + step * i as i32, cy, id, name));
            }
        }
        if !self.full && self.test.enabled() && !self.folded && !self.test.edit && !self.test.choose
        {
            let x = w - dp(26);
            items.push(button(w - dp(62), dp(26), 5, "icon_zoom_in_map"));
            items.push(json!([
                "fill",
                x - dp(14),
                dp(12),
                x + dp(14),
                dp(40),
                primary,
                14
            ]));
            let mut switch = button(x, dp(26), -113, "swap_horiz");
            switch[4] = json!(if self.dark { 0x333337 } else { 0xffffff });
            items.push(switch);
        }
        self.buttons.extend(targets);
        if self.tree {
            self.draw_nodes(&mut items, [surface, ink, primary]);
        }
        if self.details.open {
            // 测试浮窗内复用属性面板，只在当前浮窗范围内绘制和命中。
            let screen = (self.w, self.h);
            if self.test.node_preview.is_some() {
                self.buttons.clear();
                (self.w, self.h) = (w, h);
            }
            self.draw_detail(&mut items, [surface, ink, primary]);
            (self.w, self.h) = screen;
        }
        json!({"op":"draw","w":w,"h":h,"full":self.full,"items":items,"zoom":self.zoom,"x":self.rect[0],"y":self.rect[1],"tree":self.tree,"rgb":self.picked,"range":self.range})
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
    fn trial_tap_tracks_live_ocr_position() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinArea","w":1080,"h":1920,"d":2,"test":[{"name":"OCR 测试","fields":{"文本":{"value":"编号"}}}]}));
        let rows = json!([{"text":"无关"},{"text":"编号一","left":0,"top":1,"right":2,"bottom":3},{"text":"编号二","left":10,"top":11,"right":12,"bottom":13}]);
        p.event(&json!({"op":"tested","clicked":true,"hits":rows,"clickedBounds":[10,11,12,13]}));
        assert_eq!(p.test.ocr_hit().unwrap()["text"], "编号二");
        p.event(&json!({"op":"tested","hits":rows}));
        assert_eq!(p.test.ocr_index, 0);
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
    fn gesture_origin_and_short_edge_scaling() {
        let mut p = Picker::default();
        let value=json!({"points":[[0,0,330,590,0],[80,0,332,593,1]],"anchor":3,"width":360,"height":640}).to_string();
        p.event(&json!({"op":"init","kind":"PinTouchPath","w":720,"h":1600,"value":value,"canPlay":true}));
        assert_eq!(
            p.button(7)["points"],
            json!([[0, 0, 660, 1500, 0], [80, 0, 664, 1506, 1]])
        );
        p.event(&json!({"op":"resize","w":640,"h":360}));
        assert_eq!(p.points[0], [0, 0, 610, 310, 0]);
        p.event(&json!({"op":"resize","w":360,"h":640}));
        assert_eq!(p.points[0], [0, 0, 330, 590, 0]);
    }
    #[test]
    fn gesture_marks_follow_edges_and_cancel_cleanly() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinTouchPath","w":360,"h":720}));
        p.event(&json!({"op":"full","w":360,"h":720}));
        assert!(p.buttons.is_empty());
        let tap = |a, t| json!({"op":"touch","x":359,"y":719,"points":[[0,359,719,a]],"a":a,"t":t});
        p.event(&tap(0, 0));
        p.event(&tap(3, 20));
        assert!(p.points.is_empty() && p.buttons.is_empty());
        p.event(&tap(0, 0));
        p.event(&tap(1, 351));
        assert_eq!(
            p.points.iter().map(|p| p[0]).collect::<Vec<_>>(),
            vec![0, 100, 200, 300, 351]
        );
        assert_eq!(p.mark_bounds(), Some([280, 640, 360, 720]));
        assert_eq!(p.buttons.len(), 6);
        for (rect, _) in &p.buttons {
            assert!(rect[0] >= 0 && rect[1] >= 0 && rect[2] <= 360 && rect[3] <= 720);
        }
        p.event(&json!({"op":"touch","x":310,"y":675,"a":0}));
        assert!(p.buttons.is_empty());
        p.event(&json!({"op":"touch","x":280,"y":625,"a":2}));
        p.event(&json!({"op":"touch","x":280,"y":625,"a":1}));
        assert_eq!(p.path_bounds(), Some([329, 669, 329, 669]));
    }

    #[test]
    fn multiple_fingers_pause_and_release_independently() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinTouchPath","w":360,"h":720}));
        p.event(&json!({"op":"full","w":360,"h":720}));
        p.gesture(&json!({"points":[[0,10,20,0]],"t":0}), 10, 20, 0);
        p.gesture(
            &json!({"points":[[0,17,21,0],[3,80,120,0]],"t":350}),
            17,
            21,
            5,
        );
        p.gesture(
            &json!({"points":[[0,17,21,1],[3,90,130,0]],"t":560}),
            17,
            21,
            6,
        );
        p.gesture(&json!({"points":[[3,110,130,1]],"t":800}), 110, 130, 1);
        assert_eq!(p.points[0], [0, 0, 17, 21, 0]);
        assert_eq!(p.points.last(), Some(&[450, 3, 110, 130, 1]));
        assert_eq!(
            p.points.iter().filter(|v| v[0] > 210 && v[1] == 0).count(),
            0
        );
        assert_eq!(p.points.iter().filter(|v| v[0] == 310).count(), 1);
        for now in [1000, 1220] {
            p.gesture(&Value::Null, 60, 70, 0);
            p.gesture(&json!({"time":now}), 60, 70, 1);
        }
        assert_eq!(p.points.len(), 5);
        assert!(p.points.iter().all(|v| [0, 210, 450].contains(&v[0])));
    }

    #[test]
    fn choice_popup_and_input_anchor() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinPoint","w":360,"h":720}));
        let field = p.buttons.iter().find(|(_, id)| *id == 20).unwrap().0;
        let touch = |a, x, y| json!({"op":"touch","x":x,"y":y,"a":a});
        p.event(&touch(0, 30, 54));
        let edit = p.event(&touch(1, 30, 54));
        assert_eq!(edit["anchor"], json!(field));
        let opts = json!({"name":"模型","value":"甲","list":["甲","乙","丙"]});
        p.show_choices(opts.clone(), [8, 40, 95, 78], [150, 555]);
        let [x, top, _, bottom] = p.popup.as_ref().unwrap().bounds;
        assert_eq!(bottom, 595);
        p.event(&touch(0, x + 30, top + 80));
        p.event(&touch(1, x + 30, top + 80));
        assert_eq!(p.test.values["模型"], "乙");
        p.show_choices(opts, [8, 40, 95, 78], [150, 10]);
        assert_eq!(p.popup.as_ref().unwrap().bounds[1], 88);
        p.event(&json!({"op":"back"}));
        assert!(p.popup.is_none());
        assert_eq!(p.test.values["模型"], "乙");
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

include!("recognition_panel.rs");

#[cfg(test)]
mod run_picker_tests {
    use super::*;
    #[test]
    fn direct_cancel_confirm_and_node_return() {
        let mut p = Picker::default();
        let init = json!({"op":"init","direct":true,"kind":"PinArea","w":600,"h":900});
        assert_eq!(p.event(&init)["op"], "sample");
        p.event(&json!({"op":"full","w":600,"h":900}));
        assert_eq!(p.event(&json!({"op":"back"}))["op"], "cancel");
        p.event(&init);
        p.event(&json!({"op":"full","w":600,"h":900}));
        p.rect = [40, 80, 20, 60];
        assert_eq!(p.button(2)["value"], "600(20,60,40,80)");
        p.event(&json!({"op":"init","direct":true,"kind":"PinNodePathString","w":600,"h":900}));
        p.event(&json!({"op":"full","w":600,"h":900,"nodes":[[0,0,600,900,-1,"Frame[0]"],[6,6,12,12,0,"Button[1]"]]}));
        p.select_node(1);
        let r = p.button(2);
        assert_eq!(r["op"], "save");
        assert_eq!(r["index"], 1);
        assert_eq!(r["value"], "Frame[0]\nButton[1]");
    }
}
