//! 节点快照仅在一次选择期间存在。筛选、位置命中及树导航复用同一个节点索引。
use super::*;
const TYPES: [&str; 4] = ["仅可用", "顶部优先", "深度优先", "最小面积优先"];
const FILTERS: [&str; 12] = [
    "全部",
    "可点击",
    "可编辑",
    "可勾选",
    "已勾选",
    "可聚焦",
    "已聚焦",
    "已选中",
    "已启用",
    "已禁用",
    "可见",
    "不可见",
];
fn depth(nodes: &[Value], node: &Value) -> i32 {
    let mut level = 0;
    let mut parent = n(&node[4]);
    while parent >= 0 && level < 96 {
        let Some(row) = nodes.get(parent as usize) else {
            break;
        };
        parent = n(&row[4]);
        level += 1;
    }
    level
}
impl Picker {
    fn matches_node(&self, node: &Value) -> bool {
        let props = &node[6];
        let key = match self.node_filter {
            1 => "clickable",
            2 => "editable",
            3 => "checkable",
            4 => "checked",
            5 => "focusable",
            6 => "focused",
            7 => "selected",
            8 | 9 => "enabled",
            10 | 11 => "visible",
            _ => return true,
        };
        props[key].as_bool().unwrap_or_default() != matches!(self.node_filter, 9 | 11)
    }
    pub(super) fn hit_node(&self, x: i32, y: i32) -> Option<usize> {
        self.nodes
            .iter()
            .enumerate()
            .filter(|(_, node)| {
                contains(std::array::from_fn(|j| n(&node[j])), x, y)
                    && self.matches_node(node)
                    && (self.node_mode != 0 || node[6]["usable"] != false)
            })
            .max_by_key(|(_, node)| match self.node_mode {
                2 => i64::from(depth(&self.nodes, node)),
                3 => {
                    -(i64::from(n(&node[2])) - i64::from(n(&node[0])))
                        * (i64::from(n(&node[3])) - i64::from(n(&node[1])))
                }
                _ => 0,
            })
            .map(|(i, _)| i)
    }
    pub(super) fn draw_nodes(&mut self, items: &mut Vec<Value>, [surface, ink, primary]: [i32; 3]) {
        let (w, h) = (self.w, self.h);
        let dp = |n: i32| (n as f32 * self.d).round() as i32;
        let base = h * 3 / 10 + self.sheet_offset;
        let top = base + dp(48);
        self.buttons.clear();
        items.push(json!(["sheet", 0, base, w, h, self.pressed == -3]));
        items.push(json!(["fill", 0, base, w, h + dp(24), surface, 24]));
        items.push(json!([
            "fill",
            w / 2 - dp(16),
            base + dp(22),
            w / 2 + dp(16),
            base + dp(26),
            0x99989c,
            2
        ]));
        self.buttons.push(([0, base, w, top], 79));
        items.push(json!(["icon", dp(22), top + dp(26), "search", ink]));
        let field = (w - dp(192)).max(w / 4);
        items.push(json!([
            "box",
            dp(4),
            top + dp(6),
            field - dp(4),
            top + dp(46),
            ink,
            20
        ]));
        items.push(json!([
            "text",
            field / 2 + dp(16),
            top + dp(26),
            if self.query.is_empty() {
                "长按列表项选中"
            } else {
                &self.query
            },
            12,
            ink,
            (field - dp(50)).max(1)
        ]));
        self.buttons.push(([0, top, field, top + dp(52)], 18));
        let icon_w = ((w - field) / 5).min(dp(40));
        let mut x = field;
        for (id, icon) in [(26, "icon_upload"), (27, "icon_download")] {
            items.push(json!(["icon", x + icon_w / 2, top + dp(26), icon, ink]));
            self.buttons.push(([x, top, x + icon_w, top + dp(52)], id));
            x += icon_w;
        }
        let space = (w - x) / 2;
        for (id, name) in [(28, TYPES[self.node_mode]), (29, FILTERS[self.node_filter])] {
            items.push(json!([
                "text",
                x + space / 2 - dp(8),
                top + dp(26),
                name,
                12,
                ink,
                (space - dp(18)).max(1)
            ]));
            items.push(json!([
                "icon",
                x + space - dp(10),
                top + dp(26),
                "keyboard_arrow_down",
                ink
            ]));
            self.buttons.push(([x, top, x + space, top + dp(52)], id));
            x += space;
        }
        items.push(json!([
            "box",
            field,
            top + dp(6),
            w - dp(2),
            top + dp(46),
            ink,
            20
        ]));
        let y0 = top + dp(52);
        let row_h = dp(48);
        // 只检索用户刚刚取样或导入的内容；无效正则回退普通文本匹配。
        let q = self.query.to_lowercase();
        let regex = if q.is_empty() {
            None
        } else {
            regex::RegexBuilder::new(&self.query)
                .case_insensitive(true)
                .size_limit(524288)
                .build()
                .ok()
        };
        let mut children = std::collections::BTreeSet::new();
        let mut shown = vec![false; self.nodes.len()];
        for (id, node) in self.nodes.iter().enumerate() {
            shown[id] = if let Some(parent) = node[4].as_u64().map(|j| j as usize) {
                children.insert(parent);
                shown.get(parent) == Some(&true) && self.expanded.contains(&parent)
            } else {
                true
            };
        }
        let rows: Vec<_> = self
            .nodes
            .iter()
            .enumerate()
            .filter(|(id, node)| {
                shown[*id]
                    && self.matches_node(node)
                    && (q.is_empty()
                        || [
                            &node[5],
                            &node[6]["text"],
                            &node[6]["desc"],
                            &node[6]["id"],
                            &node[6]["clazz"],
                        ]
                        .into_iter()
                        .filter_map(Value::as_str)
                        .any(|s| {
                            regex
                                .as_ref()
                                .map_or_else(|| s.to_lowercase().contains(&q), |r| r.is_match(s))
                        }))
            })
            .collect();
        self.scroll = self
            .scroll
            .min((rows.len() as i32 * row_h - (h - y0) + dp(48)).max(0));
        for (index, (id, node)) in rows.into_iter().enumerate() {
            let y = y0 + index as i32 * row_h - self.scroll;
            if y < y0 || y + row_h > h {
                continue;
            }
            let x = dp(16 + depth(&self.nodes, node).min(8) * 12);
            let fill = match (self.dark, self.selected == Some(id)) {
                (true, true) => 0x51466a,
                (true, false) => 0x343239,
                (false, true) => 0xddd5ec,
                (false, false) => 0xe7e6e9,
            };
            items.push(json!([
                "fill",
                x - dp(14),
                y + dp(1),
                w - dp(4),
                y + row_h - dp(1),
                fill,
                8
            ]));
            if children.contains(&id) {
                items.push(json!([
                    "icon",
                    x,
                    y + row_h / 2,
                    if self.expanded.contains(&id) {
                        "icon_keyboard_arrow_up"
                    } else {
                        "keyboard_arrow_down"
                    },
                    ink
                ]));
            }
            items.push(json!([
                "icon",
                x + dp(36),
                y + row_h / 2,
                if node[6]["visible"] == false {
                    "visibility_off"
                } else {
                    "icon_visibility"
                },
                ink
            ]));
            items.push(json!([
                "icon",
                w - dp(28),
                y + row_h / 2,
                "icon_info",
                primary
            ]));
            let mut title = String::new();
            for value in [&node[6]["text"], &node[6]["desc"], &node[5]] {
                let t = text(value);
                if !t.is_empty() && t != title {
                    if !title.is_empty() {
                        title.push_str(" | ");
                    }
                    title.push_str(t);
                }
            }
            let room = (w - x - dp(112)).max(1);
            items.push(json!([
                "text",
                x + dp(60) + room / 2,
                y + row_h / 2,
                title,
                12,
                ink,
                room
            ]));
            self.buttons.push(([0, y, w, y + row_h], 100 + id as i32));
            self.buttons
                .push(([x + dp(12), y, x + dp(60), y + row_h], 20000 + id as i32));
            self.buttons
                .push(([w - dp(52), y, w, y + row_h], 10000 + id as i32));
        }
        if self.menu != 0 {
            self.buttons.clear();
            self.buttons.push(([0, 0, w, h], 44));
            let labels: &[&str] = if self.menu == 1 { &TYPES } else { &FILTERS };
            let row_h = dp(48);
            let anchor = x - space * (3 - self.menu as i32);
            let width = dp(180).min(w - dp(16)).max(1);
            let left = anchor.min(w - width - dp(8)).max(0);
            let right = left + width;
            let below = h - y0 - dp(8);
            let above = top - dp(32);
            let visible = below
                .max(above)
                .min(dp(412))
                .min(row_h * labels.len() as i32 + dp(16))
                .max(1);
            let y0 = if below >= visible {
                y0
            } else {
                (top - visible).max(0)
            };
            let limit = (row_h * labels.len() as i32 + dp(16) - visible).max(0);
            self.menu_scroll = self.menu_scroll.clamp(0, limit);
            let fill = if self.dark { 0x35343b } else { 0xececec };
            items.push(json!([
                "popup",
                left,
                y0,
                right,
                y0 + visible,
                anchor,
                top + dp(6),
                anchor + space,
                top + dp(46)
            ]));
            items.push(json!(["fill", left, y0, right, y0 + visible, fill, 16]));
            items.push(json!([
                "box",
                left,
                y0,
                right,
                y0 + visible,
                if self.dark { 0x54545a } else { 0xcecece },
                16
            ]));
            for (idx, label) in labels.iter().enumerate() {
                let y = y0 + dp(8) + idx as i32 * row_h - self.menu_scroll;
                if y + row_h / 2 < y0 + dp(8) || y + row_h / 2 > y0 + visible - dp(8) {
                    continue;
                }
                let width = dp(14 * label.chars().count() as i32).min(right - left - dp(16));
                let x = (left + dp(24) + width / 2).min(right - dp(8) - width / 2);
                items.push(json!(["text", x, y + row_h / 2, label, 14, ink, width]));
                self.buttons.push((
                    [left, y.max(y0), right, (y + row_h).min(y0 + visible)],
                    30 + idx as i32,
                ));
            }
            if limit > 0 {
                let track = visible - dp(16);
                let len = (track * visible / (visible + limit)).max(dp(10));
                let y = y0 + dp(8) + (track - len) * self.menu_scroll / limit;
                items.push(json!([
                    "fill",
                    right - dp(11),
                    y,
                    right - dp(7),
                    y + len,
                    0x99989c,
                    0
                ]));
            }
        }
    }
}

