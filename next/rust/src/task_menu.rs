//! 蓝图右上角任务菜单。只有根任务能修改屏幕、详细日志，子任务保留代码和截图入口。
use crate::{
    graph::Graph,
    scene::{rect, Rect, Scene},
    Runtime,
};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::cell::Cell;

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Settings {
    pub debug: bool,
    pub mode: i32,
    pub id: String,
    pub name: String,
    pub profile: String,
    pub life: i32,
    pub minutes: i32,
    pub preview: bool,
}
impl Default for Settings {
    fn default() -> Self {
        Self {
            debug: false,
            mode: 0,
            id: String::new(),
            name: String::new(),
            profile: String::new(),
            life: -1,
            minutes: 0,
            preview: true,
        }
    }
}

#[derive(Default, Copy, Clone, PartialEq, Debug)]
enum Page {
    #[default]
    Menu,
    Cards,
    Screen,
    Life,
    Profile,
    Custom,
    Minutes,
    Log,
    LogTasks,
    Manage,
    Editor,
    Orientation,
    Flags,
    Keep,
    Detail,
    Delete,
}

pub struct TaskMenu {
    pub settings: Settings,
    pub root: bool,
    pub focus: Option<i32>,
    pub screens: Vec<Value>,
    pub global: String,
    pub global_preview: bool,
    pub global_profile: String,
    page: Page,
    offset: Cell<f32>,
    limit: Cell<f32>,
    draft: Settings,
    fields: [i32; 3],
    edit: Option<usize>,
    logs: Vec<LogRow>,
    copy: Option<String>,
    collapsed: std::collections::BTreeSet<usize>,
    reveal: Cell<bool>,
    names: Vec<(usize, String)>,
    task: usize,
    title: String,
    folded: bool,
    query: String,
    filters: [bool; 4],
    found: Option<usize>,
    editor: Option<Value>,
    manager: bool,
    error: String,
    request: Value,
    main: [i32; 2],
    input: [String; 4],
}
impl Default for TaskMenu {
    fn default() -> Self {
        Self {
            settings: Settings::default(),
            root: true,
            focus: None,
            screens: vec![],
            global: "主屏".into(),
            global_preview: false,
            global_profile: "跟随主屏".into(),
            page: Page::Menu,
            offset: Cell::new(0.),
            limit: Cell::new(0.),
            draft: Settings::default(),
            fields: [1280, 720, 240],
            edit: None,
            logs: vec![],
            copy: None,
            collapsed: Default::default(),
            reveal: Cell::new(false),
            names: vec![],
            task: 0,
            title: String::new(),
            folded: false,
            query: String::new(),
            filters: [false; 4],
            found: None,
            editor: None,
            manager: false,
            error: String::new(),
            request: Value::Null,
            main: [0, 0],
            input: Default::default(),
        }
    }
}

const PRESETS: [[i32; 3]; 3] = [[1280, 720, 240], [1920, 1080, 320], [2560, 1440, 420]];
const LIFE: [&str; 4] = ["跟随全局", "任务结束销毁", "保留到空闲", "保留指定分钟"];
fn profile_json(mode: i32, [width, height, dpi]: [i32; 3]) -> String {
    json!({"mode":mode,"width":width,"height":height,"dpi":dpi}).to_string()
}
fn read_profile(data: &str) -> (usize, [i32; 3]) {
    if data.is_empty() {
        return (0, PRESETS[0]);
    }
    let v: Value = serde_json::from_str(data).unwrap_or_default();
    let size = ["width", "height", "dpi"].map(|k| v[k].as_i64().unwrap_or(0) as i32);
    match v["mode"].as_i64() {
        Some(2) => (5, size),
        Some(1) => (
            PRESETS.iter().position(|p| *p == size).map_or(5, |i| i + 2),
            size,
        ),
        _ => (1, PRESETS[0]),
    }
}
fn dimensions([w, h, dpi]: [i32; 3]) -> String {
    format!("{w}×{h}@{dpi}")
}
fn profile_label(data: &str) -> String {
    let (idx, p) = read_profile(data);
    match idx {
        0 => "跟随全局".into(),
        1 => "跟随主屏".into(),
        5 => format!("自定义 {}", dimensions(p)),
        _ => dimensions(p),
    }
}
fn field<'a>(v: &'a Value, k: &str) -> &'a str {
    v[k].as_str().unwrap_or_default()
}
// 动作列表按画布从上到下、从左到右排序，命中仍使用原动作编号。
fn ordered(g: &Graph) -> Vec<i32> {
    let mut ids: Vec<_> = g.cards.keys().copied().collect();
    ids.sort_by_key(|id| {
        let [x, y] = g.cards[id].pos;
        (y, x)
    });
    ids
}
impl TaskMenu {
    // 菜单每次从首行开始，取消未保存草稿和临时定位。
    pub fn reset(&mut self) {
        self.go(Page::Menu);
        self.editor = None;
        self.error.clear();
        self.focus = None;
        self.manager = false;
        self.request = Value::Null;
    }
    fn go(&mut self, page: Page) {
        self.page = page;
        self.offset.set(0.);
        self.limit.set(0.);
        self.edit = None;
    }
    pub fn scroll(&mut self, dy: f32) {
        self.offset
            .set((self.offset.get() - dy).clamp(0., self.limit.get()))
    }
    fn clip(&self, content: f32, height: f32) -> f32 {
        self.limit.set((content - height).max(0.));
        self.offset.set(self.offset.get().min(self.limit.get()));
        self.offset.get()
    }
    pub fn log_text(&self) -> String {
        if let Some(text) = &self.copy {
            return text.clone();
        }
        let mut out = String::new();
        for row in &self.logs {
            if !row.time.is_empty() {
                out.push_str(&format!("[{}] ", row.time))
            }
            if row.card.is_some() {
                out.push_str(if row.execute { "[->] " } else { "[<-] " })
            }
            out.push_str(&row.title);
            if row.card.is_some() {
                out.push_str(" [");
                out.push_str(
                    &row.values
                        .iter()
                        .map(|(_, v)| v.as_str())
                        .collect::<Vec<_>>()
                        .join(", "),
                );
                out.push(']');
            }
            out.push('\n');
        }
        out
    }
    fn label(&self) -> String {
        let s = &self.settings;
        match s.mode {
            1 => "主屏".into(),
            2 => "自动分配虚拟屏".into(),
            3 => self.screens.iter().find(|v| v["id"] == s.id).map_or_else(
                || format!("已缺失 · {}", s.name),
                |v| field(v, "name").into(),
            ),
            _ => format!("跟随全局 · {}", self.global),
        }
    }
}
// 菜单和弹窗的命中区与可见区域共用同一个剪裁范围，短屏滚动不触碰下方蓝图。
struct Panel<'a> {
    s: &'a mut Scene,
    primary: u32,
    tonal: u32,
    on: u32,
    ink: u32,
    sub: u32,
    line: u32,
    surface: u32,
}
impl Panel<'_> {
    fn text(&mut self, b: Rect, size: f32, c: u32, label: &str) {
        let width = label
            .chars()
            .map(|ch| if ch.is_ascii() { 0.56 } else { 1. })
            .sum::<f32>()
            * size
            + 2.;
        self.s
            .label(rect(b.x, b.y, width.min(b.w), b.h), size, c, label)
    }
    fn icon(&mut self, x: f32, y: f32, size: f32, icon: &str, color: u32) {
        self.s.label(
            rect(x - size / 2., y - size / 2., size, size),
            -size,
            color,
            icon,
        );
    }
    fn toggle(&mut self, x: f32, cy: f32, on: bool) {
        self.s.fill(
            rect(x, cy - 16., 52., 32.),
            16.,
            if on { self.primary } else { self.sub },
        );
        if on {
            self.s.fill(rect(x + 24., cy - 12., 24., 24.), 12., self.on)
        } else {
            self.s
                .fill(rect(x + 2., cy - 14., 48., 28.), 14., self.tonal);
            self.s.fill(rect(x + 8., cy - 8., 16., 16.), 8., self.sub)
        }
    }
    fn radio(&mut self, r: Rect, on: bool) {
        let (x, y) = (r.x + 19., r.y + r.h / 2.);
        let c = if on { self.primary } else { self.sub };
        self.s.fill(rect(x - 10., y - 10., 20., 20.), 10., c);
        self.s
            .fill(rect(x - 8., y - 8., 16., 16.), 8., self.surface);
        if on {
            self.s.fill(rect(x - 5., y - 5., 10., 10.), 5., c)
        }
    }
}
impl TaskMenu {
    pub fn draw(
        &self,
        g: &Graph,
        s: &mut Scene,
        [w, h]: [f32; 2],
        [primary, tonal, on, ink, sub, line, surface]: [u32; 7],
    ) {
        s.nodes.clear();
        s.node(41, rect(0., 0., w, h), "关闭", false);
        let mut p = Panel {
            s,
            primary,
            tonal,
            on,
            ink,
            sub,
            line,
            surface,
        };
        match self.page {
            Page::Menu => self.popup(&mut p, w, h),
            Page::Log => self.log_panel(&mut p, w, h),
            _ => self.dialog(g, &mut p, w, h),
        }
    }
    // test/popup_blueprint_menu.xml 使用 200dp 宽和 52dp 行高。
    fn popup(&self, p: &mut Panel, w: f32, h: f32) {
        let bw = (w - 16.).clamp(1., 200.);
        let x = w - bw - 8.;
        let top = 44.;
        let total = if self.root { 381. } else { 277. };
        let view = rect(x, top, bw, (h - top).clamp(1., total));
        let mut y = top + 8. - self.clip(total, view.h);
        p.s.fill(rect(x - 1., top, bw + 2., view.h + 1.), 16., p.line);
        p.s.fill(view, 16., p.tonal);
        p.s.node(8099, view, "任务菜单", false);
        let screen = format!("运行屏幕 · {}", self.label());
        for (id, icon, title) in [
            (42, "icon_zoom_in_map", "适应整图"),
            (8001, "icon_note_stack", "任务日志"),
            (8002, "icon_image", "任务截图"),
            (8003, "icon_function", "任务代码"),
            (8004, "icon_gesture", "卡片代码"),
            (8005, "icon_mobile", screen.as_str()),
        ] {
            if id == 8005 && !self.root {
                break;
            }
            if let Some(row) = rect(x, y, bw, 52.).clip(view) {
                if row.h >= 20. {
                    p.icon(x + 26., y + 26., 20., icon, p.sub);
                    let mut lines = vec![];
                    let mut line = String::new();
                    let mut len = 0.;
                    for ch in title.chars() {
                        let cw = if ch.is_ascii() { 7. } else { 14. };
                        if len + cw > bw - 68. && !line.is_empty() {
                            lines.push(std::mem::take(&mut line));
                            len = 0.;
                        }
                        line.push(ch);
                        len += cw;
                    }
                    lines.push(line);
                    let sy = y + 26. - 10. * (lines.len().min(2) as f32);
                    for (j, line) in lines.iter().take(2).enumerate() {
                        let ty = sy + 20. * j as f32;
                        if ty >= view.y - 1. && ty + 20. <= view.y + view.h + 1. {
                            p.text(rect(x + 52., ty, bw - 68., 20.), 14., p.ink, line)
                        }
                    }
                }
                p.s.node(id, row, title, false);
            }
            y += 52.;
        }
        if let Some(divider) = rect(x + 8., y, bw - 16., 1.).clip(view) {
            p.s.fill(divider, 0., p.line)
        }
        if self.root {
            y += 1.;
            if let Some(row) = rect(x, y, bw, 52.).clip(view) {
                if row.h >= 32. {
                    p.text(rect(x + 16., y, bw - 92., 52.), 14., p.ink, "记录日志细节");
                    p.toggle(x + bw - 68., y + 26., self.settings.debug)
                }
                p.s.node(8006, row, "记录日志细节", self.settings.debug);
            }
        }
    }
}
const ORIENTATION: [&str; 3] = ["跟随配置", "横屏", "竖屏"];
const FLAGS: [&str; 4] = ["跟随全局", "兼容", "默认", "独占"];
const KEEP: [&str; 5] = ["跟随全局", "关闭", "前台服务", "定期活性触摸", "唤醒锁"];
const NAMED_LIFE: [&str; 3] = [
    "手动关闭",
    "空闲 5 分钟且无应用时关闭",
    "指定分钟后关闭（可能结束应用）",
];
const CUSTOM: [&str; 3] = ["宽度（240–7680）", "高度（240–7680）", "DPI（72–640）"];
fn num(v: &Value, k: &str) -> i32 {
    v[k].as_i64().unwrap_or_default() as i32
}
fn life(v: &Value) -> String {
    match num(v, "lifetime") {
        1 => "空闲关闭".into(),
        2 => format!("{} 分钟后关闭", num(v, "minutes")),
        _ => "手动关闭".into(),
    }
}

