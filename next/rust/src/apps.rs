//! 应用网格、活动和快捷方式。平台仅返回包目录，选择状态和针脚值留在 Rust。
use crate::{
    catalog::*,
    graph::*,
    scene::{rect, Rect, Scene},
    Runtime, EDIT,
};
use serde::{Deserialize, Serialize};
use std::{
    cell::Cell,
    sync::atomic::{AtomicU64, Ordering},
};

const DISPLAY_APP: i32 = 8413;
const COMMON: &str = "top.bogey.common";
const REQUEST: i32 = 85;
const SYSTEM: i32 = 110;
const CLEAR: i32 = 111;
const OK: i32 = 112;
const ROW: i32 = 1000;
static TOKEN: AtomicU64 = AtomicU64::new(1);

#[derive(Clone, Default, Deserialize)]
#[serde(default)]
struct Row {
    name: String,
    label: String,
    pinyin: String,
    system: bool,
    activities: bool,
    icon: String,
    launcher: bool,
    exported: bool,
}
#[derive(Deserialize)]
struct Response {
    id: u64,
    rows: Vec<Row>,
}
#[derive(Clone, Default, Serialize, Deserialize, PartialEq, Debug)]
struct Selected {
    pkg: String,
    classes: Vec<String>,
}
fn selected(pin: &Pin) -> Vec<Selected> {
    // 默认包含通用项的模板有一个额外 24dp 图标，主动清空后写入 []。
    if pin.value.is_empty() && pin.class() == "PinApplications" && pin.widget.get(2) == Some(&120.)
    {
        return vec![Selected {
            pkg: COMMON.into(),
            ..Default::default()
        }];
    }
    serde_json::from_str(&pin.value).unwrap_or_default()
}
pub(crate) fn growth(pin: &Pin) -> f32 {
    let base = pin.widget.get(2).map_or(36., |n| n / 2.);
    (36. + 24. * selected(pin).len().min(5) as f32 - base).max(0.)
}

