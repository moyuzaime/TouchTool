//! 外部调用快捷方式和选择卡共用原版图标选择页，图标与针脚文字分别入历史。
use crate::{
    catalog::{matches, FIELD, VALUE},
    graph::{decode, BASE},
    scene::{rect, Scene},
    Runtime,
};
use serde::Deserialize;
use serde_json::json;
use std::sync::atomic::{AtomicU64, Ordering};

const PRESETS: &[&str] = &[
    "icon_add",
    "icon_remove",
    "icon_close",
    "icon_check",
    "icon_keyboard_arrow_up",
    "icon_keyboard_arrow_down",
    "icon_keyboard_arrow_left",
    "icon_keyboard_arrow_right",
    "icon_counter_0",
    "icon_counter_1",
    "icon_counter_2",
    "icon_counter_3",
    "icon_counter_4",
    "icon_counter_5",
    "icon_counter_6",
    "icon_counter_7",
    "icon_counter_8",
    "icon_counter_9",
    "icon_graph_1",
    "icon_graph_2",
    "icon_shuffle",
    "icon_tactic",
    "icon_input",
    "icon_output",
    "icon_zoom_in_map",
    "icon_zoom_out_map",
    "icon_text_fields",
    "icon_image",
    "icon_palette",
    "icon_widgets",
    "icon_upload",
    "icon_download",
    "icon_content_copy",
    "icon_edit",
    "icon_delete",
    "icon_save",
    "icon_draw",
    "icon_refresh",
    "icon_notifications",
    "icon_calendar_month",
    "icon_timer",
    "icon_schedule",
    "icon_globe",
    "icon_bluetooth",
    "icon_adb",
    "icon_battery_android_full",
    "icon_map",
    "icon_my_location",
    "icon_waving_hand",
    "icon_touch_app",
    "icon_home",
    "icon_assignment",
    "icon_star",
    "icon_settings",
    "icon_videocam",
    "icon_video_call",
    "icon_visibility",
    "icon_visibility_off",
    "icon_radio_button_checked",
    "icon_radio_button_unchecked",
    "icon_check_circle",
    "icon_cancel",
    "icon_play_arrow",
    "icon_pause",
    "icon_stop",
    "icon_screen_record",
    "icon_lock",
    "icon_lock_open",
    "icon_search",
    "icon_autoplay",
    "icon_help",
    "icon_info",
    "icon_tag",
    "icon_123",
    "icon_data_array",
    "icon_folder",
    "icon_keyboard",
    "icon_link",
    "icon_redo",
    "icon_undo",
    "icon_dark_mode",
    "icon_swap_horiz",
    "icon_arrow_back",
    "icon_more_horiz",
    "icon_mobile",
    "icon_apps",
    "icon_repeat",
    "icon_repeat_one",
    "icon_qr_code",
    "icon_qr_code_scanner",
    "icon_area",
    "icon_crop",
    "icon_gesture",
    "icon_hourglass_bottom",
    "icon_stream",
    "icon_percent",
    "icon_decimal_decrease",
    "icon_equal",
    "icon_function",
    "icon_join_inner",
    "icon_split_scene",
    "icon_regular_expression",
    "icon_live_help",
    "icon_note_stack",
    "icon_document_scanner",
    "icon_text_to_speech",
    "icon_notifications_active",
    "icon_notifications_off",
    "icon_share",
    "icon_toast",
    "icon_person_check",
    "icon_straighten",
];
const GRID: i32 = 10000;
const SEARCH: i32 = 4500;
const PHOTO: i32 = 4501;
const CLEAR: i32 = 4502;
const TAB: i32 = 4510;
const PANEL: i32 = 4513;
static SERIAL: AtomicU64 = AtomicU64::new(1);