impl Runtime {
    pub(crate) fn task_menu_editing(&self) -> bool {
        self.demo.menu && self.demo.graph.task_menu.edit.is_some()
    }
    pub(crate) fn task_menu_text(&self) -> String {
        let m = &self.demo.graph.task_menu;
        match m.edit {
            Some(i @ 0..=3) => m.input[i].clone(),
            Some(4) => m.query.clone(),
            Some(5) => m
                .editor
                .as_ref()
                .map_or(String::new(), |v| field(v, "name").into()),
            _ => String::new(),
        }
    }
    pub(crate) fn task_menu_commit(&mut self, text: &str) -> i32 {
        let m = &mut self.demo.graph.task_menu;
        m.error.clear();
        match m.edit {
            Some(i @ 0..=3) => m.input[i] = text.into(),
            Some(4) => {
                m.query = text.into();
                m.found = None
            }
            Some(5) => {
                if let Some(v) = m.editor.as_mut() {
                    v["name"] = json!(text.chars().take(36).collect::<String>())
                }
            }
            _ => return 0,
        }
        1
    }
    pub(crate) fn task_screen_request(&self) -> String {
        let m = &self.demo.graph.task_menu;
        if m.request.is_null() {
            json!({"op":"refresh"}).to_string()
        } else {
            m.request.to_string()
        }
    }
    // 屏幕信息来自系统桥，只有返回保存成功后才切换目标，取消新建时保留任务草稿。
    pub(crate) fn task_screen_result(&mut self, payload: &str) -> i32 {
        let Ok(reply) = serde_json::from_str::<Value>(payload) else {
            return 0;
        };
        let m = &mut self.demo.graph.task_menu;
        let req = std::mem::take(&mut m.request);
        if let Some(list) = reply["screens"].as_array() {
            m.screens = list.clone()
        }
        if let Some(value) = reply["global"].as_str() {
            m.global = value.into()
        }
        if let Some(value) = reply["global_preview"].as_bool() {
            m.global_preview = value
        }
        if let Some(value) = reply["global_profile"].as_str() {
            m.global_profile = value.into()
        }
        if num(&reply, "width") > 0 {
            m.main = [num(&reply, "width"), num(&reply, "height")]
        }
        m.error = field(&reply, "error").into();
        if !m.error.is_empty() {
            return 1;
        }
        if let (Some(value), Some(editor)) = (reply["app"].as_str(), m.editor.as_mut()) {
            editor["app"] = json!(value)
        }
        if let Some(id) = reply["savedId"].as_str() {
            if !m.manager && !id.is_empty() {
                m.draft.id = id.into();
                m.draft.mode = 3
            }
            m.editor = None;
            m.go(if m.manager {
                Page::Manage
            } else {
                Page::Screen
            })
        } else if req["op"] == "delete" {
            m.editor = None;
            m.go(Page::Manage)
        } else if m.page == Page::Detail {
            if let Some(v) = m.editor.as_mut() {
                if let Some(current) = m.screens.iter().find(|s| s["id"] == v["id"]) {
                    *v = current.clone()
                }
            }
        }
        1
    }
    pub(crate) fn task_menu_back(&mut self) -> i32 {
        let m = &mut self.demo.graph.task_menu;
        m.error.clear();
        match m.page {
            Page::Life
            | Page::Minutes
            | Page::Profile
            | Page::Custom
            | Page::Orientation
            | Page::Flags
            | Page::Keep => m.go(m.options_page()),
            Page::LogTasks => m.go(Page::Log),
            Page::Editor => {
                m.editor = None;
                m.go(if m.manager {
                    Page::Manage
                } else {
                    Page::Screen
                })
            }
            Page::Detail => {
                m.editor = None;
                m.go(Page::Manage)
            }
            Page::Delete => m.go(Page::Detail),
            _ => {
                m.go(Page::Menu);
                m.editor = None;
                m.manager = false;
                self.demo.menu = false
            }
        }
        1
    }
    pub(crate) fn task_menu_click(&mut self, hit: i32) -> i32 {
        if self.demo.graph.apps.is_some() {
            return self.app_action(hit);
        }
        if hit == 41 {
            return self.task_menu_back();
        }
        let page = self.demo.graph.task_menu.page;
        let m = &mut self.demo.graph.task_menu;
        m.error.clear();
        m.edit = None;
        match (page, hit) {
            (Page::Editor, 8413) => return self.open_display_app(),
            (Page::Menu, 8001) => {
                let index = self
                    .picker_shared
                    .root_index(self.current)
                    .unwrap_or(self.current);
                m.task = index;
                m.names = self
                    .tasks
                    .iter()
                    .enumerate()
                    .filter(|(_, (_, enabled))| *enabled)
                    .map(|(i, (name, _))| (i, name.clone()))
                    .collect();
                m.title = self
                    .tasks
                    .get(index)
                    .map(|t| t.0.clone())
                    .unwrap_or_default();
                m.folded = false;
                m.query.clear();
                m.found = None;
                m.go(Page::Log);
                self.load_log(index)
            }
            (Page::Menu, 8002) => {
                self.demo.graph.selected.clear();
                self.task_menu_back();
                return 101;
            }
            (Page::Menu, 8003) => {
                m.focus = None;
                self.task_menu_back();
                return 102;
            }
            (Page::Menu, 8004) => {
                if self.demo.graph.cards.is_empty() {
                    self.task_menu_back();
                    return 103;
                }
                m.go(Page::Cards)
            }
            (Page::Cards, 200000..) => {
                let Some(&idx) = ordered(&self.demo.graph).get((hit - 200000) as usize) else {
                    return 0;
                };
                self.demo.graph.task_menu.focus = Some(idx);
                self.task_menu_back();
                return 102;
            }
            (Page::Menu, 8005) if m.root => {
                m.draft = m.settings.clone();
                m.go(Page::Screen)
            }
            (Page::Menu, 8006) if m.root => {
                m.settings.debug = !m.settings.debug;
                return 16;
            }
            (Page::Log, 8300) => m.folded = !m.folded,
            (Page::Log, 8301) => {
                m.copy = None;
                return 106;
            }
            (Page::Log, 300000..) => {
                let index = ((hit - 300000) / 3) as usize;
                let Some(row) = m.logs.get(index) else {
                    return 0;
                };
                match hit % 3 {
                    0 => {
                        m.found = None;
                    }
                    1 if row.card.is_none() => {
                        m.copy = Some(row.title.clone());
                        return 112;
                    }
                    1 => {
                        m.found = Some(index);
                        let (task, card) = (m.task, row.card.unwrap());
                        let Some(&target) = self.picker_shared.roots().get(task) else {
                            return 0;
                        };
                        if !self
                            .document(target)
                            .is_some_and(|g| g.cards.contains_key(&card))
                        {
                            return 0;
                        }
                        if self.picker_shared.task_id() != target {
                            self.task_menu_back();
                            while self.picker_shared.task_id() != target && self.picker_return() {}
                            if self.picker_shared.task_id() != target {
                                self.enter_task(target);
                            }
                        }
                        if let Some(w) = self.windows.values().find(|w| w.role == 0) {
                            self.demo
                                .graph
                                .focus(card, w.scene.graph, &mut self.pan, self.zoom)
                        }
                    }
                    _ => {
                        if !m.collapsed.remove(&index) {
                            m.collapsed.insert(index);
                        }
                        m.found = None;
                    }
                }
            }
            (Page::Log, 8302) => {
                let index = m.task;
                m.copy = None;
                m.collapsed.clear();
                m.logs.clear();
                m.found = None;
                self.clear_task_log(index)
            }
            (Page::Log, 8303) => {
                m.edit = Some(4);
                return 14;
            }
            (Page::Log, 8304 | 8305) => m.search(hit == 8305),
            (Page::Log, 8306..=8309) => {
                let i = (hit - 8306) as usize;
                m.filters[i] = !m.filters[i]
            }
            (Page::Log, 8310) => m.go(Page::LogTasks),
            (Page::Log, 8311) => {
                m.query.clear();
                m.found = None;
                m.edit = Some(4);
                return 14;
            }
            (Page::LogTasks, 200000..) => {
                let Some((idx, title)) = m.names.get((hit - 200000) as usize).cloned() else {
                    return 0;
                };
                m.title = title;
                m.task = idx;
                m.found = None;
                m.go(Page::Log);
                self.load_log(idx)
            }
            _ => return m.display_click(hit, &mut self.demo.menu),
        }
        1
    }
    fn load_log(&mut self, index: usize) {
        let m = &mut self.demo.graph.task_menu;
        m.task = index;
        m.copy = None;
        m.collapsed.clear();
        m.logs.clear();
        m.offset.set(f32::MAX);
        self.task_log_refresh()
    }
    // 日志追加保留展开层级和搜索选中。用户仍在列表底部时才跟随最新内容。
    pub(crate) fn task_log_refresh(&mut self) {
        let m = &self.demo.graph.task_menu;
        if !self.demo.menu || m.page != Page::Log {
            return;
        }
        let index = m.task;
        let graph = self
            .picker_shared
            .roots()
            .get(index)
            .and_then(|id| self.document(*id));
        let mut rows = self.read_task_log(index);
        let mut start = m.logs.len().min(rows.len());
        if start > 0 && (m.logs[0].raw != rows[0] || m.logs[start - 1].raw != rows[start - 1]) {
            start = 0
        }
        let delta: Vec<_> = rows
            .drain(start..)
            .map(|s| LogRow::parse(s, graph))
            .collect();
        let m = &mut self.demo.graph.task_menu;
        if start == 0 {
            m.collapsed.clear();
            m.found = None
        }
        if m.found.is_none() && m.offset.get() >= m.limit.get() - 1. {
            m.offset.set(f32::MAX)
        }
        m.logs.truncate(start);
        m.logs.extend(delta);
    }
}
#[derive(Default)]
struct LogRow {
    raw: String,
    title: String,
    time: String,
    card: Option<i32>,
    pos: Option<String>,
    desc: String,
    execute: bool,
    running: bool,
    depth: usize,
    values: Vec<(String, String)>,
}
impl From<&str> for LogRow {
    fn from(s: &str) -> Self {
        Self::parse(s.into(), None)
    }
}
impl LogRow {
    fn parse(raw: String, graph: Option<&Graph>) -> Self {
        let v: Value = serde_json::from_str(&raw).unwrap_or_default();
        let mut r = Self {
            raw,
            ..Default::default()
        };
        r.time = field(&v, "time").into();
        r.depth = v["depth"].as_u64().unwrap_or(0) as usize;
        if v["_ttAction"] == true {
            r.title = field(&v, "title").into();
            r.card = v["id"].as_i64().and_then(|n| i32::try_from(n).ok());
            r.execute = v["execute"] != false;
            r.running = v["running"] == true;
            if let Some(a) = graph.and_then(|g| r.card.and_then(|id| g.cards.get(&id))) {
                r.pos = Some(format!("{},{}", a.pos[0], a.pos[1]));
                r.desc = format!("{} {}", a.definition().desc, a.note);
            }
            if let Some(values) = v["values"].as_object() {
                r.values = values
                    .iter()
                    .map(|(k, v)| {
                        (
                            k.clone(),
                            v.as_str().map_or_else(|| v.to_string(), str::to_owned),
                        )
                    })
                    .collect()
            }
        } else if v["_ttNormal"] == true {
            r.title = field(&v, "text").into()
        } else {
            r.title = r.raw.clone();
            r.time.clear();
            r.depth = 0
        }
        r
    }
}
impl TaskMenu {
    fn search(&mut self, next: bool) {
        let [py, position, case, regex] = self.filters;
        let q = if case {
            self.query.clone()
        } else {
            self.query.to_lowercase()
        };
        let pattern = if regex {
            regex::Regex::new(&q).ok()
        } else {
            None
        };
        let last = self.found.take();
        let test = |s: &str| {
            let line = if case { s.to_owned() } else { s.to_lowercase() };
            pattern
                .as_ref()
                .map_or_else(|| line.contains(&q), |r| r.is_match(&line))
        };
        let matches = |(i, row): (usize, &LogRow)| {
            if q.is_empty() || last.is_some_and(|at| if next { i <= at } else { i >= at }) {
                return None;
            }
            let by_py = py
                && crate::catalog::CAT.cards.iter().any(|d| {
                    row.title.contains(&d.title) && crate::catalog::matches(&d.title, &d.pinyin, &q)
                });
            (test(&row.title)
                || by_py
                || position && row.pos.as_deref().is_some_and(test)
                || row.card.is_some() && test(&row.desc))
            .then_some(i)
        };
        let mut rows = self.logs.iter().enumerate();
        self.found = if next {
            rows.find_map(matches)
        } else {
            rows.rev().find_map(matches)
        };
        if let Some(i) = self.found {
            let mut depth = self.logs[i].depth;
            for parent in (0..i).rev() {
                if depth == 0 {
                    break;
                }
                if self.logs[parent].depth < depth {
                    self.collapsed.remove(&parent);
                    depth = self.logs[parent].depth;
                }
            }
            self.reveal.set(true)
        } else {
            self.offset.set(f32::MAX)
        }
    }
    pub(crate) fn display_app(&mut self, pkg: &str) {
        if let Some(v) = self.editor.as_mut() {
            v["app"] = json!(pkg)
        }
    }
    fn options_page(&self) -> Page {
        if self.editor.is_some() {
            Page::Editor
        } else {
            Page::Screen
        }
    }
    fn profile(&self) -> &str {
        self.editor
            .as_ref()
            .map_or(&self.draft.profile, |v| field(v, "profile"))
    }
    fn set_profile(&mut self, value: String) {
        if let Some(v) = self.editor.as_mut() {
            v["profile"] = json!(value)
        } else {
            self.draft.profile = value
        }
        self.go(self.options_page())
    }
    fn auto(&self) -> bool {
        self.draft.mode == 2 || self.draft.mode == 0 && self.global == "自动分配虚拟屏"
    }
    fn named(&self) -> Option<&Value> {
        self.screens.iter().find(|v| match self.draft.mode {
            0 => v["name"] == self.global,
            3 => v["id"] == self.draft.id,
            _ => false,
        })
    }
    fn request(&mut self, op: &str, id: &str) -> i32 {
        self.request = json!({"op":op,"id":id});
        104
    }
    fn create(&mut self) {
        let name = (1..)
            .map(|i| format!("虚拟屏 {i}"))
            .find(|name| self.screens.iter().all(|v| v["name"] != *name))
            .unwrap();
        self.editor = Some(
            json!({"id":"","name":name,"profile":"","orientation":0,"flags":-1,"activityKeep":-1,"app":"","autoStart":true,"lifetime":0,"minutes":5}),
        );
        self.go(Page::Editor)
    }
    fn display_click(&mut self, hit: i32, open: &mut bool) -> i32 {
        let editor = self.editor.is_some();
        match (self.page, hit) {
            (Page::Screen, 8100..=8102) => {
                self.draft.mode = hit - 8100;
                self.draft.id.clear()
            }
            (Page::Screen, 200000..) => {
                let Some(s) = self.screens.get((hit - 200000) as usize) else {
                    return 0;
                };
                self.draft.mode = 3;
                self.draft.id = field(s, "id").into();
            }
            (Page::Screen, 8103) | (Page::Manage, 8103) => self.create(),
            (Page::Screen, 8104) => {
                self.manager = true;
                self.go(Page::Manage)
            }
            (Page::Screen, 8105) if self.draft.mode != 1 => {
                self.draft.preview = !self.draft.preview
            }
            (Page::Screen, 8106) => {
                if self.draft.mode == 3 {
                    let Some(v) = self.named() else { return 107 };
                    self.draft.name = field(v, "name").into();
                } else {
                    self.draft.name.clear();
                    self.draft.id.clear()
                }
                self.settings = self.draft.clone();
                self.go(Page::Menu);
                *open = false;
                return 16;
            }
            (Page::Screen, 8109) => {
                self.editor = self.named().cloned();
                if self.editor.is_some() {
                    self.manager = true;
                    self.go(Page::Detail)
                }
            }
            (Page::Screen | Page::Editor, 8107) => self.go(Page::Profile),
            (Page::Screen | Page::Editor, 8108) => self.go(Page::Life),
            (Page::Profile, 8200) => self.set_profile(String::new()),
            (Page::Profile, 8201) => self.set_profile(profile_json(0, [0, 0, 0])),
            (Page::Profile, 8202..=8204) => {
                self.set_profile(profile_json(1, PRESETS[(hit - 8202) as usize]))
            }
            (Page::Profile, 8205) => {
                self.fields = read_profile(self.profile()).1;
                for i in 0..3 {
                    self.input[i] = self.fields[i].to_string()
                }
                self.go(Page::Custom)
            }
            (Page::Custom, 8210..=8212) | (Page::Minutes, 8213) => {
                self.edit = Some((hit - 8210) as usize);
                return 21;
            }
            (Page::Custom, 8106) => {
                for i in 0..3 {
                    let range = if i == 2 { 72..=640 } else { 240..=7680 };
                    let Some(n) = self.input[i]
                        .parse::<i32>()
                        .ok()
                        .filter(|v| range.contains(v))
                    else {
                        self.error = "参数不合法，请检查范围".into();
                        return 1;
                    };
                    self.fields[i] = n;
                }
                self.set_profile(profile_json(2, self.fields))
            }
            (Page::Life, 8200..=8203) => {
                let i = hit - 8200;
                if i == if editor { 2 } else { 3 } {
                    let minutes = self
                        .editor
                        .as_ref()
                        .map_or(self.draft.minutes, |v| num(v, "minutes"));
                    self.input[3] = if minutes > 0 { minutes } else { 5 }.to_string();
                    self.go(Page::Minutes)
                } else {
                    if let Some(v) = self.editor.as_mut() {
                        v["lifetime"] = json!(i)
                    } else {
                        self.draft.life = i - 1
                    }
                    self.go(self.options_page())
                }
            }
            (Page::Minutes, 8106) => {
                let Some(n) = self.input[3]
                    .parse::<i32>()
                    .ok()
                    .filter(|v| (1..=120).contains(v))
                else {
                    self.error = "请输入 1–120 之间的整数".into();
                    return 1;
                };
                if let Some(v) = self.editor.as_mut() {
                    v["lifetime"] = json!(2);
                    v["minutes"] = json!(n)
                } else {
                    self.draft.minutes = n;
                    self.draft.life = 2;
                }
                self.go(self.options_page())
            }
            (Page::Manage, 200000..) => {
                let index = (hit - 200000) as usize / 2;
                let Some(v) = self.screens.get(index) else {
                    return 0;
                };
                if hit % 2 == 0 {
                    self.editor = Some(v.clone());
                    self.go(Page::Detail)
                } else {
                    let id = field(v, "id").to_owned();
                    return self.request(
                        if v["running"] == true {
                            "preview"
                        } else {
                            "start"
                        },
                        &id,
                    );
                }
            }
            (Page::Detail, 8400) => self.go(Page::Editor),
            (Page::Detail, 8401) => self.go(Page::Delete),
            (Page::Detail, 8402..=8404) | (Page::Delete, 8106) => {
                let id = field(self.editor.as_ref().unwrap(), "id").to_owned();
                return self.request(
                    match hit {
                        8402 => "start",
                        8403 => "stop",
                        8404 => "preview",
                        _ => "delete",
                    },
                    &id,
                );
            }
            (Page::Editor, 8410) => {
                self.edit = Some(5);
                return 14;
            }
            (Page::Editor, 8411) => self.go(Page::Orientation),
            (Page::Editor, 8412) => {
                let v = self.editor.as_mut().unwrap();
                v["autoStart"] = json!(v["autoStart"] != true)
            }

            (Page::Editor, 8414) => self.editor.as_mut().unwrap()["app"] = json!(""),
            (Page::Editor, 8415) => self.go(Page::Flags),
            (Page::Editor, 8416) => self.go(Page::Keep),
            (Page::Orientation | Page::Flags | Page::Keep, 8200..=8204) => {
                let (k, base) = match self.page {
                    Page::Orientation => ("orientation", 0),
                    Page::Flags => ("flags", -1),
                    _ => ("activityKeep", -1),
                };
                self.editor.as_mut().unwrap()[k] = json!(hit - 8200 + base);
                self.go(Page::Editor)
            }
            (Page::Editor, 8106 | 8417) => {
                let v = self.editor.as_ref().unwrap();
                let name = field(v, "name").trim();
                if name.is_empty() {
                    self.error = "请输入屏幕名称".into()
                } else if self
                    .screens
                    .iter()
                    .any(|s| s["id"] != v["id"] && s["name"] == name)
                {
                    self.error = "名称已存在".into()
                } else {
                    self.request = v.clone();
                    self.request["name"] = json!(name);
                    self.request["op"] = json!("save");
                    self.request["start"] = json!(hit == 8417);
                    return 104;
                }
            }
            _ => return 0,
        }
        1
    }
}
// 每行都明确自己的控件类型，列表滚动时只绘制落入可见区域的内容。
enum Kind {
    Text,
    Choice(bool),
    Switch(bool),
    Group,
    Button,
    Pair(i32),
    Input,
    Caption,
}
struct Row {
    id: i32,
    title: String,
    desc: String,
    icon: &'static str,
    kind: Kind,
}
impl Row {
    fn new(id: i32, title: impl Into<String>, kind: Kind) -> Self {
        Self {
            id,
            title: title.into(),
            desc: String::new(),
            icon: "",
            kind,
        }
    }
    fn desc(mut self, desc: impl Into<String>) -> Self {
        self.desc = desc.into();
        self
    }
    fn icon(mut self, name: &'static str) -> Self {
        self.icon = name;
        self
    }
    fn height(&self) -> f32 {
        match self.kind {
            Kind::Input => 72.,
            Kind::Caption => 36.,
            Kind::Group => 44.,
            Kind::Text => 48.,
            _ if self.desc.is_empty() => 52.,
            _ => 68.,
        }
    }
}
impl TaskMenu {
    fn rows(&self, g: &Graph) -> (&'static str, Vec<Row>, &'static str) {
        use Kind::*;
        let mut rows = vec![];
        let d = &self.draft;
        let empty = Value::Null;
        let v = self.editor.as_ref().unwrap_or(&empty);
        let mut save = "";
        let title = match self.page {
            Page::Cards => {
                for (i, id) in ordered(g).into_iter().enumerate() {
                    let a = &g.cards[&id];
                    let title = a.title();
                    let kind = &a.definition().title;
                    let label = if title.is_empty() || title == kind {
                        kind.clone()
                    } else {
                        format!("{title}（{kind}）")
                    };
                    rows.push(Row::new(200000 + i as i32, label, Text));
                }
                "选择卡片"
            }
            Page::LogTasks => {
                for (i, (idx, title)) in self.names.iter().enumerate() {
                    rows.push(Row::new(
                        200000 + i as i32,
                        title,
                        Choice(*idx == self.task),
                    ));
                }
                "任务日志"
            }
            Page::Screen => {
                for (i, label) in [
                    format!("跟随全局 · {}", self.global),
                    "主屏".into(),
                    "自动分配虚拟屏".into(),
                ]
                .into_iter()
                .enumerate()
                {
                    rows.push(Row::new(8100 + i as i32, label, Choice(d.mode == i as i32)))
                }
                for (i, s) in self.screens.iter().enumerate() {
                    let state = field(s, "state");
                    let state = if !state.is_empty() {
                        state
                    } else if s["running"] == true {
                        "已启动"
                    } else if s["autoStart"] == true {
                        "按需启动"
                    } else {
                        "已关闭"
                    };
                    rows.push(
                        Row::new(
                            200000 + i as i32,
                            format!("{}  ·  {state}", field(s, "name")),
                            Choice(d.mode == 3 && s["id"] == d.id),
                        )
                        .desc(self.effective(s)),
                    )
                }
                if d.mode == 3 && self.named().is_none() {
                    rows.push(Row::new(
                        0,
                        format!("指定屏幕已缺失，请重新选择 {}", d.name),
                        Caption,
                    ))
                }
                rows.push(
                    Row::new(8103, "新建屏幕", Pair(8104))
                        .desc("管理屏幕")
                        .icon("icon_add"),
                );
                if d.mode != 1 {
                    if let Some(s) = self.named() {
                        rows.push(
                            Row::new(8109, field(s, "name"), Text)
                                .desc(format!("{} · {}", self.effective(s), life(s)))
                                .icon("icon_mobile"),
                        )
                    } else if self.auto() {
                        rows.push(
                            Row::new(8107, "建屏参数", Text)
                                .desc(profile_label(&d.profile))
                                .icon("icon_settings"),
                        );
                        rows.push(
                            Row::new(8108, "屏生命周期", Text)
                                .desc(if d.life == 2 {
                                    format!("保留 {} 分钟", d.minutes)
                                } else {
                                    LIFE[(d.life.clamp(-1, 2) + 1) as usize].into()
                                })
                                .icon("icon_timer"),
                        )
                    }
                    rows.push(Row::new(
                        8105,
                        if self.global_preview {
                            "自动显示预览"
                        } else {
                            "自动显示预览（总开关已关）"
                        },
                        Switch(d.preview),
                    ));
                }
                save = "保存";
                "运行屏幕"
            }
            Page::Profile => {
                let active = read_profile(self.profile()).0;
                for (i, title) in [
                    format!("跟随全局 · {}", self.global_profile),
                    "跟随主屏".into(),
                    dimensions(PRESETS[0]),
                    dimensions(PRESETS[1]),
                    dimensions(PRESETS[2]),
                    "自定义".into(),
                ]
                .into_iter()
                .enumerate()
                {
                    rows.push(Row::new(8200 + i as i32, title, Choice(i == active)))
                }
                "建屏参数"
            }
            Page::Life | Page::Keep | Page::Flags | Page::Orientation => {
                let (title, options, selected): (&str, &[&str], i32) = match self.page {
                    Page::Orientation => ("屏幕方向", &ORIENTATION, num(v, "orientation")),
                    Page::Keep => ("任务挂机保活", &KEEP, num(v, "activityKeep") + 1),
                    Page::Flags => ("兼容模式", &FLAGS, num(v, "flags") + 1),
                    _ if self.editor.is_some() => ("生命周期", &NAMED_LIFE, num(v, "lifetime")),
                    _ => ("屏生命周期", &LIFE, d.life + 1),
                };
                for (i, label) in options.iter().enumerate() {
                    rows.push(Row::new(
                        8200 + i as i32,
                        *label,
                        Choice(i as i32 == selected),
                    ))
                }
                title
            }
            Page::Custom => {
                for (i, title) in CUSTOM.iter().enumerate() {
                    rows.push(Row::new(8210 + i as i32, *title, Input).desc(&self.input[i]))
                }
                save = "应用";
                "自定义建屏参数"
            }
            Page::Minutes => {
                rows.push(Row::new(8213, "保留分钟数", Input).desc(&self.input[3]));
                save = "确定";
                "保留分钟数"
            }
            Page::Manage => {
                rows.push(Row::new(0, format!("默认运行 · {}", self.global), Group));
                rows.push(Row::new(
                    0,
                    format!("主屏  ·  {} × {}", self.main[0], self.main[1]),
                    Text,
                ));
                rows.push(Row::new(
                    0,
                    format!("我的虚拟屏  ·  {}", self.screens.len()),
                    Group,
                ));
                if self.screens.is_empty() {
                    rows.push(Row::new(
                        0,
                        "添加一块屏幕，即可独立打开应用或关联任务。",
                        Caption,
                    ))
                }
                for (i, s) in self.screens.iter().enumerate() {
                    let id = 200000 + 2 * i as i32;
                    rows.push(
                        Row::new(id, field(s, "name"), Text)
                            .desc(self.effective(s))
                            .icon("icon_mobile"),
                    );
                    rows.push(Row::new(
                        id + 1,
                        if s["running"] == true {
                            "预览"
                        } else {
                            "启动"
                        },
                        Button,
                    ));
                }
                rows.push(Row::new(8103, "添加虚拟屏", Button).icon("icon_add"));
                "屏幕管理"
            }
            Page::Editor => {
                rows.push(Row::new(8410, "屏幕名称", Input).desc(field(v, "name")));
                rows.push(Row::new(0, "显示参数", Group));
                rows.push(
                    Row::new(8107, "建屏参数", Text)
                        .desc(profile_label(field(v, "profile")))
                        .icon("icon_settings"),
                );
                rows.push(
                    Row::new(8411, "屏幕方向", Text)
                        .desc(ORIENTATION[num(v, "orientation").clamp(0, 2) as usize])
                        .icon("icon_mobile"),
                );
                rows.push(Row::new(
                    0,
                    format!("生效参数 · {}", self.effective(v)),
                    Caption,
                ));
                rows.push(Row::new(0, "启动与关闭", Group));
                rows.push(
                    Row::new(8412, "任务需要时自动启动", Switch(v["autoStart"] == true))
                        .icon("icon_play_arrow"),
                );
                let app = field(v, "app");
                rows.push(
                    Row::new(8413, "默认启动应用", Text)
                        .desc(if app.is_empty() { "无" } else { app })
                        .icon("icon_apps"),
                );
                if !app.is_empty() {
                    rows.push(Row::new(8414, "清除默认应用", Text).icon("icon_delete"))
                }
                rows.push(
                    Row::new(8108, "生命周期", Text)
                        .icon("icon_timer")
                        .desc(life(v)),
                );
                rows.push(Row::new(0, "高级设置", Group));
                rows.push(
                    Row::new(8415, "兼容模式", Text)
                        .icon("icon_person_check")
                        .desc(FLAGS[(num(v, "flags").clamp(-1, 2) + 1) as usize]),
                );
                rows.push(
                    Row::new(8416, "任务挂机保活", Text)
                        .icon("icon_battery_android_full")
                        .desc(KEEP[(num(v, "activityKeep").clamp(-1, 3) + 1) as usize]),
                );
                if v["running"] == true {
                    rows.push(Row::new(
                        0,
                        "显示参数和兼容模式在下次启动屏幕时生效。",
                        Caption,
                    ))
                } else if self.manager {
                    rows.push(Row::new(8417, "保存并启动", Button))
                }
                save = "保存";
                if field(v, "id").is_empty() {
                    "添加虚拟屏"
                } else {
                    "编辑虚拟屏"
                }
            }
            Page::Detail => {
                rows.push(
                    Row::new(0, field(v, "name"), Text)
                        .desc(self.effective(v))
                        .icon("icon_mobile"),
                );
                if v["running"] == true {
                    rows.push(Row::new(8404, "预览", Pair(8403)).desc("关闭"))
                } else {
                    rows.push(Row::new(8402, "启动", Button))
                }
                rows.push(Row::new(8400, "编辑虚拟屏", Text));
                rows.push(Row::new(8401, "删除虚拟屏", Text).icon("icon_delete"));
                "屏幕管理"
            }
            Page::Delete => {
                rows.push(Row::new(0, field(v, "name"), Text));
                save = "删除";
                "删除虚拟屏"
            }
            _ => unreachable!(),
        };
        (title, rows, save)
    }
    fn effective(&self, v: &Value) -> String {
        let profile = field(v, "profile");
        if profile.is_empty() {
            return self.global_profile.clone();
        }
        let (i, [mut w, mut h, dpi]) = read_profile(profile);
        if i < 2 {
            return "跟随主屏".into();
        }
        if (num(v, "orientation") == 1 && w < h) || (num(v, "orientation") == 2 && w > h) {
            std::mem::swap(&mut w, &mut h)
        }
        dimensions([w, h, dpi])
    }
    fn dialog(&self, g: &Graph, p: &mut Panel, w: f32, h: f32) {
        let (title, rows, save) = self.rows(g);
        let full = matches!(self.page, Page::Manage | Page::Editor | Page::Detail);
        let bw = if full {
            w
        } else {
            (w - 48.).clamp(144., 520.).min(w)
        };
        let header = if full { 60. } else { 72. };
        let footer = if full { 0. } else { 64. };
        let error = if self.error.is_empty() { 0. } else { 34. };
        let total: f32 = rows.iter().map(Row::height).sum();
        let bh = if full {
            h
        } else {
            (header + total + footer + error).min((h - 24.).max(1.))
        };
        let (x, y) = ((w - bw) / 2., (h - bh) / 2.);
        let area = rect(x, y, bw, bh);
        p.s.fill(area, if full { 0. } else { 28. }, p.surface);
        p.s.node(8099, area, title, false);
        if full {
            p.icon(x + 28., y + 30., 24., "icon_close", p.ink);
            p.s.node(41, rect(x, y, 56., 60.), "取消", false);
            p.text(rect(x + 64., y, bw - 136., 60.), 22., p.ink, title);
            if !save.is_empty() {
                p.s.button(
                    8106,
                    rect(x + bw - 72., y + 8., 64., 44.),
                    save,
                    p.surface,
                    p.primary,
                    15.,
                    false,
                )
            }
        } else {
            p.text(rect(x + 24., y + 4., bw - 48., header), 23., p.ink, title);
            let right = x + bw - 16.;
            let fy = y + bh - 56.;
            p.s.button(
                41,
                rect(
                    right - if save.is_empty() { 72. } else { 148. },
                    fy,
                    72.,
                    44.,
                ),
                "取消",
                p.surface,
                p.primary,
                14.,
                false,
            );
            if !save.is_empty() {
                p.s.button(
                    8106,
                    rect(right - 72., fy, 72., 44.),
                    save,
                    p.surface,
                    p.primary,
                    14.,
                    false,
                )
            }
        }
        if error > 0. {
            p.text(
                rect(x + 18., y + header, bw - 36., error),
                13.,
                if p.s.dark { 0xffb4ab } else { 0xba1a1a },
                &self.error,
            )
        }
        let view = rect(
            x + 16.,
            y + header + error,
            bw - 32.,
            (bh - header - footer - error).max(0.),
        );
        let mut top = view.y - self.clip(total, view.h);
        for row in rows {
            let height = row.height();
            let b = rect(view.x, top, view.w, height);
            top += height;
            if b.y > view.y + view.h {
                break;
            }
            if let Some(vis) = b.clip(view) {
                if vis.h >= height.min(32.) {
                    p.row(&row, b, vis)
                }
            }
        }
    }
}
impl Panel<'_> {
    fn row(&mut self, row: &Row, b: Rect, vis: Rect) {
        use Kind::*;
        let Rect { x, y, w, h } = b;
        let cy = y + h / 2.;
        let title = &row.title;
        let checked = matches!(row.kind, Choice(true) | Switch(true));
        match row.kind {
            Pair(second) => {
                for (j, (id, text)) in [(row.id, title), (second, &row.desc)]
                    .into_iter()
                    .enumerate()
                {
                    let bw = w / 2. - 3.;
                    let bx = x + (w / 2. + 3.) * j as f32;
                    let r = rect(bx, y + 6., bw, 40.);
                    self.s.fill(r, 20., self.tonal);
                    let off = if j == 0 && !row.icon.is_empty() {
                        self.icon(bx + 19., cy, 18., row.icon, self.primary);
                        16.
                    } else {
                        0.
                    };
                    self.s.label(
                        rect(bx + off, y + 6., bw - off, 40.),
                        14.,
                        self.primary,
                        text,
                    );
                    if let Some(v) = r.clip(vis) {
                        self.s.node(id, v, text, false)
                    }
                }
                return;
            }
            Button => {
                self.s.fill(rect(x, y + 6., w, 40.), 20., self.primary);
                self.s.label(rect(x, y + 6., w, 40.), 14., self.on, title);
            }
            Group => self.text(rect(x + 6., y, w - 12., h), 14., self.primary, title),
            Caption => self.text(rect(x + 6., y, w - 12., h), 12., self.sub, title),
            Input => {
                self.s.fill(rect(x, y + 8., w, h - 16.), 8., self.sub);
                self.s
                    .fill(rect(x + 1., y + 9., w - 2., h - 18.), 7., self.surface);
                let tw = title.chars().count() as f32 * 12. + 8.;
                self.s.fill(rect(x + 10., y, tw, 16.), 1., self.surface);
                self.text(rect(x + 14., y, w - 28., 16.), 12., self.sub, title);
                self.text(
                    rect(x + 14., y + 14., w - 28., h - 24.),
                    16.,
                    self.ink,
                    &row.desc,
                );
            }
            _ => {
                let mut left = x + 8.;
                let mut right = x + w - 8.;
                if matches!(row.kind, Choice(_)) {
                    self.radio(b, checked);
                    left = x + 42.
                }
                if matches!(row.kind, Switch(_)) || !row.icon.is_empty() {
                    self.s.fill(rect(x, y + 1., w, h - 2.), 14., self.tonal);
                    left = x + 14.;
                }
                if !row.icon.is_empty() {
                    self.icon(left + 10., cy, 20., row.icon, self.sub);
                    left += 34.
                }
                if matches!(row.kind, Switch(_)) {
                    right -= 64.;
                    self.toggle(x + w - 64., cy, checked)
                }
                if row.desc.is_empty() {
                    self.text(rect(left, y, right - left, h), 16., self.ink, title)
                } else {
                    self.text(
                        rect(left, cy - 23., right - left, 24.),
                        16.,
                        self.ink,
                        title,
                    );
                    self.text(
                        rect(left, cy + 1., right - left, 22.),
                        13.,
                        self.sub,
                        &row.desc,
                    );
                }
            }
        }
        if row.id != 0 {
            self.s.node(row.id, vis, title, checked)
        }
    }
}
impl TaskMenu {
    // 日志窗按原版展开尺寸显示，收起后仅保留任务日志图标。
    fn log_panel(&self, p: &mut Panel, w: f32, h: f32) {
        let bw = w.min(320.);
        let bh = (h * 0.8).min(400.);
        let x = (w - bw) / 2.;
        let y = (h - bh) / 2.;
        if self.folded {
            p.s.fill(rect(x, y, 36., 36.), 18., p.tonal);
            p.icon(x + 18., y + 18., 24., "icon_note_stack", p.ink);
            p.s.node(8300, rect(x, y, 36., 36.), "展开窗口", false);
            return;
        }
        let b = rect(x, y, bw, bh);
        p.s.fill(b, 16., p.tonal);
        p.s.node(8099, b, "任务日志", false);
        let title = rect(x + 76., y, bw - 152., 36.);
        p.s.label(title, 15., p.ink, &self.title);
        p.s.node(8310, title, "切换日志任务", false);
        for (id, dx, dy, icon, label) in [
            (8300, 24., 18., "icon_zoom_in_map", "收起窗口"),
            (8301, 56., 18., "icon_upload", "分享详细日志"),
            (8302, bw - 56., 18., "icon_delete", "清空当前任务日志"),
            (41, bw - 24., 18., "icon_close", "关闭"),
            (8304, bw - 56., bh - 54., "icon_keyboard_arrow_up", "上一项"),
            (
                8305,
                bw - 24.,
                bh - 54.,
                "icon_keyboard_arrow_down",
                "下一项",
            ),
            (8306, 22., bh - 18., "icon_pinyin", "拼音"),
            (8307, 52., bh - 18., "icon_123", "位置"),
            (8308, 86., bh - 18., "icon_match_case", "区分大小写"),
            (
                8309,
                116.,
                bh - 18.,
                "icon_regular_expression",
                "正则表达式",
            ),
        ] {
            let r = rect(x + dx - 14., y + dy - 14., 28., 28.);
            let checked = id >= 8306 && self.filters[(id - 8306) as usize];
            if id >= 8306 {
                p.s.fill(
                    r,
                    if checked { 9. } else { 14. },
                    if checked { p.primary } else { p.surface },
                )
            }
            p.icon(
                x + dx,
                y + dy,
                if id >= 8306 { 18. } else { 22. },
                icon,
                if checked { p.on } else { p.sub },
            );
            p.s.node(id, r, label, checked);
        }
        p.icon(x + bw - 18., y + bh - 18., 24., "icon_line_curve", p.sub);
        let query = rect(x + 8., y + bh - 72., bw - 82., 36.);
        p.s.fill(query, 18., p.surface);
        p.text(
            rect(query.x + 12., query.y, query.w - 46., 36.),
            14.,
            p.ink,
            if self.query.is_empty() {
                "搜索"
            } else {
                &self.query
            },
        );
        p.s.node(8303, query, "搜索", false);
        if !self.query.is_empty() {
            p.icon(
                query.x + query.w - 18.,
                query.y + 18.,
                18.,
                "icon_close",
                p.sub,
            );
            p.s.node(
                8311,
                rect(query.x + query.w - 36., query.y, 36., 36.),
                "清空搜索",
                false,
            )
        }
        p.s.fill(
            rect(x + 8., y + 36., bw - 16., (bh - 110.).max(0.)),
            16.,
            p.surface,
        );
        let list = rect(x + 16., y + 44., bw - 32., (bh - 126.).max(0.));
        self.log_list(p, list)
    }
    fn log_list(&self, p: &mut Panel, list: Rect) {
        let mut visible = Vec::new();
        let mut total = 0.;
        let mut hidden = None;
        for (i, log) in self.logs.iter().enumerate() {
            if hidden.is_some_and(|depth| log.depth > depth) {
                continue;
            }
            hidden = self.collapsed.contains(&i).then_some(log.depth);
            let indent = log.depth.min(6) as f32 * 10.;
            let available = (list.w - indent - 96.).max(48.);
            let width = (available / 14.) as usize;
            let count = log
                .title
                .split('\n')
                .map(|v| v.chars().count().max(1).div_ceil(width))
                .sum::<usize>();
            let value_count = if self.found == Some(i) && log.pos.is_some() {
                log.values.len()
            } else {
                0
            };
            let height = 30. + 20. * count as f32 + 24. * value_count as f32;
            if self.found == Some(i) && self.reveal.replace(false) {
                self.offset.set(total)
            }
            visible.push((i, total, height, indent, width));
            total += height;
        }
        let offset = self.clip(total, list.h);
        for (i, top, height, indent, width) in visible {
            let row = rect(
                list.x + indent,
                list.y + top - offset,
                list.w - indent,
                height - 2.,
            );
            if row.y >= list.y + list.h {
                break;
            }
            let Some(b) = row.clip(list) else { continue };
            let log = &self.logs[i];
            let hit = 300000 + i as i32 * 3;
            let selected = self.found == Some(i);
            p.s.fill(b, 10., if selected { p.line } else { p.tonal });
            p.s.node(hit, b, &log.title, selected);
            let cy = row.y + 24.;
            let visible = |cy: f32| cy >= list.y + 9. && cy <= list.y + list.h - 9.;
            if visible(cy) {
                let left = row.x + 18.;
                let right = row.x + row.w - 18.;
                if log.card.is_none() {
                    p.icon(left, cy, 18., "icon_content_copy", p.primary);
                    p.s.node(
                        hit + 1,
                        rect(left - 16., cy - 16., 32., 32.),
                        "复制日志内容",
                        false,
                    );
                    p.icon(right, cy, 20., "icon_draw", p.sub)
                } else {
                    if self
                        .logs
                        .get(i + 1)
                        .is_some_and(|next| next.depth > log.depth)
                    {
                        let open = !self.collapsed.contains(&i);
                        p.icon(
                            left,
                            cy,
                            20.,
                            if open {
                                "icon_keyboard_arrow_down"
                            } else {
                                "icon_keyboard_arrow_right"
                            },
                            p.primary,
                        );
                        p.s.node(
                            hit + 2,
                            rect(left - 16., cy - 16., 32., 32.),
                            if open { "收起分支" } else { "展开分支" },
                            open,
                        );
                    }
                    if log.pos.is_some() {
                        p.icon(right, cy, 20., "icon_keyboard_arrow_right", p.primary);
                        p.s.node(
                            hit + 1,
                            rect(right - 16., cy - 16., 32., 32.),
                            "定位到蓝图卡片",
                            false,
                        );
                    }
                    p.icon(
                        right - 26.,
                        cy,
                        20.,
                        if log.execute {
                            "icon_shuffle"
                        } else {
                            "icon_equal"
                        },
                        p.sub,
                    );
                }
            }
            let mut y = row.y + 4.;
            let mut running = log.running;
            for line in log.title.split('\n') {
                let chars: Vec<_> = line.chars().collect();
                for k in 0..chars.len().max(1).div_ceil(width) {
                    if visible(y + 10.) {
                        let mut text = String::new();
                        if running {
                            text.push_str("执行中 · ")
                        }
                        text.extend(&chars[k * width..((k + 1) * width).min(chars.len())]);
                        p.text(
                            rect(row.x + 36., y, row.w - 86., 20.),
                            14.,
                            if log.running { p.primary } else { p.ink },
                            &text,
                        );
                    }
                    running = false;
                    y += 20.;
                }
            }
            if visible(y + 10.) {
                let time = log
                    .pos
                    .as_ref()
                    .map_or_else(|| log.time.clone(), |pos| format!("{}  ·  {pos}", log.time));
                p.text(rect(row.x + 36., y, row.w - 86., 20.), 11., p.sub, &time)
            }
            y += 22.;
            if selected && log.pos.is_some() {
                for (label, value) in &log.values {
                    if visible(y + 12.) {
                        p.s.fill(rect(row.x + 8., y, row.w - 16., 23.), 6., p.surface);
                        let split = (row.w * 0.34).min(96.);
                        p.text(rect(row.x + 12., y, split - 4., 24.), 12., p.sub, label);
                        p.text(
                            rect(row.x + split + 12., y, row.w - split - 24., 24.),
                            12.,
                            p.ink,
                            value,
                        );
                    }
                    y += 24.;
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn open() -> (Runtime, u64) {
        let mut rt = Runtime::default();
        let id = rt.attach(1, 0, 0);
        rt.layout(id, 412., 850., 1., false, 0);
        rt.activate(id, 2000);
        (rt, id)
    }
    // 走真实窗口布局、命中和指针抬起，不直接调用按钮分支。
    fn tap(rt: &mut Runtime, id: u64, hit: i32) -> i32 {
        let scene = rt.layout(id, 412., 850., 1., false, 0).unwrap();
        let b = scene
            .nodes
            .iter()
            .rev()
            .find(|n| n.id == hit)
            .unwrap_or_else(|| panic!("缺失菜单项 {hit}"))
            .bounds;
        let (x, y) = (b.x + b.w / 2., b.y + b.h / 2.);
        assert_eq!(scene.hit(x, y), hit);
        rt.pointer(id, 0, x, y, 0.);
        rt.pointer(id, 1, x, y, 0.)
    }

    #[test]
    fn root_only_and_scrolled_menu() {
        let (mut rt, id) = open();
        assert_eq!(tap(&mut rt, id, 41), 104);
        let scene = rt.layout(id, 720., 280., 1., true, 0).unwrap();
        let first = scene.nodes.iter().find(|n| n.id == 42).unwrap();
        assert_eq!(first.bounds.x, 512.);
        assert_eq!(first.bounds.y, 52.);
        assert!(!scene.nodes.iter().any(|n| n.id == 8006));
        rt.pointer(id, 0, 600., 200., 0.);
        rt.pointer(id, 2, 600., 150., 0.);
        rt.pointer(id, 2, 600., 90., 0.);
        rt.pointer(id, 1, 600., 90., 0.);
        assert_eq!(rt.demo.graph.task_menu.offset.get(), 110.);
        rt.demo.graph.task_menu.scroll(-1000.);
        let scene = rt.layout(id, 720., 280., 1., true, 0).unwrap();
        assert!(scene.nodes.iter().any(|n| n.id == 8006));
        assert_eq!(tap(&mut rt, id, 8006), 16);
        assert!(rt.demo.menu && rt.demo.graph.task_menu.settings.debug);
        rt.back();
        tap(&mut rt, id, 41);
        rt.demo.graph.task_menu.root = false;
        let scene = rt.layout(id, 412., 850., 1., false, 0).unwrap();
        assert!(!scene.nodes.iter().any(|n| matches!(n.id, 8005 | 8006)));
        assert_eq!(rt.task_menu_click(8006), 0);
        assert!(rt.demo.graph.task_menu.settings.debug);
    }
    #[test]
    fn card_code_routes_follow_canvas_order() {
        let (mut rt, id) = open();
        rt.demo.graph.cards.get_mut(&1).unwrap().pos = [-1, 0];
        tap(&mut rt, id, 41);
        tap(&mut rt, id, 8004);
        assert_eq!(tap(&mut rt, id, 200000), 102);
        assert_eq!(rt.demo.graph.task_menu.focus, Some(1));
        assert!(!rt.demo.menu);
        tap(&mut rt, id, 41);
        assert_eq!(tap(&mut rt, id, 8003), 102);
        assert!(rt.demo.graph.task_menu.focus.is_none());
        tap(&mut rt, id, 41);
        rt.demo.graph.selected.push(1);
        assert_eq!(tap(&mut rt, id, 8002), 101);
        assert!(rt.demo.graph.selected.is_empty());
        rt.demo.graph.cards.clear();
        tap(&mut rt, id, 41);
        assert_eq!(tap(&mut rt, id, 8004), 103);
    }
    #[test]
    fn screen_draft_and_custom_validation() {
        let (mut rt, id) = open();
        for key in [41, 8005, 8102, 8105, 8107, 8205] {
            tap(&mut rt, id, key);
        }
        assert_eq!(tap(&mut rt, id, 8210), 21);
        rt.task_menu_commit("12");
        tap(&mut rt, id, 8106);
        assert_eq!(rt.demo.graph.task_menu.page, Page::Custom);
        tap(&mut rt, id, 8210);
        rt.task_menu_commit("1500");
        for key in [8106, 8108, 8203, 8213] {
            tap(&mut rt, id, key);
        }
        rt.task_menu_commit("30");
        tap(&mut rt, id, 8106);
        assert_eq!(rt.demo.graph.task_menu.settings, Settings::default());
        assert_eq!(tap(&mut rt, id, 8106), 16);
        let s = &rt.demo.graph.task_menu.settings;
        assert_eq!((s.mode, s.preview, s.life, s.minutes), (2, false, 2, 30));
        assert_eq!(read_profile(&s.profile), (5, [1500, 720, 240]));
        for key in [41, 8005, 8101] {
            tap(&mut rt, id, key);
        }
        rt.back();
        assert_eq!(rt.demo.graph.task_menu.settings.mode, 2);
    }
    #[test]
    fn named_screen_creation_and_missing_config() {
        let (mut rt, id) = open();
        for key in [41, 8005, 8103, 8410] {
            tap(&mut rt, id, key);
        }
        rt.task_menu_commit("独立测试屏");
        assert_eq!(tap(&mut rt, id, 8106), 104);
        let v: Value = serde_json::from_str(&rt.task_screen_request()).unwrap();
        assert_eq!(v["op"], "save");
        assert_eq!(v["autoStart"], true);
        rt.task_screen_result(r#"{"screens":[{"id":"A","name":"独立测试屏"}],"savedId":"A"}"#);
        assert_eq!(tap(&mut rt, id, 8106), 16);
        assert_eq!(rt.demo.graph.task_menu.settings.id, "A");
        tap(&mut rt, id, 41);
        rt.task_screen_result(r#"{"screens":[]}"#);
        tap(&mut rt, id, 8005);
        assert_eq!(tap(&mut rt, id, 8106), 107);
        assert!(rt.demo.menu);
    }
    #[test]
    fn logs_search_export_and_close() {
        let (mut rt, id) = open();
        tap(&mut rt, id, 41);
        tap(&mut rt, id, 8001);
        rt.demo.graph.task_menu.logs = vec!["ABC".into(), "测试".into(), "ABC 2".into()];
        tap(&mut rt, id, 8303);
        rt.task_menu_commit("abc");
        tap(&mut rt, id, 8305);
        assert_eq!(rt.demo.graph.task_menu.found, Some(0));
        tap(&mut rt, id, 8305);
        assert_eq!(rt.demo.graph.task_menu.found, Some(2));
        tap(&mut rt, id, 8304);
        assert_eq!(rt.demo.graph.task_menu.found, Some(0));
        assert_eq!(tap(&mut rt, id, 8301), 106);
        assert_eq!(rt.demo.graph.task_menu.log_text(), "ABC\n测试\nABC 2\n");
        tap(&mut rt, id, 8302);
        assert!(rt.demo.graph.task_menu.logs.is_empty());
        tap(&mut rt, id, 8300);
        tap(&mut rt, id, 8300);
        tap(&mut rt, id, 41);
        assert!(!rt.demo.menu);
    }

    #[test]
    fn log_branch_search_focus_and_copy() {
        let (mut rt, id) = open();
        tap(&mut rt, id, 41);
        tap(&mut rt, id, 8001);
        let rows=[
            json!({"_ttAction":true,"id":0,"title":"起点","time":"03-11 12:30:56.291","values":{},"depth":0}),
            json!({"_ttAction":true,"id":1,"title":"下游","time":"03-11 12:30:56.293","values":{"数据":"命中值"},"depth":1}),
            json!({"_ttNormal":true,"text":"普通日志内容","time":"03-11 12:30:56.295"})
        ].map(|v|LogRow::parse(v.to_string(),Some(&rt.demo.graph)));
        rt.demo.graph.task_menu.logs = Vec::from(rows);
        tap(&mut rt, id, 300002);
        assert!(!rt
            .layout(id, 412., 850., 1., false, 0)
            .unwrap()
            .nodes
            .iter()
            .any(|n| n.id == 300003));
        tap(&mut rt, id, 8307);
        tap(&mut rt, id, 8303);
        rt.task_menu_commit("0,36");
        tap(&mut rt, id, 8305);
        assert_eq!(rt.demo.graph.task_menu.found, Some(1));
        assert!(rt.demo.graph.task_menu.collapsed.is_empty());
        assert!(rt
            .layout(id, 412., 850., 1., false, 0)
            .unwrap()
            .items
            .iter()
            .any(|item| item.text == "命中值"));
        tap(&mut rt, id, 300004);
        assert_eq!(rt.demo.graph.selected, vec![1]);
        assert_eq!(tap(&mut rt, id, 300007), 112);
        assert_eq!(rt.demo.graph.task_menu.log_text(), "普通日志内容");
        assert_eq!(tap(&mut rt, id, 8301), 106);
        let text = rt.demo.graph.task_menu.log_text();
        assert!(text.contains("[03-11 12:30:56.293] [->] 下游 [命中值]"));
        assert!(!text.contains("_ttNormal"));
    }

    #[test]
    fn screen_app_picker_selects_only_launchable_packages() {
        let (mut rt, id) = open();
        for key in [41, 8005, 8103] {
            tap(&mut rt, id, key);
        }
        assert_eq!(tap(&mut rt, id, 8413), 85);
        let graph = &mut rt.demo.graph;
        let request: Value = serde_json::from_str(&graph.app_request()).unwrap();
        let data = json!({"id":request["id"],"rows":[
            {"name":"com.foo.hidden","activities":false,"label":"Hidden"},
            {"name":"com.foo.system","system":true,"activities":true,"label":"System"}
        ]});
        assert_eq!(graph.app_data(&data.to_string()), 1);
        tap(&mut rt, id, 1000);
        assert!(rt.demo.graph.apps.is_none());
        let menu = &rt.demo.graph.task_menu;
        assert_eq!(menu.editor.as_ref().unwrap()["app"], "com.foo.system");
        assert_eq!(menu.page, Page::Editor);
    }
}