#[derive(Default)]
struct List {
    rows: Vec<Row>,
    visible: Vec<usize>,
    query: String,
    offset: f32,
    limit: Cell<f32>,
}
impl List {
    fn search(&mut self, query: &str, system: bool, allow_common: bool) {
        self.offset = 0.;
        self.query = query.to_string();
        let q = query.to_lowercase();
        self.visible = self
            .rows
            .iter()
            .enumerate()
            .filter_map(|(i, r)| {
                let show = if r.name == COMMON {
                    allow_common && q.is_empty()
                } else {
                    (system || !r.system)
                        && (q.is_empty()
                            || r.name.to_lowercase().contains(&q)
                            || matches(&r.label, &r.pinyin, &q))
                };
                show.then_some(i)
            })
            .collect();
    }
    fn row(&self, hit: i32) -> Option<&Row> {
        if hit < ROW {
            return None;
        }
        self.rows
            .get(*self.visible.get(((hit - ROW) / 2) as usize)?)
    }
    fn offset(&self, total: f32, available: f32) -> f32 {
        let max = (total - available).max(0.);
        self.limit.set(max);
        self.offset.min(max)
    }
}
#[derive(Default)]
struct Detail {
    draft: Selected,
    list: List,
}
pub(crate) struct Picker {
    hit: i32,
    sub: String,
    selected: Vec<Selected>,
    system: bool,
    list: List,
    detail: Option<Detail>,
    info: Option<Row>,
    request: u64,
}
impl Picker {
    fn single(&self) -> bool {
        !self.sub.starts_with("MULTI_")
    }
    fn app_only(&self) -> bool {
        matches!(self.sub.as_str(), "SINGLE_APP" | "MULTI_APP")
    }
    fn activity_only(&self) -> bool {
        matches!(
            self.sub.as_str(),
            "SINGLE_ACTIVITY" | "SINGLE_SEND_ACTIVITY" | "SINGLE_SHORTCUT_ACTIVITY"
        )
    }
    fn kind(&self) -> &str {
        match self.sub.as_str() {
            "SINGLE_SEND_ACTIVITY" | "MULTI_APP_WITH_EXPORT_ACTIVITY" => "send",
            "SINGLE_SHORTCUT_ACTIVITY" => "shortcut",
            _ => "app",
        }
    }
    pub(crate) fn search(&mut self, text: &str) {
        if let Some(d) = self.detail.as_mut() {
            d.list.search(text, true, false)
        } else {
            let common = !self.single();
            self.list.search(text, self.system, common)
        }
    }
    pub(crate) fn scroll(&mut self, dy: f32) {
        if self.info.is_some() {
            return;
        }
        let list = if let Some(d) = self.detail.as_mut() {
            &mut d.list
        } else {
            &mut self.list
        };
        let max = list.limit.get();
        list.offset = (list.offset.min(max) + dy).clamp(0., max)
    }
    fn request(&mut self) {
        self.request = TOKEN.fetch_add(1, Ordering::Relaxed)
    }
    fn value(&self) -> String {
        serde_json::to_string(&self.selected).unwrap_or_default()
    }
    fn find(&self, pkg: &str) -> Option<&Selected> {
        self.selected.iter().find(|s| s.pkg == pkg)
    }
    fn apply(&mut self, entry: Selected) {
        if self.single() {
            self.selected.clear()
        } else {
            self.selected.retain(|s| s.pkg != entry.pkg)
        }
        if entry.pkg == COMMON {
            self.selected.insert(0, entry)
        } else {
            self.selected.push(entry)
        }
    }
}
impl Graph {
    fn app_pin(&self, hit: i32) -> Option<Pin> {
        let (i, f) = decode(hit);
        let a = self.cards.get(&i)?;
        if a.manual && uid(f) == 5 {
            let mut p = a.definition().pins.get(5)?.clone();
            p.uid = 5;
            p.value.clone_from(&a.content);
            return Some(p);
        }
        a.model
            .as_ref()?
            .pin(f)
            .filter(|p| {
                matches!(p.class(), "PinApplication" | "PinApplications")
                    && !(p.dynamic && p.title == "针脚名")
            })
            .cloned()
    }
    pub(crate) fn is_app_hit(&self, hit: i32) -> bool {
        let (_, f) = decode(hit);
        (f >= 65536 || f % 8 == VALUE) && self.app_pin(hit).is_some()
    }
    fn write_apps(&mut self, hit: i32, value: String) {
        let (i, f) = decode(hit);
        self.update(i, |a| {
            if a.manual {
                a.content = value
            } else if let Some(p) = a.model.as_mut().and_then(|m| m.pin_mut(f)) {
                p.value = value
            }
        })
    }
    pub(crate) fn app_request(&self) -> String {
        let Some(p) = &self.apps else {
            return String::new();
        };
        let pkg = p.detail.as_ref().map_or("", |d| d.draft.pkg.as_str());
        serde_json::json!({"id":p.request,"pkg":pkg,"kind":p.kind()}).to_string()
    }
    // 确认仍然是同一轮查询再回填，避免被旧包列表或已关闭的活动窗口覆盖。
    pub(crate) fn app_data(&mut self, json: &str) -> i32 {
        let Some(p) = self.apps.as_mut() else {
            return 0;
        };
        let Ok(Response { id, mut rows }) = serde_json::from_str::<Response>(json) else {
            return 0;
        };
        if id == 0 || id != p.request {
            return 0;
        }
        p.request = 0;
        if let Some(d) = p.detail.as_mut() {
            rows.sort_by_key(|r| {
                if d.draft.classes.contains(&r.name) {
                    0
                } else if r.launcher {
                    1
                } else if r.exported {
                    2
                } else {
                    3
                }
            });
            d.list.rows = rows;
            d.list.search(&d.list.query.clone(), true, false);
        } else {
            if !p.single() {
                rows.insert(
                    0,
                    Row {
                        name: COMMON.into(),
                        label: "通用".into(),
                        ..Default::default()
                    },
                )
            }
            if p.hit == DISPLAY_APP {
                rows.retain(|r| r.activities);
                rows.sort_by_cached_key(|r| r.label.to_lowercase())
            } else {
                rows.sort_by_key(|r| p.find(&r.name).is_none());
            }
            p.list.rows = rows;
            p.search(&p.list.query.clone());
        }
        1
    }
    pub(crate) fn app_long(&mut self, hit: i32) -> i32 {
        let Some(p) = &mut self.apps else { return 0 };
        if p.detail.is_some() || hit < ROW || hit % 2 != 0 {
            return 0;
        }
        let Some(r) = p.list.row(hit).filter(|r| r.name != COMMON) else {
            return 0;
        };
        p.info = Some(r.clone());
        16
    }
}
impl Runtime {
    // ScreenEditor 只选一个包，默认包含系统应用，点选立即回填屏幕草稿。
    pub(crate) fn open_display_app(&mut self) -> i32 {
        let mut p = Picker {
            hit: DISPLAY_APP,
            sub: "SINGLE_APP".into(),
            selected: vec![],
            system: true,
            list: List::default(),
            detail: None,
            info: None,
            request: 0,
        };
        p.request();
        self.demo.graph.apps = Some(p);
        self.demo.graph.popup = REQUEST;
        self.edit(String::new(), 0, 0, -1, -1);
        REQUEST
    }
    pub(crate) fn open_apps(&mut self, hit: i32) -> i32 {
        let g = &mut self.demo.graph;
        let Some(pin) = g.app_pin(hit) else { return 0 };
        let mut p = Picker {
            hit,
            sub: pin.kind.rsplit('/').next().unwrap_or_default().into(),
            selected: selected(&pin),
            system: false,
            list: List::default(),
            detail: None,
            info: None,
            request: 0,
        };
        let (_, f) = decode(hit);
        if f >= 65536 {
            let i = (f % 8) as usize;
            if i >= p.selected.len() {
                return 0;
            }
            p.selected.remove(i);
            g.write_apps(hit, p.value());
            return 1;
        }
        p.request();
        g.apps = Some(p);
        g.popup = REQUEST;
        self.edit(String::new(), 0, 0, -1, -1);
        REQUEST
    }
    pub(crate) fn app_action(&mut self, hit: i32) -> i32 {
        let g = &mut self.demo.graph;
        let Some(p) = g.apps.as_mut() else { return 0 };
        if p.info.is_some() {
            if matches!(hit, 50 | OK) {
                p.info = None;
                return 1;
            }
            return 0;
        }
        match hit {
            EDIT => 86,
            CLEAR => {
                self.edit(String::new(), 0, 0, -1, -1);
                86
            }
            SYSTEM if p.detail.is_none() => {
                p.system = !p.system;
                p.search(&self.text);
                1
            }
            50 | OK => {
                if let Some(d) = p.detail.take() {
                    p.request = 0;
                    let commit = hit == OK && !d.draft.classes.is_empty();
                    if commit {
                        p.apply(d.draft)
                    }
                    let value = p.value();
                    let k = p.hit;
                    let query = p.list.query.clone();
                    let offset = p.list.offset;
                    if commit {
                        g.write_apps(k, value)
                    }
                    let n = query.encode_utf16().count();
                    self.edit(query, n, n, -1, -1);
                    if let Some(p) = self.demo.graph.apps.as_mut() {
                        p.list.offset = offset
                    }
                } else {
                    g.apps = None;
                    g.popup = 0;
                }
                16
            }
            ROW.. => {
                let single = p.single();
                if let Some(d) = p.detail.as_mut() {
                    let Some(row) = d.list.row(hit) else { return 0 };
                    let classes = &mut d.draft.classes;
                    if classes.contains(&row.name) {
                        classes.retain(|x| x != &row.name)
                    } else {
                        if single {
                            classes.clear()
                        }
                        classes.push(row.name.clone())
                    }
                    return 1;
                }
                let Some(row) = p.list.row(hit) else { return 0 };
                let pkg = row.name.clone();
                if p.hit == DISPLAY_APP {
                    let result = g.task_menu.display_app(&pkg);
                    g.apps = None;
                    g.popup = 0;
                    return result;
                }
                if hit % 2 == 1 {
                    if p.app_only() || !row.activities {
                        return 0;
                    }
                    let draft = p.find(&pkg).cloned().unwrap_or_else(|| Selected {
                        pkg,
                        ..Default::default()
                    });
                    p.detail = Some(Detail {
                        draft,
                        ..Default::default()
                    });
                    p.request();
                    self.edit(String::new(), 0, 0, -1, -1);
                    return REQUEST;
                }
                if p.find(&pkg).is_some() {
                    p.selected.retain(|s| s.pkg != pkg)
                } else if !p.activity_only() {
                    p.apply(Selected {
                        pkg,
                        ..Default::default()
                    })
                } else {
                    return 1;
                }
                let value = p.value();
                let k = p.hit;
                g.write_apps(k, value);
                1
            }
            _ => 0,
        }
    }
}