#[derive(Deserialize)]
struct App {
    name: String,
    label: String,
    #[serde(default)]
    pinyin: String,
    system: bool,
}
#[derive(Deserialize, Default)]
#[serde(default)]
struct Reply {
    id: u64,
    rows: Option<Vec<App>>,
    photo: Option<String>,
    close: bool,
    launch: Option<u64>,
    card: i32,
}
pub(crate) struct Dialog {
    id: u64,
    target: i32,
    pin: bool,
    task: u64,
    title: String,
    apps: Vec<App>,
    tab: usize,
    search: bool,
    query: String,
    offset: f32,
    page_scroll: [f32; 3],
    horizontal: bool,
    switched: bool,
    icon: String,
    direct: bool,
    preview: Option<String>,
}
impl Dialog {
    fn new(target: i32, pin: bool, task: u64, title: String) -> Self {
        Self {
            id: SERIAL.fetch_add(1, Ordering::Relaxed),
            target,
            pin,
            task,
            title,
            apps: vec![],
            tab: 0,
            search: false,
            query: String::new(),
            offset: 0.,
            page_scroll: [0.; 3],
            horizontal: false,
            switched: false,
            icon: String::new(),
            direct: false,
            preview: None,
        }
    }
    pub(crate) fn filter(&mut self, input: &str) {
        if self.search && self.query != input {
            self.query = input.to_owned();
            self.offset = 0.
        }
    }
    fn items(&self) -> Vec<usize> {
        if self.query.is_empty() && self.tab == 0 {
            return (0..PRESETS.len()).collect();
        }
        self.apps
            .iter()
            .enumerate()
            .filter_map(|(n, a)| {
                let show = if self.query.is_empty() {
                    a.system == (self.tab == 2)
                } else {
                    matches(&a.label, &a.pinyin, &self.query)
                };
                show.then_some(PRESETS.len() + n)
            })
            .collect()
    }
    fn value(&self, n: usize) -> Option<String> {
        if let Some(resource) = PRESETS.get(n) {
            return Some((*resource).to_owned());
        }
        self.apps
            .get(n - PRESETS.len())
            .map(|a| format!("app:{}", a.name))
    }
    fn header(&self) -> f32 {
        if self.search {
            132.
        } else {
            76.
        }
    }
    fn switch_tab(&mut self, n: usize) {
        if self.tab == n || !self.query.is_empty() {
            return;
        }
        self.page_scroll[self.tab] = self.offset;
        self.tab = n;
        self.offset = self.page_scroll[n];
    }
    // 按第一次超过触摸阈值的方向锁定本次手势，一次横滑只切换一个页面。
    pub(crate) fn swipe(&mut self, dx: f32, dy: f32, first: bool, scroll: f32, w: f32, h: f32) {
        if first {
            self.horizontal = dx.abs() > dy.abs();
            self.switched = false;
        }
        if self.horizontal {
            if !self.switched && dx.abs() >= w.min(480.) * 0.15 {
                self.switch_tab(if dx < 0. {
                    (self.tab + 1).min(2)
                } else {
                    self.tab.saturating_sub(1)
                });
                self.switched = true;
            }
            return;
        }
        self.scroll(scroll, w, h)
    }
    fn scroll(&mut self, dy: f32, w: f32, h: f32) {
        let count = self.items().len().div_ceil(if w > h { 10 } else { 5 });
        let limit = (count as f32 * 64. + 96. + self.header() - h * 0.75).max(0.);
        self.offset = (self.offset + dy).clamp(0., limit);
    }
    // 原版展开高度 75%，竖屏每行五项，横屏十项。搜索仅按应用名或拼音匹配。
    pub(crate) fn draw(&self, s: &mut Scene, [surface, tonal, primary, on, ink]: [u32; 5]) {
        if self.direct {
            return;
        }
        let (w, h) = (s.graph.w, s.graph.h);
        if let Some(value) = &self.preview {
            let size = (w - 80.).min(h - 128.).clamp(48., 440.);
            let x = (w - size) * 0.5;
            let y = (h - size - 56.) * 0.5;
            s.fill(rect(x - 16., y - 16., size + 32., size + 88.), 24., surface);
            s.label(rect(x, y, size, size), -24., primary, value);
            s.button(
                4515,
                rect(x + size - 144., y + 8. + size, 72., 44.),
                "清除",
                surface,
                primary,
                14.,
                false,
            );
            s.button(
                4516,
                rect(x + size - 72., y + 8. + size, 72., 44.),
                "确定",
                surface,
                primary,
                14.,
                false,
            );
            return;
        }
        let y = h * 0.25;
        let top = y + self.header();
        let panel = rect(0., y, w, h - y);
        s.fill(panel, 28., surface);
        s.fill(rect(0., y + 28., w, h - y - 28.), 0., surface);
        s.node(PANEL, panel, "请选择一个图标", false);
        s.fill(rect(w / 2. - 16., y + 12., 32., 4.), 2., ink);
        if self.search {
            let search_box = rect(12., y + 28., w - 24., 52.);
            s.fill(search_box, 12., tonal);
            let input = rect(20., search_box.y, w - 76., search_box.h);
            s.label(
                input,
                16.,
                ink,
                if self.query.is_empty() {
                    "搜索图标"
                } else {
                    &self.query
                },
            );
            s.node(3, input, "搜索图标", false);
            if !self.query.is_empty() {
                s.label(
                    rect(w - 48., search_box.y + 14., 24., 24.),
                    -24.,
                    ink,
                    "icon_close",
                );
                s.node(CLEAR, rect(w - 60., search_box.y, 48., 48.), "清除", false);
            }
        }
        let tabs = if self.query.is_empty() {
            vec!["预设", "应用", "系统应用"]
        } else {
            vec![self.query.as_str()]
        };
        let mut x = 8.;
        for (n, title) in tabs.into_iter().enumerate() {
            let width = (title.chars().count() as f32 * 14. + 32.).clamp(80., (w - 16.).max(80.));
            let tab = rect(x, top - 48., width, 48.);
            let checked = !self.query.is_empty() || n == self.tab;
            s.label(tab, 14., if checked { primary } else { ink }, title);
            s.node(TAB + n as i32, tab, title, checked);
            if checked {
                s.fill(rect(x, top - 3., width, 3.), 1.5, primary)
            }
            x += width;
        }
        let grid = rect(8., top, w - 16., h - top);
        let cols = if w > h { 10 } else { 5 };
        let cw = grid.w / cols as f32;
        let start = (self.offset / 64.).floor() as usize * cols;
        for (n, index) in self.items().into_iter().enumerate().skip(start) {
            let yy = top + (n / cols) as f32 * 64. - self.offset;
            if yy >= h {
                break;
            }
            let cell = rect(grid.x + (n % cols) as f32 * cw, yy, cw, 64.);
            let Some(value) = self.value(index) else {
                continue;
            };
            if let Some(v) = cell.clip(grid) {
                let side = if index < PRESETS.len() {
                    (cw - 16.).clamp(12., 48.)
                } else {
                    cw.min(64.)
                };
                if let Some(icon) = rect(
                    cell.x + (cw - side) * 0.5,
                    yy + (64. - side) * 0.5,
                    side,
                    side,
                )
                .clip(grid)
                {
                    s.label(icon, -24., primary, &value)
                }
                let title = if index < PRESETS.len() {
                    "请选择一个图标"
                } else {
                    &self.apps[index - PRESETS.len()].label
                };
                s.node(GRID + index as i32, v, title, false);
            }
        }
        for (id, size, bottom, name, label) in [
            (SEARCH, 40., 98., "icon_search", "切换搜索"),
            (PHOTO, 56., 24., "icon_image", "导入图片"),
        ] {
            let b = rect(w - 24. - size, h - bottom - size, size, size);
            s.fill(b, 16., if id == SEARCH { tonal } else { primary });
            s.label(
                rect(b.x + size / 2. - 12., b.y + size / 2. - 12., 24., 24.),
                -24.,
                if id == SEARCH { ink } else { on },
                name,
            );
            s.node(id, b, label, false);
        }
    }
}
impl Runtime {
    // 目录、媒体和桌面确认各自返回同一草稿编号，迟到的回调不修改后开的选择器。
    pub(crate) fn icon_request(&self) -> String {
        let Some(d) = &self.demo.graph.icons else {
            return String::new();
        };
        json!({"id":d.id,"pkg":"","kind":"icons","pin":d.pin,"task":d.task,"card":decode(d.target).0,"title":d.title,"icon":d.icon,"direct":d.direct}).to_string()
    }
    fn close_icons(&mut self) -> i32 {
        self.demo.graph.icons = None;
        self.demo.graph.popup = 0;
        16
    }
    fn select_icon(&mut self, value: String) -> i32 {
        let g = &mut self.demo.graph;
        let Some(d) = &mut g.icons else { return 0 };
        if d.pin {
            d.icon = value;
            return 90;
        }
        let (i, f) = decode(d.target);
        g.update(i, |a| {
            if let Some(p) = a
                .model
                .as_mut()
                .and_then(|m| m.pin_mut(f))
                .filter(|p| matches!(p.class(), "PinIconExecute" | "PinImage"))
            {
                if p.class() == "PinImage" {
                    p.value = value
                } else {
                    p.icon = value;
                }
            }
        });
        self.close_icons()
    }
    pub(crate) fn icon_result(&mut self, json: &str) -> i32 {
        let Ok(response) = serde_json::from_str::<Reply>(json) else {
            return 0;
        };
        if let Some(task) = response.launch {
            return self.open_shortcut(task, response.card);
        }
        let Some(d) = self
            .demo
            .graph
            .icons
            .as_mut()
            .filter(|d| d.id == response.id)
        else {
            return 0;
        };
        if response.close {
            return self.close_icons();
        }
        if let Some(value) = response.photo.filter(|v| v.starts_with("photo:")) {
            return self.select_icon(value);
        }
        if let Some(rows) = response.rows {
            d.apps = rows;
            d.apps.sort_by_key(|a| a.system);
        }
        1
    }
    pub(crate) fn icon_action(&mut self, hit: i32) -> Option<i32> {
        let g = &mut self.demo.graph;
        if let Some(d) = &mut g.icons {
            return Some(match hit {
                50 | 4516 => self.close_icons(),
                4515 if d.preview.is_some() => self.select_icon(String::new()),
                SEARCH | CLEAR => {
                    if hit == SEARCH {
                        d.search = !d.search
                    }
                    let visible = d.search;
                    d.query.clear();
                    d.offset = 0.;
                    self.edit(String::new(), 0, 0, -1, -1);
                    if visible {
                        14
                    } else {
                        16
                    }
                }
                3 => 14,
                PHOTO => 89,
                4510..=4512 => {
                    d.switch_tab((hit - TAB) as usize);
                    1
                }
                GRID.. => {
                    let value = d.value((hit - GRID) as usize)?;
                    self.select_icon(value)
                }
                _ => 1,
            });
        }
        if hit < BASE || g.popup != 0 {
            return None;
        }
        let (i, f) = decode(hit);
        if !(FIELD..65536).contains(&f) {
            return None;
        }
        let a = g.cards.get(&i)?;
        let p = a.model.as_ref()?.pin(f)?;
        let image = matches!(
            p.kind.as_str(),
            "PinImage/IMAGE/FILE_CONTENT" | "PinImage/IMAGE/WITH_ICON"
        );
        let direct = image && f % 8 == VALUE && p.kind.ends_with("/FILE_CONTENT");
        let preview = (image && f % 8 == 6 && is_icon(&p.value)).then(|| p.value.clone());
        let pin = match (p.class(), f % 8) {
            ("PinShortcutString", VALUE) => true,
            ("PinIconExecute", 6) => false,
            ("PinImage", VALUE) if image => false,
            ("PinImage", 6) if preview.is_some() => false,
            _ => return None,
        };
        let mut title = a.note.clone();
        let (task, name) = self.shortcut_target().unwrap_or_default();
        if title.is_empty() {
            title = name
        }
        let mut d = Dialog::new(hit, pin, task, title);
        let command = if direct {
            89
        } else if preview.is_some() {
            1
        } else {
            88
        };
        d.preview = preview;
        d.direct = direct;
        self.demo.graph.icons = Some(d);
        self.demo.graph.popup = hit;
        Some(command)
    }
}

