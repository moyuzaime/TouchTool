//! 字符串控件、系统选择结果和条件列表的草稿。取消不修改针脚。
use super::{
    catalog::*,
    graph::*,
    scene::{rect, Scene},
    Runtime,
};

const LABELS: [&str; 14] = [
    "文本",
    "描述",
    "ID",
    "类名",
    "区域",
    "可点击",
    "可长按",
    "可编辑",
    "可用",
    "可见",
    "有焦点",
    "已选中",
    "可勾选",
    "已勾选",
];
#[derive(Default)]
pub(crate) struct Fields {
    pub system: i32,
    pub request: String,
    pub filter: Option<Conditions>,
    pub script: bool,
    pub multi: Option<String>,
    pub output: String,
    token: u64,
}
#[derive(Default)]
pub(crate) struct Conditions {
    rows: Vec<(usize, String)>,
    focus: Option<usize>,
    menu: Option<usize>,
    offset: f32,
    menu_offset: f32,
}
impl Model {
    // MathExpressionAction 按正文出现顺序追加单字母变量，保留仍存在的同名针脚及连接。
    pub(crate) fn expression(&mut self, linked: bool) {
        if CAT.cards[self.def].id != "MATH_EXPRESSION" {
            return;
        }
        let mut keys = Vec::new();
        if !linked {
            for word in self.pins[0]
                .value
                .split(|c: char| !c.is_alphanumeric() && c != '_')
            {
                if word.len() == 1
                    && word.as_bytes()[0].is_ascii_alphabetic()
                    && !keys.iter().any(|k| k == word)
                {
                    keys.push(word.to_owned())
                }
            }
        }
        self.pins
            .retain(|p| p.origin < 2 || keys.contains(&p.title));
        for name in keys {
            if self.pins.iter().any(|p| p.title == name) || self.serial >= 8184 {
                continue;
            }
            let mut p = CAT.cards[index("NUMBER_ADD")].pins[0].clone();
            p.title = name;
            p.origin = 2;
            p.uid = self.serial;
            self.serial += 1;
            self.pins.push(p)
        }
    }
}
impl Graph {
    pub(crate) fn inline_string(&self) -> bool {
        if self.popup < BASE || self.fields.script || self.fields.system != 0 {
            return false;
        }
        let (i, f) = decode(self.popup);
        if f < FIELD || f % 8 != if f >= 65536 { 5 } else { VALUE } {
            return false;
        }
        self.cards
            .get(&i)
            .and_then(|a| a.model.as_ref())
            .and_then(|m| m.pin(f))
            .is_some_and(|p| {
                (matches!(
                    p.class(),
                    "PinString"
                        | "PinSingleLineString"
                        | "PinAutoPinString"
                        | "PinIconExecute"
                        | "PinStringExecute"
                ) || f >= 65536
                    && matches!(p.class(), "PinNodePathTextString" | "PinFileContentString"))
                    && !(p.dynamic && p.title == "针脚名")
            })
    }
    pub(crate) fn write_string(&mut self, text: &str) {
        let (i, f) = decode(self.popup);
        let Some(mut a) = self.cards.get(&i).cloned() else {
            return;
        };
        let Some(m) = a.model.as_mut() else { return };
        let Some(p) = m.pin_mut(f) else { return };
        p.value = if p.class() == "PinSingleLineString" {
            text.replace(['\n', '\r'], "")
        } else {
            text.to_string()
        };
        if p.class() == "PinAutoPinString" {
            m.expression(false)
        }
        self.remove_or_update(vec![(i, Some(a))])
    }
    pub(crate) fn platform_value(&mut self, reply: &str) -> i32 {
        let Ok(v) = serde_json::from_str::<serde_json::Value>(reply) else {
            return 0;
        };
        if self.fields.system == 0
            || v["key"].as_i64() != Some(self.popup as i64)
            || v["command"].as_i64() != Some(self.fields.system as i64)
        {
            return 0;
        }
        if self.fields.system == 35 {
            if v["token"].as_u64() != Some(self.fields.token) {
                return 0;
            }
            self.fields.output = v["result"].as_str().unwrap_or_default().to_owned();
            self.fields.system = 0;
            return 1;
        }
        let (i, f) = decode(self.popup);
        if let Some(value) = v["value"].as_str() {
            self.update(i, |a| {
                if let Some(p) = a.model.as_mut().and_then(|m| m.pin_mut(f)) {
                    p.value = value.to_owned();
                    p.caption = v["label"].as_str().unwrap_or_default().to_owned();
                }
            });
        }
        self.fields = Fields::default();
        self.popup = 0;
        16
    }
}
impl Runtime {
    pub(crate) fn begin_field(&mut self, hit: i32) -> i32 {
        let g = &mut self.demo.graph;
        let (i, f) = decode(hit);
        let Some(p) = g
            .cards
            .get(&i)
            .and_then(|a| a.model.as_ref())
            .and_then(|m| m.pin(f))
        else {
            return 0;
        };
        if f % 8 == VALUE && f < 65536 && p.multi() {
            g.popup = hit;
            g.options_offset = 0.;
            g.fields.multi = Some(String::new());
            self.edit(String::new(), 0, 0, -1, -1);
            return 1;
        }
        let class = p.class();
        let script = g.cards[&i].definition().id == "SCRIPT" && p.origin == 2;
        let value = p.value.clone();
        if (f >= 65536
            && f % 8 == 5
            && (script || matches!(class, "PinFileContentString" | "PinNodePathTextString")))
            || (f < 65536 && f % 8 == VALUE && script)
        {
            g.popup = hit;
            g.fields.script = f < 65536;
            let n = value.encode_utf16().count();
            self.edit(value, n, n, -1, -1);
            return 14;
        }
        if f >= 65536 || f % 8 != VALUE {
            return 0;
        }
        let code = match class {
            "PinNodeFilterList" => {
                let mut rows =
                    serde_json::from_str::<Vec<(usize, String)>>(&value).unwrap_or_default();
                rows.retain(|(kind, _)| *kind < LABELS.len());
                g.fields.filter = Some(Conditions {
                    rows,
                    ..Default::default()
                });
                g.popup = hit;
                return 1;
            }
            "PinRingtoneString" => 32,
            "PinFileContentString" => 33,
            "PinUrlString" => 34,
            _ => return 0,
        };
        g.popup = hit;
        g.fields.system = code;
        g.fields.request =
            serde_json::json!({"key":hit,"command":code,"initial":value}).to_string();
        code
    }
    pub(crate) fn filter_action(&mut self, hit: i32) -> i32 {
        let g = &mut self.demo.graph;
        let Some(d) = g.fields.filter.as_mut() else {
            return 0;
        };
        if let Some(id) = d.focus.take() {
            if let Some((_, value)) = d.rows.get_mut(id) {
                value.clone_from(&self.text)
            }
        }
        if let Some(id) = d.menu.take() {
            if let Some(&(kind, _)) = d.rows.get(id) {
                let ty = (hit - 600) as usize;
                if ty < LABELS.len() && ty != kind {
                    d.rows[id].0 = ty;
                    if ty >= 5 {
                        d.rows[id].1.clear()
                    }
                }
            }
            return 16;
        }
        match hit {
            50 | 55 => return self.back(),
            56 => {
                let (i, f) = decode(g.popup);
                for (_, v) in &mut d.rows {
                    *v = v.trim().to_string()
                }
                let text = serde_json::to_string(&d.rows).unwrap_or_default();
                let caption = condition_title(d.rows.len());
                g.update(i, |a| {
                    if let Some(p) = a.model.as_mut().and_then(|m| m.pin_mut(f)) {
                        p.value = text;
                        p.caption = caption
                    }
                });
                g.fields.filter = None;
                g.popup = 0;
            }
            91 => {
                d.rows.push((0, String::new()));
                d.offset = f32::MAX;
            }
            1000.. => {
                let idx = ((hit - 1000) / 3) as usize;
                if idx >= d.rows.len() {
                    return 0;
                }
                match (hit - 1000) % 3 {
                    0 => {
                        d.menu = Some(idx);
                        d.menu_offset = 0.
                    }
                    1 if d.rows[idx].0 < 5 => {
                        d.focus = Some(idx);
                        let text = d.rows[idx].1.clone();
                        let n = text.encode_utf16().count();
                        self.edit(text, n, n, -1, -1);
                        return 14;
                    }
                    2 => {
                        d.rows.remove(idx);
                    }
                    _ => {}
                }
            }
            _ => {}
        }
        16
    }
}
fn condition_title(n: usize) -> String {
    if n == 0 {
        "无条件".into()
    } else {
        format!("{n} 条条件")
    }
}
impl Conditions {
    pub(crate) fn back(&mut self) -> bool {
        self.menu.take().is_some()
    }
    fn height(&self, h: f32) -> f32 {
        (self.rows.len() as f32 * 64.).min((h * 0.5).min((h - 176.).max(0.)))
    }
    pub(crate) fn scroll(&mut self, dy: f32, h: f32) {
        if self.menu.is_some() {
            self.menu_offset =
                (self.menu_offset + dy).clamp(0., (LABELS.len() as f32 * 44. - h + 24.).max(0.))
        } else {
            let max = (self.rows.len() as f32 * 64. - self.height(h)).max(0.);
            self.offset = (self.offset.min(max) + dy).clamp(0., max)
        }
    }
    pub(crate) fn draw(
        &self,
        s: &mut Scene,
        input: &str,
        [surface, tonal, primary, ink, sub]: [u32; 5],
    ) {
        let (w, h) = (s.graph.w, s.graph.h);
        let width = (w - 32.).min(520.);
        let x = (w - width) / 2.;
        let height = self.height(h);
        let y = ((h - height - 168.) / 2.).max(0.);
        let b = rect(x, y, width, height + 168.);
        s.fill(b, 28., surface);
        s.node(90, b, "条件列表", false);
        s.label(rect(x + 16., y + 12., 110., 36.), 21., ink, "条件列表");
        let area = rect(x + 12., y + 56., width - 24., height);
        let offset = self.offset.min(self.rows.len() as f32 * 64. - height);
        let mut menu_y = 0.;
        let left = (area.w - 56.) * 3. / 7.;
        for (i, (ty, v)) in self.rows.iter().enumerate() {
            let top = area.y + i as f32 * 64. - offset;
            let id = 1000 + i as i32 * 3;
            if let Some(b) = rect(area.x, top, left, 54.).clip(area) {
                s.fill(b, 12., tonal);
                s.label(b, 14., ink, LABELS[*ty]);
                s.node(id, b, "条件类型", false);
                if self.menu == Some(i) {
                    menu_y = top + 54.
                }
            }
            if let Some(b) = rect(area.x + left + 6., top, area.w - left - 52., 54.).clip(area) {
                let value = if self.focus == Some(i) { input } else { v };
                let hint = match ty {
                    0..=3 => "参数（正则）",
                    4 => "左,上,右,下",
                    _ => "（无参数）",
                };
                s.fill(b, 12., tonal);
                s.label(
                    b,
                    13.,
                    if value.is_empty() { sub } else { ink },
                    if value.is_empty() { hint } else { value },
                );
                if *ty < 5 {
                    s.node(id + 1, b, hint, false)
                }
            }
            if let Some(b) = rect(area.x + area.w - 44., top + 5., 44., 44.).clip(area) {
                s.label(b, -20., primary, "delete");
                s.node(id + 2, b, "删除条件", false)
            }
        }
        let bottom = area.y + height;
        s.button(
            91,
            rect(x + 16., bottom, width - 32., 44.),
            "添加条件",
            tonal,
            primary,
            14.,
            false,
        );
        for (i, label) in ["取消", "确定"].iter().enumerate() {
            s.button(
                55 + i as i32,
                rect(x + width - 154. + i as f32 * 72., bottom + 52., 70., 46.),
                label,
                surface,
                primary,
                14.,
                false,
            )
        }
        if let Some(i) = self.menu {
            let m = (LABELS.len() as f32 * 44.).min(h - 24.);
            let top = menu_y.min(h - m - 12.).max(12.);
            s.node(90, s.graph, "收起", false);
            let a = rect(area.x, top, left.max(104.), m);
            s.fill(a, 12., surface);
            for (n, t) in LABELS.iter().enumerate() {
                let selected = self.rows[i].0 == n;
                if let Some(b) =
                    rect(a.x, top + n as f32 * 44. - self.menu_offset, a.w, 44.).clip(a)
                {
                    s.button(
                        600 + n as i32,
                        b,
                        t,
                        if selected { tonal } else { surface },
                        ink,
                        14.,
                        selected,
                    )
                }
            }
        }
    }
}