// 应用针脚使用整组图标，最多显示五项。通用被选中时，其余包表示排除项。
pub(crate) fn draw_value(
    s: &mut Scene,
    id: i32,
    p: &Pin,
    b: Rect,
    z: f32,
    [fg, bg, text]: [u32; 3],
) {
    let values = selected(p);
    let exclude = values.iter().any(|v| v.pkg == COMMON);
    for (i, v) in values.iter().take(5).enumerate() {
        let x = b.x + i as f32 * 24. * z;
        let y = b.y + b.h / 2. - 12. * z;
        let icon = rect(x, y, 24. * z, 24. * z);
        let more = values.len() > 5 && i == 4;
        if more {
            s.label(icon, -24. * z, text, "more_horiz")
        } else {
            s.label(icon, -24. * z, fg, &format!("app:{}", v.pkg));
            s.node(
                key(id, component(p.uid, i)),
                icon,
                &format!("移除 {}", v.pkg),
                false,
            );
            if exclude && v.pkg != COMMON {
                s.label(rect(x, y, 12. * z, 12. * z), -12. * z, fg, "icon_cancel");
            }
        }
        let n = if more {
            values.len() - 4
        } else {
            v.classes.len()
        };
        if n > 0 {
            let badge = rect(x + 12. * z, y + 12. * z, 13. * z, 13. * z);
            s.fill(badge, 7. * z, fg);
            s.label(badge, 9. * z, bg, &n.to_string())
        }
    }
    let x = b.x + b.w - 36. * z;
    let y = b.y + (b.h - 36. * z) * 0.5;
    s.fill(
        rect(x + 4. * z, y + 4. * z, 28. * z, 28. * z),
        14. * z,
        text,
    );
    s.fill(rect(x + 5. * z, y + 5. * z, 26. * z, 26. * z), 13. * z, bg);
    s.label(
        rect(x + 6. * z, y + 6. * z, 24. * z, 24. * z),
        -24. * z,
        text,
        "apps",
    );
    s.node(
        key(id, field(p.uid, VALUE)),
        rect(x, y, 36. * z, 36. * z),
        "选择应用",
        false,
    )
}

