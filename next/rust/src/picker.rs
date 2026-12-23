//! 预设双列瀑布流和分组列表分别滚动。查询命中原名、拼音或首字母。
use super::{
    catalog::*,
    graph::*,
    scene::{rect, Rect, Scene},
    EDIT,
};
mod objects;
#[cfg(any(test, target_os = "android"))]
pub(crate) use objects::action_template;
pub(crate) use objects::Shared;
use objects::*;
#[derive(Default)]
pub struct Picker {
    pub target: Option<(i32, usize, usize)>,
    pub tab: usize,
    pub scope: usize,
    pub search: bool,
    pub creating: bool,
    pub offset: [f32; 2],
    limits: std::cell::Cell<[f32; 2]>,
    items: Vec<Entry>,
    sections: Vec<(u64, String)>,
    state: State,
}
impl Picker {
    // 使用布局后的真实总高度限制滚动，避免短列表产生空白或反向滑动停滞。
    fn offset_for(&self, col: usize, max: f32) -> f32 {
        let mut bounds = self.limits.get();
        bounds[col] = max.max(0.);
        self.limits.set(bounds);
        self.offset[col].min(bounds[col])
    }
    pub fn scroll(&mut self, col: usize, delta: f32) {
        if self.state.menu.is_some() || self.state.warning.is_some() {
            return;
        }
        let max = self.limits.get()[col];
        self.offset[col] = (self.offset[col].min(max) + delta).clamp(0., max)
    }
    pub fn open(&mut self) {
        self.offset = [0.; 2];
        self.creating = false;
        self.state.menu = None;
        self.state.warning = None;
        self.state.armed = None;
    }
    pub fn close(&mut self) {
        self.open();
        if let Some((_, tab, scope)) = self.target.take() {
            self.tab = tab;
            self.scope = scope;
        }
        self.search = false
    }
}
pub fn pick_id(def: usize) -> i32 {
    match CAT.cards[def].id.as_str() {
        "MANUAL_START" => 53,
        "SEND_TOAST" => 54,
        _ => 1000 + def as i32,
    }
}
impl Graph {
    pub fn groups(&self, query: &str) -> Vec<(usize, &str, Vec<usize>)> {
        let filter = self.source.and_then(|k| self.port(k));
        let mut groups = vec![];
        let mut found = vec![];
        for (i, g) in CAT.groups.iter().enumerate() {
            let mut list = vec![];
            for id in &g.items {
                let idx = index(id);
                let d = &CAT.cards[idx];
                if filter.is_some_and(|p| !d.pins.iter().any(|v| p.can_pair(v))) {
                    continue;
                }
                if query.is_empty() {
                    list.push(idx)
                } else if matches(&d.title, &d.pinyin, query) && !found.contains(&idx) {
                    found.push(idx)
                }
            }
            if !list.is_empty() {
                groups.push((i, g.title.as_str(), list))
            }
        }
        if !query.is_empty() {
            groups.push((0, "", found))
        }
        groups
    }
    pub fn choose(&mut self, hit: i32, scene: &Scene, pan: [f32; 2], zoom: f32) -> bool {
        let mut action = match hit {
            53 => Action::new(true, [0; 2]),
            54 => Action::new(false, [0; 2]),
            1000..=1241 => Action::from_def((hit - 1000) as usize),
            2000..=3999 => {
                let Some(item) = self
                    .picker
                    .items
                    .get(self.picker.row_index((hit - 2000) as usize))
                else {
                    return false;
                };
                let Some(a) = item.action(self.source.and_then(|k| self.port(k))) else {
                    return false;
                };
                a
            }
            _ => return false,
        };
        if self.source.is_some_and(|k| self.port(k).is_none()) {
            return false;
        }
        if action.definition().single
            && self
                .cards
                .values()
                .any(|a| a.definition().id == action.definition().id)
        {
            return false;
        }
        let [w, h] = action.size(false);
        let b = scene.graph;
        action.pos = self.place.take().unwrap_or_else(|| {
            Self::position(
                scene,
                (b.w - w * zoom * 0.75) * 0.5,
                (b.h - h * zoom * 0.75) * 0.5,
                pan,
                zoom,
            )
        });
        let count = self.cards.len();
        self.add(action);
        if self.cards.len() == count {
            return false;
        }
        self.popup = 0;
        self.picker.close();
        true
    }
}
// 原版分组列固定 80 dp。两列条目优先排到较短的一侧。
fn wrap(text: &str, width: f32, size: f32) -> Vec<String> {
    let mut lines = vec![];
    let mut line = String::new();
    let mut used = 0.;
    for c in text.chars() {
        let advance = if c.is_ascii() { size * 0.56 } else { size };
        if c == '\n' || used + advance > width {
            lines.push(std::mem::take(&mut line));
            used = 0.
        }
        if c != '\n' {
            line.push(c);
            used += advance
        }
    }
    if !line.is_empty() {
        lines.push(line)
    }
    lines
}
fn title(s: &mut Scene, r: Rect, c: u32, size: f32, t: &str) {
    let width = t
        .chars()
        .map(|v| if v.is_ascii() { 0.6 } else { 1. })
        .sum::<f32>()
        * size
        + 2.;
    s.label(rect(r.x, r.y, r.w.min(width), r.h), size, c, t)
}
#[allow(clippy::too_many_arguments)]
pub fn draw(
    g: &Graph,
    s: &mut Scene,
    w: f32,
    h: f32,
    input: &str,
    bg: u32,
    surface: u32,
    tonal: u32,
    primary: u32,
    ink: u32,
    sub: u32,
) {
    let p = &g.picker;
    let y = if h < 320. { 0. } else { h * 0.25 };
    let query = if p.search && !p.creating {
        input.trim()
    } else {
        ""
    };
    s.fill(rect(0., y, w, h - y), 24., surface);
    s.node(90, rect(0., y, w, h - y), "选择动作", false);
    let colors = Colors {
        bg,
        surface,
        tonal,
        primary,
        ink,
        sub,
    };
    if p.creating {
        p.draw_edit(s, w, h, input, colors);
        return;
    }
    let ty = y + 8. + if p.search { 52. } else { 0. };
    if p.search {
        let b = rect(8., y + 6., w - 16., 46.);
        s.fill(b, 16., bg);
        s.label(b, 14., ink, if input.is_empty() { "搜索" } else { input });
        s.node(EDIT, b, "搜索", false)
    }
    for (i, label) in ["预设", "任务", "变量"].iter().enumerate() {
        if p.target.is_some() && p.tab != i {
            continue;
        }
        let unit = if p.target.is_some() {
            w - 16.
        } else {
            (w - 16.) / 3.
        };
        s.button(
            80 + i as i32,
            rect(
                if p.target.is_some() {
                    8.
                } else {
                    8. + i as f32 * unit
                },
                ty,
                unit - 2.,
                40.,
            ),
            label,
            if p.tab == i { tonal } else { bg },
            primary,
            14.,
            p.tab == i,
        )
    }
    let top = ty + 48.;
    let avail = (h - top).max(0.);
    let groups = if p.tab == 0 {
        g.groups(query)
    } else if query.is_empty() {
        p.sections
            .iter()
            .enumerate()
            .map(|(i, (_, name))| (i, name.as_str(), vec![]))
            .collect()
    } else {
        vec![(0, query, vec![])]
    };
    let picked = if p.tab == 0 { g.group } else { p.scope };
    let current = groups
        .iter()
        .find(|(id, _, _)| *id == picked)
        .or(groups.first());
    let offset = p.offset_for(0, groups.len() as f32 * 44. - avail);
    for (i, (id, label, _)) in groups.iter().enumerate() {
        let yy = top + i as f32 * 44. - offset;
        if yy < top - 0.5 || yy >= h {
            continue;
        }
        let selected = current.is_some_and(|entry| entry.0 == *id);
        let label = if !query.is_empty() && p.tab == 0 {
            query
        } else {
            label
        };
        s.button(
            if *id < 28 {
                500 + *id as i32
            } else {
                4100 + *id as i32 - 28
            },
            rect(8., yy, 80., 42.),
            label,
            if selected { tonal } else { bg },
            primary,
            14.,
            selected,
        )
    }
    if p.tab != 0 {
        g.draw_objects(s, rect(96., top, w - 96., avail), query, colors);
    }
    let mut rows = vec![];
    if p.tab == 0 {
        if let Some((_, _, list)) = current {
            for &def in list {
                let d = &CAT.cards[def];
                rows.push((
                    pick_id(def),
                    d.title.as_str(),
                    d.desc.as_str(),
                    d.icon.as_str(),
                ))
            }
        }
    }
    let unit = ((w - 96.) / 2.).max(42.);
    let mut ys = [0f32; 2];
    let mut blocks = vec![];
    for (id, name, desc, icon) in rows {
        let col = usize::from(ys[0] > ys[1]);
        let titles = wrap(name, unit - 24., 14.);
        let lines = wrap(desc, unit - 24., 12.);
        let rh = (20. + titles.len().min(2) as f32 * 20. + lines.len() as f32 * 17.).max(52.);
        blocks.push((
            id,
            icon,
            titles,
            lines,
            rect(96. + unit * col as f32, ys[col], unit - 8., rh),
            name,
        ));
        ys[col] += rh + 8.;
    }
    let scroll = if p.tab == 0 {
        p.offset_for(1, ys[0].max(ys[1]) + 96. - avail)
    } else {
        0.
    };
    for (id, icon, titles, lines, mut b, name) in blocks {
        b.y += top - scroll;
        if b.y + b.h <= top || b.y >= h {
            continue;
        }
        let Some(visible) = b.clip(rect(0., top, w, avail)) else {
            continue;
        };
        s.fill(visible, 16., tonal);
        s.node(id, visible, name, false);
        if b.y >= top {
            s.label(
                rect(b.x + b.w - 44., b.y + 8., 36., 36.),
                -24.,
                if s.dark { 0x414141 } else { 0xdcdcdc },
                icon,
            )
        }
        let mut yy = b.y + 8.;
        for line in titles.iter().take(2) {
            if yy >= top {
                title(s, rect(b.x + 8., yy, b.w - 16., 20.), ink, 14., line)
            }
            yy += 20.
        }
        yy += 4.;
        for line in lines {
            if yy >= top && yy < h {
                title(s, rect(b.x + 8., yy, b.w - 16., 17.), sub, 12., &line)
            }
            yy += 17.
        }
    }
    let mut yy = h - 68.;
    for (id, name, label) in [
        (76, "add", "新增"),
        (79, "content_paste", "粘贴"),
        (75, "search", "搜索"),
    ] {
        if id != 75
            && (p.tab == 0
                || !query.is_empty()
                || (id == 76 && p.scope > 1)
                || (id == 79 && !p.can_paste()))
        {
            continue;
        }
        let b = rect(w - 68., yy, 44., 44.);
        s.fill(b, 14., if s.dark { 0x484848 } else { 0xd9d9d9 });
        s.label(rect(b.x + 10., b.y + 10., 24., 24.), -24., primary, name);
        s.node(id, b, label, false);
        yy -= 54.;
    }
    p.draw_types(s, w, h, colors);
}
