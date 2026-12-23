//! 蓝图特殊卡片。保留各自的操作栏、参数行和区域备注布局。
use super::*;
#[path = "collection.rs"]
mod collection;
use collection::{KEY, VAL};
const ADD_PARAM: i32 = 21;
const ADD_EXEC: i32 = 22;
const GAMEPAD: i32 = 23;
const TASK_SETTINGS: i32 = 24;
const RESIZE: i32 = 25;

impl Card<'_> {
    // 同一操作在不同卡片上的排列遵循各自的 XML。
    pub(super) fn card_buttons(&mut self, a: &Action, g: &Graph, y: f32) {
        let w = self.b.w / self.z;
        let kind = a.definition().layout.as_str();
        let copy_first = matches!(kind, "DynamicPinsActionCard" | "CustomActionCard");
        let no_copy = kind == "DynamicParamsActionCard" || a.definition().id == "CUSTOM_START";
        match kind {
            "CreateListActionCard" => self.collection_buttons(a.model.as_ref().unwrap(), y),
            "CustomActionCard" => {
                self.button(ADD_PARAM, 0., y, "add", "添加针脚", false);
                self.button(ADD_EXEC, 36., y, "icon_graph_2", "添加执行针脚", false);
            }
            "DynamicParamsActionCard" => {
                self.button(ADD_PARAM, w - 108., y, "add", "添加针脚", false)
            }
            "InputConfigActionCard" => {
                self.button(ADD_PARAM, w - 144., y, "add", "添加针脚", false)
            }
            "ExecuteCustomActionCard" => self.button(
                TASK_SETTINGS,
                w - 144.,
                y,
                "icon_settings",
                "编辑任务",
                false,
            ),
            _ => {}
        }
        self.button(
            LOCK,
            w - if copy_first || no_copy { 72. } else { 108. },
            y,
            if a.locked { "lock" } else { "lock_open" },
            if a.locked {
                "解锁卡片"
            } else {
                "锁定卡片"
            },
            a.locked,
        );
        if !no_copy {
            self.button(
                COPY,
                w - if copy_first { 108. } else { 72. },
                y,
                "content_copy",
                "复制卡片",
                false,
            )
        }
        let armed = g.armed(self.id);
        self.button(
            DELETE,
            w - 36.,
            y,
            "delete",
            if armed {
                "确认删除"
            } else {
                "删除卡片"
            },
            armed,
        )
    }
    // 手柄摘要位于标题和操作栏之间，空配置使用错误色。
    pub(super) fn extra_header(&mut self, a: &Action, y: f32) -> f32 {
        if a.definition().id != "GAMEPAD_START" {
            return 0.;
        }
        let w = self.b.w / self.z;
        let m = a.model.as_ref().unwrap();
        let summary = crate::gamepad::summary(m);
        let empty = summary.is_none();
        let summary = summary.as_deref().unwrap_or("请选择按键");
        self.label(
            self.area(
                8.,
                y,
                (w - 125.).min(summary.chars().count() as f32 * 14. + 4.),
                48.,
            ),
            14.,
            if empty {
                if self.s.dark {
                    0xffb4ab
                } else {
                    0xba1a1a
                }
            } else {
                self.text
            },
            summary,
        );
        let button = self.area(w - 112.5, y, 104.5, 48.);
        self.fill(button, 24., if self.s.dark { 0x49454f } else { 0xd9d9d9 });
        self.label(button, 14., self.fg, "配置手柄");
        self.hit(GAMEPAD, button, "配置手柄", false);
        48.
    }
    // 区域备注无标题、眼睛按钮或位置行，正文在原卡片上编辑。
    pub(super) fn show_text(&mut self, a: &Action, g: &Graph) {
        let w = self.b.w / self.z;
        let h = self.b.h / self.z;
        let line = if g.selected.contains(&self.id) {
            self.fg
        } else if self.s.dark {
            0x454545
        } else {
            0xcfcfcf
        };
        self.outline(
            self.b,
            16.,
            line,
            if self.s.dark { 0x1d1c20 } else { 0xfcfcfc },
        );
        icon(
            self.s,
            self.area(w / 2. - 32., 4., 64., 64.),
            if self.s.dark { 0x37353c } else { 0xeaeaea },
            "icon_edit",
        );
        self.card_buttons(a, g, 0.);
        let body = self.area(
            1.,
            41.,
            w - 2.,
            (h - 57.).min((a.note.lines().count().max(1) as f32 * 24. + 32.).max(56.)),
        );
        self.fill(body, 0., self.fg);
        self.label(body, 16., self.bg, &a.note);
        self.hit(NOTE, body, "编辑区域备注", false);
        let handle = self.area(w - 32., h - 32., 36., 36.);
        icon(self.s, handle, line, "icon_line_curve");
        self.hit(RESIZE, handle, "调整备注大小", false)
    }
}
// 自定义参数整行可拖动，标题、显隐、类型、移除和槽位分别命中。
impl Card<'_> {
    pub(super) fn special_pin(&mut self, m: &Model, p: &Pin, r: Rect, g: &Graph) -> bool {
        if !matches!(
            CAT.cards[m.def].layout.as_str(),
            "CustomActionCard" | "DynamicParamsActionCard" | "InputConfigActionCard"
        ) || !p.dynamic
        {
            return false;
        }
        let config = CAT.cards[m.def].id == "INPUT_CONFIG";
        let get = |part| field(p.uid, part);
        self.hit(get(DRAG), self.area(r.x, r.y, r.w, r.h), "拖动排序", false);
        let controls_y = if p.vertical && !p.out { r.y + 60. } else { r.y };
        let x = if p.vertical {
            r.x
        } else if p.out {
            r.x + r.w - 158.
        } else {
            r.x + 122.
        };
        if !config {
            self.button(
                get(6),
                x,
                controls_y,
                if p.hidden {
                    "visibility_off"
                } else {
                    "visibility"
                },
                "隐藏针脚",
                p.hidden,
            );
        }
        let rm = if p.vertical {
            x + 36.
        } else if p.out {
            r.x
        } else {
            r.x + r.w - 72.
        };
        self.outline(
            self.area(rm + 1., controls_y + 1., 34., 34.),
            17.,
            self.text,
            self.bg,
        );
        self.button(get(MINUS), rm, controls_y, "icon_remove", "移除针脚", false);
        icon(
            self.s,
            self.area(rm + 42., controls_y + 6., 24., 24.),
            self.fg,
            "icon_drag_pan",
        );
        let linked = g.cards[&self.id].linked.contains(&p.uid);
        let (sx, sy) = if p.vertical {
            (r.x + 24., r.y + if p.out { 84. } else { 12. })
        } else {
            (if p.out { r.x + r.w - 9. } else { r.x + 9. }, r.y + 18.)
        };
        let color = if p.vertical { self.fg } else { p.color };
        if p.vertical {
            let y = sy - 12.;
            for n in 0..18 {
                let cut = (n - 9).max(0) as f32;
                self.fill(
                    self.area(sx - 9. + cut, y + n as f32, 18. - cut * 2., 1.05),
                    0.,
                    color,
                );
                if !linked && n > 0 && n < 17 {
                    self.fill(
                        self.area(sx - 8. + cut, y + n as f32, 16. - cut * 2., 1.05),
                        0.,
                        self.bg,
                    )
                }
            }
        } else {
            self.outline(
                self.area(sx - 9., sy - 9., 18., 18.),
                9.,
                color,
                if linked { color } else { self.bg },
            );
            let map = p.class() == "PinMap";
            let sx = if p.out { r.x + 72. } else { r.x + 158. };
            let tx = if p.out {
                sx + if map { 76. } else { 0. }
            } else {
                sx + 76.
            };
            let symbol = match p.class() {
                "PinList" => "icon_data_array",
                "PinMap" => "icon_map",
                _ => "icon_variables",
            };
            if config {
                // 输入配置仅开放单值。标题编辑框及默认值是两个独立命中区。
                if !linked {
                    self.pin_control(p, rect(r.x + 122., r.y, r.w - 270., 36.), false);
                }
            } else {
                self.button(get(7), tx, r.y, symbol, "单独、列表或字典", false);
            }
            for n in 0..=usize::from(map) {
                let class = p.keys.get(n).map_or(p.class(), String::as_str);
                let name = TYPES.iter().find(|v| v.0 == class).map_or("文本", |v| v.1);
                let bx = if config {
                    r.x + r.w - 148.
                } else if p.out == (n == 0) {
                    tx + 36.
                } else {
                    tx - 76.
                };
                let typebox = self.area(bx + 1., r.y + 3., 74., 30.);
                self.outline(typebox, 15., self.text, self.bg);
                self.label(typebox, 12., self.fg, &format!("{name}⌄"));
                self.hit(component(p.uid, 6 + n), typebox, "针脚类型", false);
            }
        }
        self.hit(
            get(SLOT),
            self.area(sx - 12., sy - 12., 24., 24.),
            "针脚连线",
            linked,
        );
        if config || p.out || !linked {
            let (tx, ty) = if p.vertical {
                (r.x + 6., r.y + if p.out { 42. } else { 30. })
            } else {
                (if p.out { r.x + r.w - 122. } else { r.x + 26. }, r.y + 3.)
            };
            let title = self.area(tx, ty, 96., 30.);
            self.outline(title, 15., self.text, self.bg);
            let name = if config {
                p.title.as_str()
            } else {
                p.value.as_str()
            };
            self.label(
                title,
                12.,
                self.text,
                if name.is_empty() { "针脚名" } else { name },
            );
            self.hit(get(if config { 6 } else { VALUE }), title, "针脚名", false)
        }
        true
    }
}
const TYPES: &[(&str, &str)] = &[
    ("PinString", "文本"),
    ("PinRingtoneString", "铃声"),
    ("PinFileContentString", "文件内容"),
    ("PinSingleLineString", "单行文本"),
    ("PinNodePathString", "控件身份"),
    ("PinNodePathTextString", "控件路径"),
    ("PinSingleSelect", "单选"),
    ("PinDouble", "数值"),
    ("PinDate", "日期"),
    ("PinTime", "时间"),
    ("PinBoolean", "条件"),
    ("PinValueArea", "数值区域"),
    ("PinPoint", "位置"),
    ("PinArea", "区域"),
    ("PinTouchPath", "手势"),
    ("PinNode", "控件"),
    ("PinImage", "图片"),
    ("PinColor", "颜色"),
    ("PinApplication", "应用或界面"),
    ("PinApplications", "应用列表"),
];
fn allowed(config: bool, class: &str) -> bool {
    !config
        || !matches!(
            class,
            "PinApplication"
                | "PinApplications"
                | "PinNode"
                | "PinDate"
                | "PinTime"
                | "PinRingtoneString"
                | "PinFileContentString"
                | "PinSingleLineString"
        )
}
fn type_menu(f: i32) -> bool {
    (FIELD..65536).contains(&f) && f % 8 == 7 || f >= 65536 && f % 8 >= 6
}
impl Model {
    // 配置输入与同组输出必须同步排序，保留两端各自的连线身份。
    pub(crate) fn sync_config_order(&mut self) {
        if CAT.cards[self.def].id != "INPUT_CONFIG" {
            return;
        }
        let mut outputs: std::collections::HashMap<_, _> = self
            .pins
            .iter()
            .filter(|p| p.out && p.bundle != 0)
            .map(|p| (p.bundle, p.clone()))
            .collect();
        let order: Vec<_> = self
            .pins
            .iter()
            .filter(|p| p.dynamic && !p.out)
            .map(|p| p.bundle)
            .collect();
        if order.len() != outputs.len() || order.iter().any(|k| !outputs.contains_key(k)) {
            return;
        }
        for (p, b) in self
            .pins
            .iter_mut()
            .filter(|p| p.out && p.bundle != 0)
            .zip(order)
        {
            if let Some(out) = outputs.remove(&b) {
                *p = out
            }
        }
    }
    fn append_param(&mut self, exec: bool) {
        let d = &CAT.cards[self.def];
        let config = d.id == "INPUT_CONFIG";
        if self.serial > 8182
            || !matches!(
                d.layout.as_str(),
                "CustomActionCard" | "DynamicParamsActionCard" | "InputConfigActionCard"
            )
            || exec && d.layout != "CustomActionCard"
        {
            return;
        }
        let out = !config && d.id != "CUSTOM_END";
        let mut p = if exec {
            d.pins.iter().find(|p| p.vertical).unwrap().clone()
        } else {
            Pin {
                kind: "PinString/STRING/NORMAL".into(),
                visible: true,
                link: true,
                out,
                dynamic: true,
                color: 10693281,
                frame: vec![0., 0., 684., 72.],
                ..Default::default()
            }
        };
        p.bundle = self.serial + 1;
        p.uid = self.serial;
        p.origin = usize::MAX;
        if config {
            p.title.clear();
            p.frame[2] = (270. + p.widget_width()) * 2.;
        } else {
            p.title = "针脚名".into();
        }
        self.serial += 1;
        self.pins.push(p.clone());
        if config {
            p.uid = self.serial;
            self.serial += 1;
            p.out = true;
            p.dynamic = false;
            p.frame = vec![0., 0., 120., 72.];
            self.pins.push(p);
        }
    }
}
// 预览与松手共用同一整格尺寸，拖动前不覆盖卡片模型。
pub(super) fn memo_size(a: &Action, dx: f32, dy: f32) -> [f32; 2] {
    let [w, h] = a.size(false);
    let snap = |x: f32| (x / CELL).round().max(10.) * CELL;
    [snap(w + dx), snap(h + dy)]
}
impl Graph {
    // 仅松手时入历史，尺寸以当前倍率还原到内容网格。
    pub(crate) fn special_resize(&mut self, hit: i32, dx: f32, dy: f32) {
        let (i, f) = decode(hit);
        if f != RESIZE {
            return;
        }
        self.update(i, |a| {
            if a.definition().id != "SHOW_TEXT" {
                return;
            }
            a.model.as_mut().unwrap().text_size = Some(memo_size(a, dx, dy))
        })
    }
    // 输入配置隐藏了显隐按钮，该位置的命中编号用于参数名称。
    pub(crate) fn config_title(&self, hit: i32) -> Option<&str> {
        if hit < BASE {
            return None;
        }
        let (i, f) = decode(hit);
        if !(FIELD..65536).contains(&f) || f % 8 != 6 {
            return None;
        }
        let a = self.cards.get(&i)?;
        if a.definition().id != "INPUT_CONFIG" {
            return None;
        }
        let p = a.model.as_ref()?.pin(f)?;
        p.dynamic.then_some(p.title.as_str())
    }
    pub(crate) fn special_click(&mut self, hit: i32) -> i32 {
        let (i, f) = decode(hit);
        let Some(m) = self.cards.get(&i).and_then(|a| a.model.as_ref()) else {
            return 0;
        };
        match f {
            FIELD..=65535 if f % 8 >= 6 && CAT.cards[m.def].id == "INPUT_CONFIG" => return 0,
            ADD_PARAM | ADD_EXEC => {
                self.update(i, |a| a.model.as_mut().unwrap().append_param(f == ADD_EXEC))
            }
            GAMEPAD if CAT.cards[m.def].id == "GAMEPAD_START" => {
                self.gamepad = Some(crate::gamepad::Dialog::new(m));
                self.popup = hit;
                self.options_offset = 0.
            }
            FIELD..=65535 if f % 8 == 6 => self.update(i, |a| {
                if let Some(pin) = a.model.as_mut().unwrap().pin_mut(f) {
                    pin.hidden = !pin.hidden
                }
            }),
            FIELD..=65535 if f % 8 == 7 => {
                self.popup = hit;
                self.options_offset = 0.
            }
            _ => return 0,
        }
        1
    }
    // 返回键和点击卡片外部都结束同一次行内编辑。
    pub(crate) fn inline_target(&self) -> bool {
        if self.config_title(self.popup).is_some() || self.inline_string() {
            return true;
        }
        if self.number_input() != 14 {
            return true;
        }
        if self.popup < BASE {
            return false;
        }
        let (i, f) = decode(self.popup);
        self.cards.get(&i).is_some_and(|a| match f {
            NOTE => a.definition().id == "SHOW_TEXT",
            FIELD..=65535 if f % 8 == VALUE => {
                a.model.as_ref().and_then(|m| m.pin(f)).is_some_and(|p| {
                    p.dynamic
                        && matches!(
                            a.definition().layout.as_str(),
                            "CustomActionCard" | "DynamicParamsActionCard"
                        )
                })
            }
            _ => false,
        })
    }
    pub(crate) fn commit_inline(&mut self, text: &str) {
        if self.inline_string() {
            self.write_string(text);
            return;
        }
        if self.number_input() != 14 {
            self.commit_number(text);
            return;
        }
        if !self.inline_target() {
            return;
        }
        let (i, f) = decode(self.popup);
        self.update(i, |a| {
            if f == NOTE {
                a.note = text.into()
            } else if let Some(m) = a.model.as_mut() {
                if let Some(bundle) = m.pin(f).map(|p| p.bundle) {
                    for p in m.pins.iter_mut().filter(|p| p.bundle == bundle) {
                        if p.dynamic && f % 8 != 6 {
                            p.value = text.into()
                        } else {
                            p.title = text.into()
                        }
                    }
                }
            }
        })
    }
    // 配置面板在保存前使用独立副本，取消不会修改卡片或产生历史。
    pub(crate) fn special_dialog(&mut self, hit: i32) -> Option<i32> {
        if self.popup == 0 && hit >= BASE {
            let (i, f) = decode(hit);
            if matches!(f, KEY | VAL)
                && self
                    .cards
                    .get(&i)
                    .is_some_and(|a| a.definition().layout == "CreateListActionCard")
            {
                self.popup = hit;
                self.options_offset = 0.;
                return Some(1);
            }
            if f >= 65536
                && f % 8 >= 6
                && self.cards.get(&i).is_some_and(|a| {
                    matches!(
                        a.definition().layout.as_str(),
                        "InputConfigActionCard" | "CustomActionCard" | "DynamicParamsActionCard"
                    )
                })
            {
                self.popup = hit;
                self.options_offset = 0.;
                return Some(1);
            }
        }
        if self.popup < BASE {
            return None;
        }
        let (i, f) = decode(self.popup);
        if matches!(f, KEY | VAL) {
            let &(class, _) = TYPES.get((hit - 4000) as usize)?;
            self.select_element(i, (f - KEY) as usize, class);
            self.popup = 0;
            self.options_offset = 0.;
            return Some(1);
        }
        if type_menu(f) {
            let p = self.cards.get(&i)?.model.as_ref()?.pin(f)?;
            let config = self.cards[&i].definition().id == "INPUT_CONFIG";
            if config && (f < 65536 || f % 8 != 6) {
                return None;
            }
            let mut keys = p.keys.clone();
            keys.resize(2, "PinString".into());
            let class = if f < 65536 {
                match hit {
                    4050 => keys[0].as_str(),
                    4051 => "PinList",
                    4052 => "PinMap",
                    _ => return None,
                }
            } else {
                let &(class, _) = TYPES.get((hit - 4000) as usize)?;
                if !allowed(config, class) {
                    return None;
                }
                keys[(f % 8 - 6) as usize] = class.into();
                if matches!(p.class(), "PinList" | "PinMap") {
                    p.class()
                } else {
                    class
                }
            };
            let proto = CAT
                .cards
                .iter()
                .flat_map(|d| &d.pins)
                .find(|p| p.class() == class)?;
            self.update(i, |a| {
                let m = a.model.as_mut().unwrap();
                if let Some(bundle) = m.pin(f).map(|p| p.bundle) {
                    for pin in m.pins.iter_mut().filter(|p| p.bundle == bundle) {
                        pin.kind = proto.kind.clone();
                        pin.color = proto.color;
                        pin.keys.clone_from(&keys);
                        if config {
                            pin.value = match proto.class() {
                                "PinBoolean" => "false",
                                "PinDouble" => "0",
                                "PinPoint" => "(0,0)",
                                "PinArea" => "(0,0,0,0)",
                                "PinValueArea" => "0,0",
                                _ => "",
                            }
                            .into();
                            pin.caption.clear();
                            pin.icon.clear();
                            pin.options.clear();
                            pin.range_lock = None;
                            if pin.dynamic {
                                pin.frame[2] = (270. + pin.widget_width()) * 2.
                            }
                        } else if pin.dynamic {
                            pin.frame[2] = if proto.class() == "PinMap" {
                                836.
                            } else {
                                684.
                            }
                        }
                    }
                }
            });
            self.popup = 0;
            return Some(1);
        }
        if f != GAMEPAD {
            return None;
        }
        self.pad_click(i, hit)
    }
}
impl Graph {
    // 仅滚动锚点菜单；以实际可见的行高计算横竖屏下的滚动上限。
    pub(crate) fn scroll_types(&mut self, scene: &Scene, delta: f32) -> bool {
        let (i, f) = decode(self.popup);
        if !(type_menu(f) || matches!(f, KEY | VAL)) {
            return false;
        }
        let short = (FIELD..65536).contains(&f);
        let config = self
            .cards
            .get(&i)
            .is_some_and(|a| a.definition().id == "INPUT_CONFIG");
        let count = if short {
            3
        } else {
            TYPES.iter().filter(|v| allowed(config, v.0)).count()
        };
        let visible: f32 = scene
            .nodes
            .iter()
            .filter(|n| (4000..=4052).contains(&n.id))
            .map(|n| n.bounds.h)
            .sum();
        if visible == 0. {
            return false;
        }
        self.options_offset =
            (self.options_offset + delta).clamp(0., (count as f32 * 48. - visible).max(0.));
        true
    }
    pub(super) fn draw_special_dialog(
        &self,
        s: &mut Scene,
        anchor: Rect,
        [surface, tonal, primary, on, ink]: [u32; 5],
    ) -> bool {
        let (_, f) = decode(self.popup);
        let w = s.graph.w;
        let h = s.graph.h;
        if type_menu(f) || matches!(f, KEY | VAL) {
            let config = self.cards[&decode(self.popup).0].definition().id == "INPUT_CONFIG";
            let names: Vec<_> = if (FIELD..65536).contains(&f) {
                vec![(4050, "单独"), (4051, "列表"), (4052, "字典")]
            } else {
                TYPES
                    .iter()
                    .enumerate()
                    .filter(|(_, v)| allowed(config, v.0))
                    .map(|(n, v)| (4000 + n as i32, v.1))
                    .collect()
            };
            let model = self.cards[&decode(self.popup).0].model.as_ref().unwrap();
            let selected = if matches!(f, KEY | VAL) {
                model.element_kind((f - KEY) as usize)
            } else if let Some(p) = model.pin(f) {
                if f < 65536 {
                    p.class()
                } else {
                    p.keys
                        .get((f % 8 - 6) as usize)
                        .map_or(p.class(), String::as_str)
                }
            } else {
                ""
            };
            // ChoiceMenu 保持单列，优先放在锚点下方，放不下时使用较大一侧。
            let width = anchor.w.clamp(180., 320.).min(w);
            let x = anchor.x.clamp(0., w - width);
            let above = anchor.y.clamp(0., h);
            let below = (h - anchor.y - anchor.h).clamp(0., h);
            let content = names.len() as f32 * 48.;
            let height = (content + 16.).min(above.max(below));
            let y = if below >= height {
                h - below
            } else {
                above - height
            };
            s.fill(rect(x, y, width, height), 12., surface);
            let clip = rect(x + 8., y + 8., width - 16., height - 16.);
            let offset = self.options_offset.min((content - clip.h).max(0.));
            for (n, &(id, name)) in names.iter().enumerate() {
                let b = rect(clip.x, clip.y + n as f32 * 48. - offset, clip.w, 48.);
                let Some(area) = b.clip(clip) else { continue };
                let checked = match id {
                    4050 => !matches!(selected, "PinList" | "PinMap"),
                    4051 => selected == "PinList",
                    4052 => selected == "PinMap",
                    _ => TYPES[(id - 4000) as usize].0 == selected,
                };
                if checked {
                    s.fill(area, 8., tonal)
                }
                if area.h >= 18. {
                    s.label(
                        rect(
                            area.x + 16.,
                            area.y,
                            (name.chars().count() as f32 * 14. + 4.).min(area.w - 24.),
                            area.h,
                        ),
                        14.,
                        if checked { primary } else { ink },
                        name,
                    )
                }
                s.node(id, area, name, checked)
            }
            return true;
        }
        if f != GAMEPAD {
            return false;
        }
        if let Some(d) = &self.gamepad {
            d.draw(s, [surface, tonal, primary, on, ink]);
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn editor(id: &str) -> Graph {
        let mut g = Graph::default();
        g.add(Action::from_def(index(id)));
        g
    }
    #[test]
    fn memo_resize_preview_cancel_commit() {
        use crate::{Runtime, ABI};
        let mut r = Runtime::default();
        let id = r.attach(ABI, 0, 0);
        let view = |r: &mut Runtime| {
            let s = r.layout(id, 412., 850., 1., false, 0).unwrap();
            s.nodes
                .iter()
                .find(|n| n.id == key(0, RESIZE))
                .map(|n| n.bounds)
        };
        view(&mut r);
        r.activate(id, 2000);
        r.demo.graph = editor("SHOW_TEXT");
        let handle = view(&mut r).unwrap();
        let x = handle.x + handle.w * 0.5;
        let y = handle.y + handle.h * 0.5;
        for action in [3, 1] {
            r.pointer(id, 0, x, y, 0.);
            r.pointer(id, 2, x + 54., y + 36., 0.);
            let preview = view(&mut r).unwrap();
            assert!(preview.x > handle.x && preview.y > handle.y);
            assert_eq!(r.demo.graph.cards[&0].size(false), [108., 113.]);
            r.pointer(id, action, x + 54., y + 36., 0.);
            let end = view(&mut r).unwrap();
            assert_eq!(end.x, if action == 3 { handle.x } else { preview.x });
            assert_eq!(end.y, if action == 3 { handle.y } else { preview.y });
        }
    }
    #[test]
    fn memo_edit_resize_history() {
        let mut g = editor("SHOW_TEXT");
        g.popup = key(0, NOTE);
        g.commit_inline("区域一");
        g.popup = 0;
        assert_eq!(g.cards[&0].note, "区域一");
        assert_eq!(memo_size(&g.cards[&0], 61., -100.), [168., 120.]);
        assert_eq!(g.cards[&0].size(false), [108., 113.]);
        g.special_resize(key(0, RESIZE), 61., -100.);
        assert_eq!(g.cards[&0].size(false), [168., 120.]);
        g.history(false);
        assert_eq!(g.cards[&0].size(false), [108., 113.]);
        g.history(false);
        assert!(g.cards[&0].note.is_empty());
    }
    #[test]
    fn config_row_hit_targets_do_not_overlap() {
        use crate::{Runtime, ABI};
        let mut r = Runtime::default();
        let window = r.attach(ABI, 0, 0);
        r.layout(window, 412., 850., 1., false, 0);
        r.activate(window, 2000);
        r.demo.graph = editor("INPUT_CONFIG");
        r.layout(window, 412., 850., 1., false, 0);
        assert_eq!(r.activate(window, key(0, ADD_PARAM)), 1);
        let uid = CAT.cards[index("INPUT_CONFIG")].pins.len() as i32;
        let name = key(0, field(uid, 6));
        let value = key(0, field(uid, VALUE));
        let kind = key(0, component(uid, 6));
        for (w, h, dark) in [(412., 850., false), (850., 412., true)] {
            let scene = r.layout(window, w, h, 1., dark, 0).unwrap();
            let row = |id| scene.nodes.iter().find(|n| n.id == id).map(|n| n.bounds);
            assert!(row(key(0, field(uid, 7))).is_none());
            let [a, b, c] = [name, value, kind].map(|id| row(id).unwrap());
            assert!(a.clip(b).is_none() && b.clip(c).is_none());
        }
        assert_eq!(r.activate(window, name), 14);
        assert_eq!(r.demo.graph.config_title(name), Some(""));
    }
    #[test]
    fn config_pair_name_type_reorder_remove() {
        let mut g = editor("INPUT_CONFIG");
        for _ in 0..2 {
            g.special_click(key(0, ADD_PARAM));
        }
        let n = CAT.cards[index("INPUT_CONFIG")].pins.len();
        let id = n as i32;
        g.popup = key(0, field(id, 6));
        g.commit_inline("目标");
        g.popup = 0;
        assert_eq!(g.special_click(key(0, field(id, 7))), 0);
        g.popup = key(0, field(id, VALUE));
        g.commit_inline("默认值");
        assert_eq!(g.cards[&0].model.as_ref().unwrap().pins[n].value, "默认值");
        g.popup = 0;
        assert_eq!(g.special_dialog(key(0, component(id, 6))), Some(1));
        assert_eq!(g.special_dialog(4018), None);
        assert_eq!(g.special_dialog(4010), Some(1));
        let m = g.cards.get_mut(&0).unwrap().model.as_mut().unwrap();
        assert_eq!(m.pins[n + 1].title, "目标");
        assert_eq!(m.pins[n + 1].class(), "PinBoolean");
        assert_eq!(m.pins[n].value, "false");
        m.reorder(field(id, DRAG), field(id + 2, DRAG));
        assert_eq!(m.pins[n + 3].title, "目标");
        assert_eq!(m.pins[n + 2].bundle, m.pins[n + 3].bundle);
        m.remove(field(id, MINUS));
        assert_eq!(m.pins.len(), n + 2);
        assert_eq!(m.pins[n].uid, id + 2);
        assert_eq!(m.pins[n + 1].uid, id + 3);
    }
    #[test]
    fn custom_and_dynamic_param_directions() {
        for id in [
            "CUSTOM_START",
            "CUSTOM_END",
            "RECEIVED_SHARE_START",
            "OUT_CALL_START",
        ] {
            let mut g = editor(id);
            g.special_click(key(0, ADD_PARAM));
            g.special_click(key(0, ADD_EXEC));
            let m = g.cards[&0].model.as_ref().unwrap();
            let custom = id.starts_with("CUSTOM_");
            assert_eq!(
                m.pins.len(),
                CAT.cards[index(id)].pins.len() + 1 + usize::from(custom)
            );
            for p in m.pins.iter().filter(|p| p.dynamic) {
                assert_eq!(p.out, id != "CUSTOM_END")
            }
            assert_eq!(m.pins.last().unwrap().vertical, custom)
        }
    }
    #[test]
    fn gamepad_cancel_save_and_undo() {
        let mut g = editor("GAMEPAD_START");
        for close in [55, 4129] {
            g.special_click(key(0, GAMEPAD));
            g.special_dialog(4101);
            g.special_dialog(4126);
            g.special_dialog(close);
            assert_eq!(
                g.cards[&0].model.as_ref().unwrap().pins[5].value.is_empty(),
                close == 55
            );
        }
        g.history(false);
        assert!(g.cards[&0].model.as_ref().unwrap().pins[5].value.is_empty());
    }
}