#[derive(Clone, Copy)]
struct Colors {
    surface: u32,
    tonal: u32,
    primary: u32,
    on: u32,
    ink: u32,
}
fn search_box(s: &mut Scene, b: Rect, q: &str, hint: &str, c: Colors) {
    s.fill(b, 16., c.ink);
    s.fill(rect(b.x + 1., b.y + 1., b.w - 2., b.h - 2.), 15., c.surface);
    s.label(
        rect(b.x + 12., b.y + 14., 24., 24.),
        -24.,
        c.primary,
        "icon_search",
    );
    let label = if q.is_empty() { hint } else { q };
    let width = label
        .chars()
        .map(|ch| if ch.is_ascii() { 8. } else { 15. })
        .sum::<f32>();
    s.label(
        rect(b.x + 44., b.y, (b.w - 84.).max(1.).min(width + 2.), b.h),
        15.,
        c.ink,
        label,
    );
    s.node(EDIT, b, hint, false);
    if !q.is_empty() {
        s.label(
            rect(b.x + b.w - 34., b.y + 14., 24., 24.),
            -22.,
            c.ink,
            "icon_cancel",
        );
        s.node(CLEAR, rect(b.x + b.w - 44., b.y, 44., b.h), "清空", false)
    }
}
impl Graph {
    pub(crate) fn draw_apps(
        &self,
        s: &mut Scene,
        input: &str,
        [surface, tonal, primary, on, ink]: [u32; 5],
    ) -> bool {
        let Some(p) = &self.apps else { return false };
        let c = Colors {
            surface,
            tonal,
            primary,
            on,
            ink,
        };
        let (w, h) = (s.graph.w, s.graph.h);
        let landscape = w > h;
        let y = h * if landscape { 0.08 } else { 0.20 };
        let sheet = rect(0., y, w, h - y);
        s.fill(sheet, 24., surface);
        s.fill(rect(0., y + 26., w, h - y - 26.), 0., surface);
        s.node(90, sheet, "选择应用", false);
        s.fill(rect(w / 2. - 16., y + 9., 32., 4.), 2., ink);
        let inline = landscape && w >= 480.;
        let sy = y + 22.;
        let ty = if inline { sy } else { sy + 52. };
        let search = if p.detail.is_some() {
            &p.list.query
        } else {
            input
        };
        search_box(
            s,
            rect(12., sy, w - if inline { 268. } else { 24. }, 52.),
            search,
            "搜索应用名称或包名",
            c,
        );
        let total = p
            .list
            .visible
            .iter()
            .filter(|&&i| p.list.rows[i].name != COMMON)
            .count();
        let cx = if inline { w - 254. } else { 14. };
        s.label(
            rect(cx, ty, 100., 48.),
            14.,
            ink,
            &format!("{total} 个应用"),
        );
        s.label(rect(w - 169., ty, 98., 48.), 14., ink, "显示系统应用");
        s.fill(
            rect(w - 66., ty + 8., 52., 32.),
            16.,
            if p.system { primary } else { tonal },
        );
        let knob = if p.system {
            rect(w - 42., ty + 12., 24., 24.)
        } else {
            rect(w - 58., ty + 16., 16., 16.)
        };
        s.fill(knob, 12., if p.system { on } else { ink });
        s.node(
            SYSTEM,
            rect(w - 170., ty, 162., 48.),
            "显示系统应用",
            p.system,
        );
        let area = rect(8., ty + 54., w - 8., (h - ty - 54.).max(0.));
        p.draw_grid(s, area, if landscape { 6 } else { 3 }, c);
        if let Some(info) = &p.info {
            let width = (w - 40.).min(440.);
            let x = (w - width) * 0.5;
            let y = (h - 170.) * 0.5;
            s.nodes.clear();
            s.node(50, s.graph, "关闭", false);
            let b = rect(x, y, width, 170.);
            s.fill(b, 24., surface);
            s.node(90, b, &info.label, false);
            s.label(
                rect(x + 16., y + 14., width - 32., 46.),
                20.,
                ink,
                &info.label,
            );
            s.label(
                rect(x + 16., y + 60., width - 32., 44.),
                14.,
                ink,
                &info.name,
            );
            s.button(
                OK,
                rect(x + width - 96., y + 112., 76., 44.),
                "关闭",
                surface,
                primary,
                14.,
                false,
            )
        } else if let Some(d) = &p.detail {
            d.draw(s, input, c)
        }
        true
    }
}
impl Picker {
    // 横屏六列、竖屏三列；列表滚动边界由当前筛选结果计算。
    fn draw_grid(&self, s: &mut Scene, area: Rect, cols: usize, c: Colors) {
        let list = &self.list;
        if list.visible.is_empty() && self.request == 0 {
            s.label(area, 16., c.ink, "没有匹配的应用");
            return;
        }
        let common = self.find(COMMON).is_some();
        let stride = area.w / cols as f32;
        let offset = list.offset(list.visible.len().div_ceil(cols) as f32 * 132., area.h);
        for (i, &row) in list.visible.iter().enumerate() {
            let item = &list.rows[row];
            let x = area.x + (i % cols) as f32 * stride;
            let y = area.y + (i / cols) as f32 * 132. - offset;
            if y >= area.y + area.h {
                break;
            }
            let w = stride - 8.;
            let Some(b) = rect(x, y, w, 124.).clip(area) else {
                continue;
            };
            let value = self.find(&item.name);
            let checked = value.is_some();
            let id = ROW + i as i32 * 2;
            s.fill(b, 16., c.tonal);
            s.node(id, b, &format!("{} {}", item.label, item.name), checked);
            let size = 64f32.min(w - 8.);
            if y + 8. >= area.y {
                s.label(
                    rect(x + (w - size) / 2., y + 8., size, size),
                    -size,
                    c.primary,
                    &format!("app:{}", item.name),
                )
            }
            if y + 78. >= area.y {
                s.label(rect(x + 6., y + 78., w - 12., 21.), 14., c.ink, &item.label)
            }
            if y + 101. >= area.y {
                let max = ((w - 12.) / 6.).max(1.) as usize;
                let label = if item.name.chars().count() > max {
                    format!(
                        "…{}",
                        item.name
                            .chars()
                            .skip(item.name.chars().count() - max + 1)
                            .collect::<String>()
                    )
                } else {
                    item.name.clone()
                };
                s.label(rect(x + 6., y + 101., w - 12., 17.), 11., c.ink, &label)
            }
            if y < area.y {
                continue;
            }
            if checked {
                s.label(
                    rect(x + w - 28., y + 6., 22., 22.),
                    -22.,
                    c.primary,
                    if common && item.name != COMMON {
                        "icon_cancel"
                    } else {
                        "icon_check_circle"
                    },
                )
            }
            if item.activities && !self.app_only() {
                let btn = rect(x + 3., y + 3., 32., 32.);
                s.fill(btn, 16., c.surface);
                let n = value.map_or(0, |v| v.classes.len());
                if n == 0 {
                    s.label(
                        rect(x + 7., y + 7., 24., 24.),
                        -24.,
                        c.primary,
                        "more_horiz",
                    )
                } else {
                    s.label(btn, 14., c.primary, &n.to_string())
                }
                let label = if n == 0 {
                    "选择应用活动".into()
                } else {
                    format!("选择应用活动，已选 {n} 项")
                };
                s.node(id + 1, rect(x, y, 38., 38.), &label, false)
            }
        }
    }
}
impl Detail {
    fn draw(&self, s: &mut Scene, input: &str, c: Colors) {
        let width = (s.graph.w - 40.).min(560.);
        let height = (s.graph.h - 32.).min(188. + self.list.visible.len() as f32 * 74.);
        let x = (s.graph.w - width) / 2.;
        let y = (s.graph.h - height) / 2.;
        let panel = rect(x, y, width, height);
        s.nodes.clear();
        s.node(50, s.graph, "取消", false);
        s.node(90, panel, "选择活动", false);
        s.fill(panel, 26., c.surface);
        s.label(
            rect(x + 16., y + 8., width - 32., 44.),
            20.,
            c.ink,
            "选择活动",
        );
        search_box(
            s,
            rect(x + 16., y + 56., width - 32., 52.),
            input,
            "搜索活动",
            c,
        );
        let area = rect(x + 16., y + 116., width - 32., (height - 178.).max(0.));
        let offset = self
            .list
            .offset(self.list.visible.len() as f32 * 74., area.h);
        for (i, &idx) in self.list.visible.iter().enumerate() {
            let row = &self.list.rows[idx];
            let yy = area.y + i as f32 * 74. - offset;
            if yy >= area.y + area.h {
                break;
            }
            let Some(b) = rect(area.x, yy, area.w, 70.).clip(area) else {
                continue;
            };
            let selected = self.draft.classes.contains(&row.name);
            s.fill(b, 12., c.tonal);
            s.node(
                ROW + i as i32 * 2,
                b,
                &format!("{} {}", row.label, row.name),
                selected,
            );
            if yy >= area.y && yy + 44. <= area.y + area.h {
                if !row.icon.is_empty() {
                    s.label(
                        rect(b.x + 8., yy + 15., 36., 36.),
                        -36.,
                        c.primary,
                        &format!("app:{}", row.icon),
                    )
                }
                s.label(
                    rect(b.x + 48., yy + 5., b.w - 138., 28.),
                    15.,
                    c.ink,
                    &row.label,
                );
                let label = if row.launcher {
                    "启动项"
                } else if row.exported {
                    "已导出"
                } else {
                    "未导出"
                };
                let badge = rect(b.x + b.w - 86., yy + 8., 56., 22.);
                s.fill(badge, 11., if row.launcher { c.primary } else { c.surface });
                s.label(badge, 12., if row.launcher { c.on } else { c.ink }, label);
                if selected {
                    s.label(
                        rect(b.x + b.w - 26., yy + 8., 20., 20.),
                        -20.,
                        c.primary,
                        "icon_check_circle",
                    )
                }
            }
            if yy + 36. >= area.y && yy + 62. <= area.y + area.h {
                s.label(
                    rect(b.x + 48., yy + 36., b.w - 56., 24.),
                    12.,
                    c.ink,
                    &row.name,
                )
            }
        }
        for (id, dx, label) in [(50, 170., "取消"), (OK, 90., "确定")] {
            s.button(
                id,
                rect(x + width - dx, y + height - 54., 72., 44.),
                label,
                c.surface,
                c.primary,
                14.,
                false,
            )
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{json, Value};
    fn setup(action: &str) -> (Runtime, i32) {
        let mut rt = Runtime {
            page: 4,
            ..Default::default()
        };
        let a = Action::from_def(index(action));
        let uid = a
            .definition()
            .pins
            .iter()
            .position(|p| matches!(p.class(), "PinApplication" | "PinApplications") && !p.out)
            .unwrap() as i32;
        rt.demo.graph.add(a);
        let hit = key(0, field(uid, VALUE));
        assert!(rt.demo.graph.is_app_hit(hit));
        assert_eq!(rt.open_apps(hit), REQUEST);
        (rt, hit)
    }
    fn request(rt: &Runtime) -> Value {
        serde_json::from_str(&rt.demo.graph.app_request()).unwrap()
    }
    fn reply(rt: &mut Runtime, rows: Value) {
        let data = json!({"id":request(rt)["id"],"rows":rows});
        assert_eq!(rt.demo.graph.app_data(&data.to_string()), 1);
    }
    fn packages(rt: &mut Runtime) {
        reply(
            rt,
            json!([
                {"name":"test.alpha","label":"测试","pinyin":"ce,shi","activities":true},
                {"name":"test.beta","label":"Beta","activities":true},
                {"name":"android","label":"系统","system":true}
            ]),
        )
    }
    fn activities(rt: &mut Runtime) {
        reply(
            rt,
            json!([
                {"name":"Hidden","label":"隐藏"},
                {"name":"Send","label":"发送","exported":true},
                {"name":"Launcher","label":"启动","exported":true,"launcher":true}
            ]),
        )
    }
    fn pin(rt: &Runtime, hit: i32) -> Vec<Selected> {
        selected(&rt.demo.graph.app_pin(hit).unwrap())
    }
    fn layout(rt: &Runtime, w: f32, h: f32) -> Scene {
        let mut s = Scene {
            graph: rect(0., 0., w, h),
            ..Default::default()
        };
        assert!(rt.demo.graph.draw_apps(&mut s, &rt.text, [1, 2, 3, 4, 5]));
        s
    }
    #[test]
    fn search_includes_system_and_stale_results_are_rejected() {
        let (mut rt, hit) = setup("OPEN_APP");
        let stale = request(&rt);
        packages(&mut rt);
        assert_eq!(rt.demo.graph.apps.as_ref().unwrap().list.visible.len(), 2);
        rt.app_action(SYSTEM);
        assert_eq!(rt.demo.graph.apps.as_ref().unwrap().list.visible.len(), 3);
        rt.edit("cs".into(), 2, 2, -1, -1);
        assert_eq!(rt.demo.graph.apps.as_ref().unwrap().list.visible, vec![0]);
        assert_eq!(rt.demo.graph.app_long(ROW), 16);
        assert!(pin(&rt, hit).is_empty());
        rt.app_action(OK);
        rt.app_action(ROW);
        assert_eq!(pin(&rt, hit)[0].pkg, "test.alpha");
        rt.app_action(CLEAR);
        rt.app_action(ROW + 2);
        assert_eq!(pin(&rt, hit)[0].pkg, "test.beta");
        rt.app_action(50);
        rt.open_apps(hit);
        assert_eq!(
            rt.demo
                .graph
                .app_data(&json!({"id":stale["id"],"rows":[]}).to_string()),
            0
        );
        packages(&mut rt);
        assert_eq!(
            rt.demo
                .graph
                .apps
                .as_ref()
                .unwrap()
                .list
                .row(ROW)
                .unwrap()
                .name,
            "test.beta"
        );
    }
    #[test]
    fn activity_only_requires_confirmation_and_cancellation_restores_search() {
        for (action, kind) in [("SHARE_TO", "send"), ("OPEN_SHORTCUT", "shortcut")] {
            let (mut rt, hit) = setup(action);
            assert_eq!(request(&rt)["kind"], kind);
            packages(&mut rt);
            rt.app_action(ROW);
            assert!(pin(&rt, hit).is_empty());
            rt.edit("alpha".into(), 5, 5, -1, -1);
            assert_eq!(rt.app_action(ROW + 1), REQUEST);
            assert_eq!(request(&rt)["pkg"], "test.alpha");
            activities(&mut rt);
            rt.app_action(ROW);
            rt.app_action(50);
            assert!(pin(&rt, hit).is_empty());
            assert_eq!(rt.text, "alpha");
            rt.app_action(ROW + 1);
            activities(&mut rt);
            rt.app_action(ROW);
            rt.app_action(ROW + 2);
            rt.app_action(OK);
            assert_eq!(pin(&rt, hit)[0].classes, ["Send"]);
            rt.app_action(50);
            rt.demo.graph.history(false);
            assert!(pin(&rt, hit).is_empty())
        }
    }
    #[test]
    fn multi_common_exclusions_and_icon_removal() {
        for name in ["APPLICATION_START", "MANUAL_START"] {
            let (mut rt, hit) = setup(name);
            assert_eq!(pin(&rt, hit)[0].pkg, COMMON);
            packages(&mut rt);
            rt.app_action(ROW + 3);
            activities(&mut rt);
            rt.app_action(ROW);
            rt.app_action(ROW + 4);
            rt.app_action(OK);
            let selected = pin(&rt, hit);
            assert_eq!(selected[1].classes, ["Launcher", "Hidden"]);
            rt.app_action(50);
            let remove = key(0, component(uid(decode(hit).1), 0));
            assert_eq!(rt.open_apps(remove), 1);
            assert_eq!(pin(&rt, hit)[0].pkg, "test.alpha");
            rt.open_apps(remove);
            assert!(pin(&rt, hit).is_empty());
            rt.demo.graph.history(false);
            assert_eq!(pin(&rt, hit)[0].pkg, "test.alpha")
        }
    }
    #[test]
    fn orientation_grid_and_scroll_are_bounded() {
        let (mut rt, _) = setup("WAIT_FREEFORM");
        reply(
            &mut rt,
            Value::Array(
                (0..60)
                    .map(|n| json!({"name":n.to_string(),"activities":true}))
                    .collect(),
            ),
        );
        for (w, h, cols) in [(400., 810., 3), (810., 400., 6)] {
            let scene = layout(&rt, w, h);
            let first = scene.nodes.iter().find(|n| n.id == ROW).unwrap().bounds;
            assert_eq!(
                scene
                    .nodes
                    .iter()
                    .filter(|n| n.id >= ROW && n.bounds.y == first.y)
                    .count(),
                cols
            );
            assert!(!scene.nodes.iter().any(|n| n.id == ROW + 1));
            let p = rt.demo.graph.apps.as_mut().unwrap();
            p.scroll(100000.);
            assert_eq!(p.list.offset, p.list.limit.get());
            p.scroll(-100000.);
        }
    }
}