const SAMPLE: &str = r#"// 读取全局变量「计数」，加一后返回
const n = Number(api.getVariable("计数") || "0");
api.log(`当前值：${n}`);
return String(n + 1);"#;
impl Runtime {
    pub(crate) fn script_action(&mut self, hit: i32) -> i32 {
        match hit {
            50 | 55 => self.back(),
            56 => {
                self.demo.graph.write_string(&self.text);
                self.back()
            }
            92 => {
                // 输入法选区使用 UTF-16 偏移，替换时不能按 UTF-8 字节截断。
                let mut text: Vec<_> = self.text.encode_utf16().collect();
                let [a, b] = self.selection;
                let (start, end) = (a.min(b).min(text.len()), a.max(b).min(text.len()));
                let mut sample = SAMPLE.to_owned();
                if start == end {
                    if start > 0 && text[start - 1] != 10 {
                        sample.insert(0, '\n')
                    }
                    if start < text.len() && text[start] != 10 {
                        sample.push('\n')
                    }
                }
                let caret = start + sample.encode_utf16().count();
                text.splice(start..end, sample.encode_utf16());
                self.edit(String::from_utf16_lossy(&text), caret, caret, -1, -1);
                14
            }
            93 => {
                let g = &mut self.demo.graph;
                if g.fields.system != 0 {
                    return 0;
                }
                static SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
                g.fields.token = SEQ.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                g.fields.system = 35;
                g.fields.request=serde_json::json!({"command":35,"token":g.fields.token,"key":g.popup,"script":self.text,"variables":self.picker_shared.preview_variables()}).to_string();
                g.fields.output.clear();
                35
            }
            3 => 14,
            _ => 0,
        }
    }
}
impl Fields {
    pub(crate) fn draw_script(
        &self,
        s: &mut Scene,
        input: &str,
        [surface, tonal, primary, ink, sub]: [u32; 5],
    ) {
        let (w, h) = (s.graph.w, s.graph.h);
        s.nodes.clear();
        s.fill(s.graph, 0., surface);
        s.button(
            55,
            rect(4., 4., 48., 48.),
            "×",
            surface,
            primary,
            22.,
            false,
        );
        s.label(rect(50., 4., 100., 48.), 19., ink, "编辑脚本");
        s.button(
            56,
            rect(w - 78., 6., 72., 44.),
            "保存",
            tonal,
            primary,
            14.,
            false,
        );
        s.button(
            92,
            rect(12., 58., 104., 40.),
            "插入示例",
            tonal,
            primary,
            14.,
            false,
        );
        s.button(
            93,
            rect(122., 58., 106., 40.),
            if self.system == 35 {
                "运行中…"
            } else {
                "试运行"
            },
            tonal,
            primary,
            14.,
            false,
        );
        let result = if self.output.is_empty() {
            0.
        } else {
            (h * 0.27).min(156.)
        };
        let editor = rect(12., 108., w - 24., (h - 120. - result).max(24.));
        s.fill(editor, 14., tonal);
        s.node(3, editor, "编辑脚本", false);
        let text = if input.is_empty() {
            "Rhino 沙箱 · ES6 · 用 return 返回结果"
        } else {
            input
        };
        for (area, text, c) in [
            (editor, text, if input.is_empty() { sub } else { ink }),
            (
                rect(12., h - result, w - 24., result),
                self.output.as_str(),
                ink,
            ),
        ] {
            let mut y = area.y + 6.;
            for line in text.lines() {
                let chars = line.chars().collect::<Vec<_>>();
                if chars.is_empty() {
                    y += 20.;
                }
                for row in chars.chunks(((area.w - 14.) / 10.).max(1.) as usize) {
                    if y + 20. > area.y + area.h {
                        break;
                    }
                    let t: String = row.iter().collect();
                    s.label(
                        rect(
                            area.x + 8.,
                            y,
                            (text_width(&t) * 1.2).min(area.w - 16.),
                            20.,
                        ),
                        14.,
                        c,
                        &t,
                    );
                    y += 20.;
                }
            }
        }
    }
}