// 普通截图针脚使用 JSON，不能当作平台图标资源名。
pub(crate) fn is_icon(s: &str) -> bool {
    s.starts_with("photo:") || s.starts_with("app:") || PRESETS.contains(&s)
}
#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        catalog::{field, index},
        graph::{key, Action, Graph},
        ABI,
    };

    fn open(action: &str) -> (Runtime, u64) {
        let mut r = Runtime::default();
        let id = r.attach(ABI, 0, 0);
        r.tasks = vec![("同名".into(), false), ("同名".into(), false)];
        r.page = 4;
        r.demo.graph = Graph::default();
        r.demo.graph.add(Action::from_def(index(action)));
        (r, id)
    }
    fn click(r: &mut Runtime, id: u64, k: i32) -> i32 {
        let s = r.layout(id, 432., 864., 1., false, 0).unwrap();
        let b = s
            .nodes
            .iter()
            .find(|n| n.id == k)
            .unwrap_or_else(|| panic!("缺少节点 {k}"))
            .bounds;
        assert_eq!(s.hit(b.x + b.w / 2., b.y + b.h / 2.), k);
        r.activate(id, k)
    }
    fn target(r: &Runtime, kind: &str, part: i32) -> i32 {
        let p = r.demo.graph.cards[&0]
            .model
            .as_ref()
            .unwrap()
            .pins
            .iter()
            .find(|p| p.class() == kind)
            .unwrap();
        key(0, field(p.uid, part))
    }
    #[test]
    fn preset_choice_caption_and_undo() {
        let (mut r, id) = open("CHOICE_LOGIC");
        let button = target(&r, "PinIconExecute", 6);
        let text = target(&r, "PinIconExecute", VALUE);
        assert_eq!(click(&mut r, id, button), 88);
        assert_eq!(click(&mut r, id, GRID), 16);
        let pin = |r: &Runtime| {
            r.demo.graph.cards[&0]
                .model
                .as_ref()
                .unwrap()
                .pin(decode(button).1)
                .unwrap()
                .clone()
        };
        assert_eq!(pin(&r).icon, "icon_add");
        assert_eq!(click(&mut r, id, text), 14);
        r.edit("出口".into(), 2, 2, -1, -1);
        r.back();
        assert_eq!(pin(&r).value, "出口");
        assert_eq!(pin(&r).icon, "icon_add");
        r.demo.graph.history(false);
        assert_eq!(pin(&r).value, "");
        r.demo.graph.history(false);
        assert_eq!(pin(&r).icon, "");
    }
    #[test]
    fn image_direct_import_preview_clear_and_cancel() {
        let (mut r, id) = open("LOAD_IMAGE");
        let button = target(&r, "PinImage", VALUE);
        let preview = target(&r, "PinImage", 6);
        assert_eq!(click(&mut r, id, button), 89);
        let token = r.demo.graph.icons.as_ref().unwrap().id;
        assert_eq!(
            r.icon_result(&json!({"id":token,"close":true}).to_string()),
            16
        );
        assert_eq!(click(&mut r, id, button), 89);
        let photo = |n| json!({"id":n,"photo":"photo:test"}).to_string();
        assert_eq!(r.icon_result(&photo(token)), 0);
        let token = r.demo.graph.icons.as_ref().unwrap().id;
        assert_eq!(r.icon_result(&photo(token)), 16);
        assert_eq!(click(&mut r, id, preview), 1);
        assert_eq!(click(&mut r, id, 4515), 16);
        assert!(r.demo.graph.cards[&0]
            .model
            .as_ref()
            .unwrap()
            .pin(decode(button).1)
            .unwrap()
            .value
            .is_empty());
        r.demo.graph.history(false);
        assert_eq!(click(&mut r, id, preview), 1);
    }
    #[test]
    fn horizontal_pages_preserve_scroll() {
        let mut d = Dialog::new(0, false, 0, String::new());
        d.swipe(0., -180., true, 180., 400., 800.);
        assert_eq!(d.offset, 180.);
        d.swipe(-20., 4., true, 4., 400., 800.);
        d.swipe(-100., 0., false, 0., 400., 800.);
        d.swipe(-320., 0., false, 0., 400., 800.);
        assert_eq!(d.tab, 1);
        d.swipe(80., 0., true, 0., 400., 800.);
        assert_eq!(d.tab, 0);
        assert_eq!(d.offset, 180.);
        d.search = true;
        d.filter("test");
        d.swipe(-80., 0., true, 0., 400., 800.);
        assert_eq!(d.tab, 0)
    }
    #[test]
    fn notification_icon_tab_search_and_history() {
        let (mut r, id) = open("SEND_NOTIFICATION");
        let button = target(&r, "PinImage", VALUE);
        assert_eq!(click(&mut r, id, button), 88);
        let token = r.demo.graph.icons.as_ref().unwrap().id;
        let rows = json!({"id":token,"rows":[{"name":"settings","label":"设置","system":true,"pinyin":"she,zhi"},{"name":"notes","label":"记事","system":false}]});
        assert_eq!(r.icon_result(&rows.to_string()), 1);
        click(&mut r, id, TAB + 1);
        assert_eq!(
            r.demo.graph.icons.as_ref().unwrap().items(),
            vec![PRESETS.len()]
        );
        click(&mut r, id, SEARCH);
        r.edit("sz".into(), 2, 2, -1, -1);
        assert_eq!(
            r.demo.graph.icons.as_ref().unwrap().items(),
            vec![PRESETS.len() + 1]
        );
        assert_eq!(click(&mut r, id, GRID + PRESETS.len() as i32 + 1), 16);
        assert_eq!(
            r.demo.graph.cards[&0]
                .model
                .as_ref()
                .unwrap()
                .pin(decode(button).1)
                .unwrap()
                .value,
            "app:settings"
        );
    }
    #[test]
    fn shortcut_links_only_original_task_and_action() {
        let (mut r, id) = open("OUT_CALL_START");
        r.demo.graph.cards.get_mut(&0).unwrap().note = "桌面标题".into();
        let button = target(&r, "PinShortcutString", VALUE);
        assert_eq!(click(&mut r, id, button), 88);
        assert_eq!(click(&mut r, id, GRID), 90);
        let req: serde_json::Value = serde_json::from_str(&r.icon_request()).unwrap();
        assert_eq!(req["title"], "桌面标题");
        assert_eq!(req["icon"], "icon_add");
        let task = req["task"].as_u64().unwrap();
        r.back();
        r.back();
        let launch = |task: u64, card: i32| json!({"launch":task,"card":card}).to_string();
        assert_eq!(r.icon_result(&launch(task, 1)), 0);
        assert_eq!(r.icon_result(&launch(task + 1, 0)), 0);
        assert_eq!(r.icon_result(&launch(task, 0)), 16);
        assert_eq!(r.page, 4);
        r.demo.graph.cards.clear();
        assert_eq!(r.icon_result(&launch(task, 0)), 0);
    }
}