#[derive(Default)]
pub(super) struct Detail {
    pub open: bool,
    pub scroll: i32,
    all: bool,
    folded: bool,
    offset: [i32; 2],
}
const KEYS: [&str; 28] = [
    "控件类",
    "控件ID",
    "控件身份",
    "文本",
    "描述",
    "同级序号",
    "可点击",
    "可见",
    "区域",
    "大小",
    "父节点",
    "有子节点",
    "包名",
    "可长按",
    "可滚动",
    "可获得焦点",
    "可编辑",
    "已选中",
    "已勾选",
    "已聚焦",
    "是否启用",
    "提示文本",
    "层级深度",
    "支持操作",
    "窗口ID",
    "输入类型",
    "资源名",
    "来源布局",
];
impl Picker {
    // 屏幕工具栏可循环切换同级，详情窗边界处隐藏不可用操作。
    pub(super) fn relative_node(&self, id: i32, wrap: bool) -> Option<usize> {
        let i = self.selected?;
        let parent = n(&self.nodes[i][4]);
        let sibling = |j: &usize| n(&self.nodes[*j][4]) == parent;
        match id {
            14 => usize::try_from(parent).ok(),
            15 => self.nodes.iter().position(|row| n(&row[4]) == i as i32),
            16 if parent >= 0 => (0..i).rev().find(sibling).or_else(|| {
                if wrap {
                    (i + 1..self.nodes.len()).rev().find(sibling)
                } else {
                    None
                }
            }),
            17 if parent >= 0 => (i + 1..self.nodes.len()).find(sibling).or_else(|| {
                if wrap {
                    (0..i).find(sibling)
                } else {
                    None
                }
            }),
            _ => None,
        }
    }
    // 详情显示中文布尔值；复制使用原始布尔、路径和 Android 矩形格式。
    fn property(&self, index: usize, copy: bool) -> String {
        let Some(i) = self.selected else {
            return String::new();
        };
        let row = &self.nodes[i];
        let [l, t, r, b] = self.rect;
        let v = &row[6];
        let parent = self.relative_node(14, false);
        let value = match index {
            2 if copy => return self.node_path(),
            2 => return text(&row[5]).into(),
            8 if copy => return format!("Rect({l}, {t} - {r}, {b})"),
            8 => return format!("左: {l}, 上: {t}, 右: {r}, 下: {b}"),
            9 => return format!("{} × {}", r - l, b - t),
            10 if copy => return self.path_from(parent),
            10 => {
                return parent
                    .map(|p| text(&self.nodes[p][5]).to_owned())
                    .unwrap_or_default()
            }
            11 => Value::Bool(self.relative_node(15, false).is_some()),
            12 if v["package"].is_null() => {
                return text(&v["id"])
                    .split_once(':')
                    .map(|(s, _)| s.to_owned())
                    .unwrap_or_default()
            }
            22 => return depth(&self.nodes, row).to_string(),
            _ => v[[
                "clazz",
                "id",
                "",
                "text",
                "desc",
                "index",
                "clickable",
                "visible",
                "",
                "",
                "",
                "",
                "package",
                "longClickable",
                "scrollable",
                "focusable",
                "editable",
                "selected",
                "checked",
                "focused",
                "enabled",
                "hint",
                "",
                "actionCount",
                "windowId",
                "inputType",
                "resourceName",
                "layout",
            ][index]]
                .clone(),
        };
        match value {
            Value::Null => String::new(),
            Value::String(s) => s,
            Value::Bool(b) if !copy => if b { "是" } else { "否" }.into(),
            v => v.to_string(),
        }
    }
    pub(super) fn detail_button(&mut self, id: i32) -> Value {
        match id {
            45 if self.selected.is_some() => {
                self.details.open = true;
                self.details.folded = false;
                self.details.scroll = 0;
            }
            46 => self.details = Detail::default(),
            47 => self.details.folded = !self.details.folded,
            48 => {
                self.details.all = !self.details.all;
                self.details.scroll = 0;
            }
            50..=77 => return json!({"op":"copy","value":self.property((id-50) as usize,true)}),
            _ => {}
        }
        self.draw()
    }
    pub(super) fn sheet_peek(&self) -> i32 {
        (self.h - self.h * 3 / 10 - self.dp(128)).max(0)
    }
    pub(super) fn node_drag(&mut self, x: i32, y: i32, action: i32) -> bool {
        if self.tree && !self.details.open && self.menu == 0 {
            let dy = y - self.last[1];
            if action == 2 && (self.pressed == -3 || (self.pressed == 79 && dy.abs() > self.dp(4)))
            {
                self.pressed = -3;
                self.sheet_offset = (self.sheet_offset + dy)
                    .clamp(0, (self.h - self.h * 3 / 10 - self.dp(8)).max(0));
                self.last = [x, y];
                return true;
            }
            if action == 1 && self.pressed == -3 {
                self.pressed = 0;
                let peek = self.sheet_peek();
                if self.sheet_offset > peek + self.dp(64) {
                    self.tree = false;
                    self.sheet_offset = 0;
                } else {
                    self.sheet_offset = if self.sheet_offset > peek / 2 {
                        peek
                    } else {
                        0
                    };
                }
                return true;
            }
        }
        if action != 2 {
            return false;
        }
        let (dx, dy) = (x - self.last[0], y - self.last[1]);
        if self.pressed != -2 && dx.abs().max(dy.abs()) < self.dp(4) {
            return false;
        }
        if self.menu != 0 && ((30..=41).contains(&self.pressed) || self.pressed == -2) {
            self.menu_scroll -= dy;
        } else if self.details.open && self.pressed == 49 {
            self.details.offset[0] += dx;
            self.details.offset[1] += dy;
            self.last = [x, y];
            return true;
        } else if self.details.open && ((50..=78).contains(&self.pressed) || self.pressed == -2) {
            self.details.scroll = (self.details.scroll - dy).max(0);
        } else {
            return false;
        }
        self.last = [x, y];
        self.pressed = -2;
        true
    }
    pub(super) fn draw_detail(
        &mut self,
        items: &mut Vec<Value>,
        [surface, ink, primary]: [i32; 3],
    ) {
        let Some(i) = self.selected else { return };
        let dp = |n: i32| (self.d * n as f32).round() as i32;
        let w = dp(324).min(self.w - dp(12));
        let h = dp(486).min(self.h - dp(64)).max(dp(140));
        let (cx, cy) = ((self.w - w) / 2, (self.h - h) / 2);
        let left = (cx + self.details.offset[0]).clamp(0, self.w - w);
        let top = (cy + self.details.offset[1]).clamp(0, (self.h - h).max(0));
        self.details.offset = [left - cx, top - cy];
        let right = left + w;
        let bottom = top + h;
        let fill = if self.dark { 0x323138 } else { 0xe6e6e6 };
        if self.details.folded {
            items.push(json!([
                "fill",
                left,
                top,
                left + dp(40),
                top + dp(40),
                fill,
                18
            ]));
            items.push(json!([
                "icon",
                left + dp(20),
                top + dp(20),
                "icon_widgets",
                ink
            ]));
            self.buttons
                .push(([left, top, left + dp(40), top + dp(40)], 47));
            return;
        }
        self.buttons.push(([left, top, right, bottom], 49));
        items.push(json!(["fill", left, top, right, bottom, fill, 16]));
        for (x, id, icon) in [
            (left + dp(26), 47, "icon_zoom_in_map"),
            (right - dp(26), 46, "icon_close"),
        ] {
            items.push(json!(["icon", x, top + dp(18), icon, ink]));
            self.buttons
                .push(([x - dp(20), top, x + dp(20), top + dp(40)], id));
        }
        let title = [3, 4]
            .into_iter()
            .map(|k| self.property(k, false))
            .find(|v| !v.trim().is_empty())
            .unwrap_or_else(|| "控件属性".into());
        items.push(json!([
            "text",
            left + w / 2,
            top + dp(18),
            title,
            14,
            ink,
            w - dp(96)
        ]));
        let [l, t, r, b] = self.rect;
        let x = right - dp(112);
        for (j, txt) in [
            format!("第 {} 层  ·  中心", depth(&self.nodes, &self.nodes[i]) + 1),
            format!("({}, {})", (l + r) / 2, (t + b) / 2),
        ]
        .iter()
        .enumerate()
        {
            items.push(json!([
                "text",
                (left + x) / 2,
                top + dp(52 + j as i32 * 16),
                txt,
                13,
                ink,
                x - left - dp(8)
            ]));
        }
        items.push(json!([
            "fill",
            x,
            top + dp(40),
            right - dp(8),
            top + dp(80),
            if self.dark { 0x46454c } else { 0xd9d9d9 },
            20
        ]));
        items.push(json!([
            "text",
            x + dp(52),
            top + dp(60),
            if self.details.all {
                "常用属性"
            } else {
                "全部属性"
            },
            14,
            ink,
            dp(90)
        ]));
        self.buttons
            .push(([x, top + dp(40), right - dp(8), top + dp(80)], 48));
        let (x, y, end) = (left + dp(8), top + dp(84), bottom - dp(36));
        let width = w - dp(16);
        items.push(json!(["fill", x, y, x + width, end, surface, 16]));
        self.buttons.push(([x, y, x + width, end], 78));
        let indexes: Vec<usize> = if self.details.all {
            (0..28).collect()
        } else {
            vec![3, 4, 1, 0, 6, 7, 8, 9, 2, 5]
        };
        let room = (width - dp(116)).max(dp(20));
        let mut rows = vec![];
        let mut total = 0;
        for k in indexes {
            let s = self.property(k, false);
            let mut lines = vec![String::new()];
            let mut used = 0;
            for c in s.chars() {
                let next = if c.is_ascii() { dp(7) } else { dp(12) };
                if used + next > room || c == '\n' {
                    lines.push(String::new());
                    used = 0
                }
                if c != '\n' {
                    lines.last_mut().unwrap().push(c);
                    used += next;
                }
            }
            let height = dp((lines.len() as i32 * 16 + 14).max(40));
            rows.push((k, lines, height, total, s.is_empty()));
            total += height;
        }
        self.details.scroll = self.details.scroll.min((total - end + y).max(0));
        for (k, lines, height, offset, empty) in rows {
            let base = y + offset - self.details.scroll;
            let center = base + height / 2;
            if base >= end || base + height <= y {
                continue;
            }
            if base > y {
                items.push(json!([
                    "fill",
                    x,
                    base,
                    x + width,
                    base + dp(1),
                    if self.dark { 0x54545a } else { 0xcecece },
                    0
                ]));
            }
            if center >= y + dp(8) && center < end - dp(8) {
                items.push(json!([
                    "text",
                    x + dp(36),
                    center,
                    KEYS[k],
                    12,
                    ink,
                    dp(70)
                ]));
                if !empty {
                    items.push(json!([
                        "icon",
                        x + width - dp(20),
                        center,
                        "icon_content_copy",
                        primary
                    ]));
                    self.buttons.push((
                        [
                            x + width - dp(40),
                            base.max(y),
                            x + width,
                            (base + height).min(end),
                        ],
                        50 + k as i32,
                    ));
                }
            }
            for (j, line) in lines.iter().enumerate() {
                let yy = center + dp(16 * j as i32 + 8 - 8 * lines.len() as i32);
                if yy >= y + dp(7) && yy <= end - dp(7) {
                    let label = if empty { "—" } else { line.as_str() };
                    let len = label
                        .chars()
                        .map(|c| if c.is_ascii() { dp(7) } else { dp(12) })
                        .sum::<i32>();
                    items.push(json!([
                        "text",
                        x + dp(76) + len.min(room) / 2,
                        yy,
                        label,
                        12,
                        ink,
                        room
                    ]));
                }
            }
        }
        for (j, (id, icon)) in [
            (14, "icon_keyboard_arrow_up"),
            (16, "icon_keyboard_arrow_left"),
            (17, "icon_keyboard_arrow_right"),
            (15, "keyboard_arrow_down"),
        ]
        .iter()
        .enumerate()
        {
            if self.relative_node(*id, false).is_some() {
                let xx = x + width * j as i32 / 4;
                items.push(json!(["icon", xx + width / 8, bottom - dp(18), icon, ink]));
                self.buttons.push(([xx, end, xx + width / 4, bottom], *id));
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn permission_requires_playable_card_and_confirmed_button() {
        for (id, pin, playable) in [
            ("TOUCH", 2, true),
            ("GESTURE", 2, true),
            ("TOUCH_POINT", 2, true),
            ("LOG", 5, false),
            ("MANUAL_START", 8, false),
        ] {
            let mut g = Graph::default();
            g.add(Action::from_def(index(id)));
            g.popup = key(0, field(pin, VALUE));
            let req: Value = serde_json::from_str(&g.screen_request()).unwrap();
            assert_eq!(req["canPlay"], playable, "{id}");
        }
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinPoint","w":1080,"h":1920,"canPlay":true,"value":"(13,27)"}));
        let tap = |action| json!({"op":"touch","x":102,"y":26,"a":action});
        assert_eq!(p.event(&tap(1))["op"], "drag");
        assert_eq!(p.event(&tap(0))["op"], "draw");
        assert_eq!(p.event(&tap(3))["op"], "draw");
        assert_ne!(p.event(&tap(1))["op"], "play");
        p.event(&tap(0));
        assert_eq!(
            p.event(&tap(1))["points"],
            json!([[0, 0, 13, 27, 0], [50, 0, 13, 27, 1]])
        );
    }
    #[test]
    fn preview_metrics_and_area_fine_adjustment() {
        for (kind, w, h) in [
            ("PinPoint", 128, 118),
            ("PinImage", 128, 170),
            ("PinTouchPath", 144, 202),
        ] {
            let mut p = Picker::default();
            let frame = p.event(&json!({"op":"init","kind":kind,"w":1080,"h":1920,"d":2.0}));
            assert_eq!(frame["w"], w * 2, "{kind}");
            assert_eq!(frame["h"], h * 2, "{kind}");
        }
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinArea","w":1080,"h":1920}));
        p.rect = [100, 100, 300, 300];
        p.area(500, 500, true);
        p.area(550, 475, false);
        assert_eq!(p.rect, [110, 95, 310, 295]);
        p.area(500, 1200, true);
        p.area(475, 1250, false);
        assert_eq!(p.rect, [110, 95, 305, 305]);
    }
    #[test]
    fn color_area_range_roundtrip() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinColor","w":1080,"h":1920,"value":"(1,2,3)"}));
        p.event(&json!({"op":"full","w":1080,"h":1920}));
        p.event(&json!({"op":"colors","rgb":0x010203,"lo":10,"hi":100}));
        assert_eq!(p.range, [10, 100]);
        for a in [0, 2, 1] {
            p.event(&json!({"op":"touch","a":a,"x":if a==0{396}else{540},"y":1768}));
        }
        p.button(2);
        assert_eq!(p.value, "(1,2,3)@55..100");
        assert_eq!(color(&p.value), 0x010203);
        p.event(&json!({"op":"full","w":1080,"h":1920}));
        assert_eq!(p.range, [55, 100]);
    }

    #[test]
    fn sheet_and_menu_markers_keep_anchor_and_bounds() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinNodePathString","w":400,"h":760}));
        p.event(&json!({"op":"full","w":400,"h":760,"nodes":[[0,0,400,760,-1,"Root",{}]]}));
        let sheet = p.button(8);
        let rows = sheet["items"].as_array().unwrap();
        assert!(rows
            .iter()
            .any(|item| *item == json!(["sheet", 0, 228, 400, 760, false])));
        let menu = p.button(29);
        let rows = menu["items"].as_array().unwrap();
        let split = rows.iter().position(|item| item[0] == "popup").unwrap();
        assert!(rows[..split].iter().any(|item| item[3] == "Root"));
        let marker = &rows[split];
        assert_eq!(marker[2], 328);
        assert_eq!(marker[4], 740);
        assert!(n(&marker[5]) <= 372 && n(&marker[7]) >= 372);
        assert_eq!(marker[6], 282);
        let dismissed = p.button(44);
        assert!(dismissed["items"]
            .as_array()
            .unwrap()
            .iter()
            .all(|item| item[0] != "popup"));
    }
    #[test]
    fn drawer_handle_tap_drag_and_cancel() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinNodePathString","w":400,"h":760}));
        p.event(&json!({"op":"full","w":400,"h":760}));
        p.button(8);
        let finger = |a, y| json!({"op":"touch","a":a,"x":200,"y":y});
        for a in [0, 1] {
            p.event(&finger(a, 252));
        }
        assert_eq!(p.sheet_offset, 404);
        for (a, y) in [(0, 656), (2, 410), (3, 410)] {
            p.event(&finger(a, y));
        }
        assert_eq!(p.sheet_offset, 404);
        for (a, y) in [(0, 656), (2, 410), (1, 410)] {
            p.event(&finger(a, y));
        }
        assert_eq!(p.sheet_offset, 0);
        for (a, y) in [(0, 252), (2, 750), (1, 750)] {
            p.event(&finger(a, y));
        }
        assert!(!p.tree && p.full);
    }
    #[test]
    fn detail_menu_and_copy_actions() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinNodePathString","w":360,"h":640}));
        p.event(&json!({"op":"full","w":360,"h":640,"nodes":[[0,0,360,640,-1,"Root",{}],[1,2,80,64,0,"First",{"text":"一","clickable":true}],[90,2,170,64,0,"Second",{"text":"二"}]]}));
        p.button(8);
        p.button(100);
        assert!(p.buttons.iter().any(|(_, id)| *id == 10001));
        p.button(10001);
        assert_eq!(p.selected, Some(1));
        assert!(p.details.open && !p.details.all);
        assert_eq!(p.property(6, false), "是");
        assert_eq!(p.button(56)["value"], "true");
        assert_eq!(p.button(58)["value"], "Rect(1, 2 - 80, 64)");
        assert_eq!(p.button(52)["value"], "Root\nFirst");
        p.button(48);
        assert!(p.details.all);
        p.button(17);
        assert_eq!(p.selected, Some(2));
        assert_eq!(p.relative_node(17, false), None);
        p.button(14);
        assert_eq!(p.selected, Some(0));
        p.button(15);
        assert_eq!(p.selected, Some(1));
        p.button(47);
        assert!(p.details.folded);
        p.button(46);
        p.button(16);
        assert_eq!(p.selected, Some(2));
        p.button(29);
        for (a, y) in [(0, 500), (2, 180), (1, 180)] {
            p.event(&json!({"op":"touch","a":a,"x":240,"y":y}));
        }
        assert!(p.menu_scroll > 0 && p.buttons.iter().any(|(_, id)| *id == 41));
        p.button(41);
        assert_eq!(p.node_filter, 11);
    }
    #[test]
    fn state_filter_and_regex_snapshot() {
        let mut p = Picker::default();
        p.event(&json!({"op":"init","kind":"PinNodePathString","w":1080,"h":1920}));
        p.event(&json!({"op":"full","w":1080,"h":1920,"nodes":[
            [0,0,1080,1920,-1,"Root[0]",{"usable":false}],
            [50,100,600,200,0,"Button[1]",{"text":"按钮123","clickable":true,"enabled":true,"usable":true}],
            [50,100,300,170,0,"Text[2]",{"desc":"按钮45","clickable":false,"enabled":false,"usable":false}]
        ]}));
        assert_eq!(p.hit_node(120, 150), Some(1));
        p.button(8);
        p.event(&json!({"op":"search","text":"^按钮[0-9]+$"}));
        assert!(p.buttons.iter().any(|(_, id)| *id == 101));
        assert!(p.buttons.iter().any(|(_, id)| *id == 102));
        p.button(29);
        p.button(31);
        assert!(p.buttons.iter().any(|(_, id)| *id == 101));
        assert!(!p.buttons.iter().any(|(_, id)| *id == 102));
        assert_eq!(p.button(26)["op"], "export");
        assert_eq!(p.button(27)["op"], "import");
    }
}