impl Pin {
    // 搜索仅过滤视图，原选项下标和隐藏的选中项都保留。
    pub(crate) fn matching_options(&self, q: &str) -> Vec<usize> {
        let query = q.trim().to_lowercase();
        // 对齐 AppUtil.isStringContains，无效表达式按普通文本匹配。
        if query.is_empty() {
            return (0..self.options.len()).collect();
        }
        let pattern = regex::RegexBuilder::new(&query)
            .size_limit(1 << 20)
            .build()
            .ok();
        let matches = |value: &String| {
            let lower = value.to_lowercase();
            pattern
                .as_ref()
                .map_or_else(|| lower.contains(&query), |re| re.is_match(&lower))
        };
        self.options
            .iter()
            .enumerate()
            .filter_map(|(i, label)| {
                (matches(label)
                    || self.descriptions.get(i).is_some_and(matches)
                    || self.keys.get(i).is_some_and(matches))
                .then_some(i)
            })
            .collect()
    }
}
impl Graph {
    pub(crate) fn draw_multi(
        &self,
        s: &mut Scene,
        b: crate::scene::Rect,
        [surface, tonal, primary, ink, sub]: [u32; 5],
    ) -> bool {
        let Some(query) = self.fields.multi.as_deref() else {
            return false;
        };
        let (id, f) = decode(self.popup);
        let Some(p) = self
            .cards
            .get(&id)
            .and_then(|a| a.model.as_ref())
            .and_then(|m| m.pin(f))
        else {
            return false;
        };
        let indices = p.matching_options(query);
        let w = (p.options.iter().map(|v| text_width(v)).fold(0., f32::max) + 72.)
            .clamp(200., 224.)
            .min(s.graph.w);
        let height = (64. + 44. * (indices.len().clamp(1, 5) as f32)).min(s.graph.h);
        let x = b.x.clamp(0., (s.graph.w - w).max(0.));
        let below = b.y + b.h + 4.;
        let y = (if below + height <= s.graph.h {
            below
        } else {
            b.y - height - 4.
        })
        .clamp(0., (s.graph.h - height).max(0.));
        let bg = rect(x, y, w, height);
        s.fill(bg, 18., surface);
        s.node(90, bg, "搜索选项", false);
        let input = rect(
            x + 8.,
            y + 8.,
            w - if p.value.is_empty() { 16. } else { 66. },
            40.,
        );
        s.fill(input, 16., tonal);
        s.label(
            input,
            14.,
            if query.is_empty() { sub } else { ink },
            if query.is_empty() {
                "搜索选项"
            } else {
                query
            },
        );
        s.node(3, input, "搜索选项", false);
        if !p.value.is_empty() {
            s.button(
                94,
                rect(x + w - 54., y + 8., 46., 40.),
                "清空",
                surface,
                primary,
                14.,
                false,
            )
        }
        let area = rect(x + 8., y + 56., w - 16., height - 64.);
        if indices.is_empty() {
            s.label(area, 14., sub, "无匹配选项")
        }
        for (j, index) in indices.into_iter().enumerate() {
            let v = rect(
                area.x,
                area.y + j as f32 * 44. - self.options_offset,
                area.w,
                44.,
            );
            if let Some(row) = v.clip(area) {
                let text = &p.options[index];
                let on = p.value.lines().any(|selected| selected == text);
                s.fill(row, 12., if on { tonal } else { surface });
                if row.h >= 18. {
                    s.label(
                        rect(row.x + 6., row.y, 22., row.h),
                        19.,
                        primary,
                        if on { "☑" } else { "☐" },
                    );
                    s.label(rect(row.x + 30., row.y, row.w - 34., row.h), 14., ink, text);
                }
                s.node(600 + index as i32, row, text, on)
            }
        }
        true
    }
}
