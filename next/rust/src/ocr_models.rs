//! 模型管理。磁盘操作交给平台，参数草稿、列表和对话框由 Rust 持有。
use super::{Runtime, EDIT};
use crate::scene::{rect, Rect, Scene};
use serde::Deserialize;
use serde_json::{json, Value};
use std::time::{Duration, Instant};
use unicode_segmentation::UnicodeSegmentation;

const LABELS: [&str; 3] = [
    "二值化阈值（默认 0.1）",
    "框置信度（默认 0.3）",
    "文本外扩比例（默认 1.5）",
];
const MAX: [f32; 3] = [1., 1., 10.];
const ROW: i32 = 1000;
const FIELD: i32 = 120;
const CANCEL: i32 = 50;
const APPLY: i32 = 51;
const IMPORT: i32 = 96;

#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct Model {
    id: String,
    name: String,
    description: String,
    author: String,
    date: String,
    #[serde(rename = "type")]
    kind: String,
    det_threshold: Option<f32>,
    box_score: Option<f32>,
    unclip_ratio: Option<f32>,
    labels: Option<Vec<String>>,
}
#[derive(Default)]
pub(super) struct Manager {
    rows: Vec<Model>,
    suspended: Option<Suspended>,
    request: Value,
    deletes: std::collections::HashMap<String, Instant>,
    modal: Option<usize>,
    draft: [String; 3],
    errors: [bool; 3],
    focus: Option<usize>,
    offset: f32,
    popup_offset: f32,
    limit: f32,
    reveal: bool,
    popup_height: f32,
}
// 链接打断其他编辑页时暂存输入状态，不能让检测阈值覆盖任务草稿。
struct Suspended {
    page: i32,
    text: String,
    selection: [usize; 2],
    composing: Option<[usize; 2]>,
}
impl Runtime {
    pub(crate) fn model_link(&mut self, id: u64) -> i32 {
        if self.windows.get(&id).is_none_or(|w| w.role != 0) {
            return 0;
        }
        if self.page == 7 {
            return 1;
        }
        let prev = (self.page > 1).then(|| Suspended {
            page: self.page,
            text: std::mem::take(&mut self.text),
            selection: self.selection,
            composing: self.composing.take(),
        });
        let command = self.open_ocr_models();
        self.models.suspended = prev;
        command
    }

    pub(crate) fn open_ocr_models(&mut self) -> i32 {
        self.page = 7;
        self.models = Manager::default();
        self.models.send(json!({"op":"list"}))
    }
    pub(crate) fn ocr_models_request(&self) -> String {
        self.models.request.to_string()
    }
    // 返回工具页后到达的异步结果不能再次打开界面。
    pub(crate) fn ocr_models_result(&mut self, payload: &str) -> i32 {
        #[derive(Deserialize)]
        struct ResultList {
            models: Vec<Value>,
        }
        let Ok(list) = serde_json::from_str::<ResultList>(payload) else {
            return 0;
        };
        let rows: Vec<Model> = list
            .models
            .into_iter()
            .filter_map(|o| serde_json::from_value::<Model>(o).ok())
            .filter(|m| !m.id.is_empty())
            .collect();
        self.model_options = ["OCR", "YOLO"].map(|kind| {
            rows.iter()
                .filter(|row| row.kind == kind)
                .map(|row| row.name.clone())
                .collect()
        });
        self.demo.graph.set_model_options(&self.model_options);
        if self.page != 7 {
            return 0;
        }
        let m = &mut self.models;
        let previous = m.modal.and_then(|i| m.rows.get(i)).map(|r| r.id.clone());
        m.rows = rows;
        m.deletes.clear();
        m.modal = previous.and_then(|id| m.rows.iter().position(|r| r.id == id));
        if m.modal.is_none() {
            m.focus = None
        }
        1
    }
    pub(super) fn model_back(&mut self) -> i32 {
        if self.models.modal.take().is_none() {
            if let Some(saved) = self.models.suspended.take() {
                self.page = saved.page;
                self.text = saved.text;
                self.selection = saved.selection;
                self.composing = saved.composing;
            } else {
                self.page = 1;
            }
            self.models = Manager::default();
        }
        self.models.focus = None;
        16
    }
    pub(super) fn model_action(&mut self, hit: i32) -> i32 {
        if matches!(hit, CANCEL | 24 | 57) {
            return self.model_back();
        }
        let m = &mut self.models;
        if let Some(i) = m.modal {
            let row = &m.rows[i];
            if let Some(labels) = &row.labels {
                if let Some(label) = labels.get((hit - ROW) as usize) {
                    let msg = json!({"op":"copy","text":label});
                    m.modal = None;
                    return m.send(msg);
                }
                return 0;
            }
            if hit == 56 {
                m.focus = None;
                return 16;
            }
            if hit == EDIT || (FIELD..FIELD + 3).contains(&hit) {
                let j = if hit == EDIT {
                    m.focus.unwrap_or(0)
                } else {
                    (hit - FIELD) as usize
                };
                m.focus = Some(j);
                m.reveal = true;
                let value = m.draft[j].clone();
                let n = value.encode_utf16().count();
                self.edit(value, n, n, -1, -1);
                return 22;
            }
            if hit == APPLY {
                // 三项同时校验。任何一项出错都不得写回部分配置。
                let values = m
                    .draft
                    .each_ref()
                    .map(|s| s.trim().parse::<f32>().unwrap_or(f32::NAN));
                m.errors = std::array::from_fn(|j| !(values[j] > 0. && values[j] <= MAX[j]));
                if m.errors.contains(&true) {
                    // test 使用默认正按钮，校验失败同样关闭，重开从已保存值初始化。
                    m.modal = None;
                    m.focus = None;
                    return 16;
                }
                let msg = json!({"op":"save","id":row.id,"detThreshold":values[0],"boxScore":values[1],"unclipRatio":values[2]});
                m.modal = None;
                m.focus = None;
                return m.send(msg);
            }
            return 0;
        }
        if hit == IMPORT {
            return m.send(json!({"op":"import"}));
        }
        if hit < ROW {
            return 0;
        }
        let i = ((hit - ROW) / 2) as usize;
        let Some(row) = m.rows.get(i) else { return 0 };
        if hit % 2 != 0 {
            if m.armed(&row.id) {
                m.deletes.remove(&row.id);
                return m.send(json!({"op":"delete","id":row.id}));
            }
            m.deletes.insert(row.id.clone(), Instant::now());
            return 92;
        }
        if row.labels.is_none() {
            let (Some(a), Some(b), Some(c)) = (row.det_threshold, row.box_score, row.unclip_ratio)
            else {
                return 0;
            };
            m.draft = [a, b, c].map(|v| v.to_string())
        }
        m.modal = Some(i);
        m.focus = None;
        m.errors = [false; 3];
        m.popup_offset = 0.;
        m.reveal = false;
        1
    }
}
// 文本按字形簇折行，名称与作者按原布局省略，描述完整显示。
fn wrap(text: &str, width: f32, font: f32, max: usize) -> Vec<String> {
    let mut lines = vec![String::new()];
    let mut len = 0.;
    for ch in text.graphemes(true) {
        let next = if ch.is_ascii() { font * 0.55 } else { font };
        if ch == "\n" || len + next > width {
            if lines.len() == max {
                let last = lines.last_mut().unwrap();
                for _ in 0..2 {
                    last.pop();
                }
                last.push('…');
                break;
            }
            lines.push(String::new());
            len = 0.;
            if ch == "\n" {
                continue;
            }
        }
        lines.last_mut().unwrap().push_str(ch);
        len += next
    }
    lines
}
fn left(s: &mut Scene, b: Rect, font: f32, color: u32, label: &str) {
    let w = (crate::catalog::text_width(label) * font / 12. + 3.).min(b.w.max(0.));
    if w > 0. {
        s.label(rect(b.x, b.y, w, b.h), font, color, label)
    }
}
impl Manager {
    fn send(&mut self, request: Value) -> i32 {
        self.request = request;
        91
    }
    fn armed(&self, id: &str) -> bool {
        self.deletes
            .get(id)
            .is_some_and(|t| t.elapsed() < Duration::from_secs(2))
    }
    pub(super) fn edit(&mut self, text: &str) {
        if let Some(j) = self.focus {
            if self.draft[j] != text {
                self.errors[j] = false;
                self.draft[j] = text.into()
            }
        }
    }
    pub(super) fn scroll(&mut self, dy: f32) -> i32 {
        let offset = if self.modal.is_some() {
            &mut self.popup_offset
        } else {
            &mut self.offset
        };
        *offset = (*offset + dy).clamp(0., self.limit);
        1
    }
    pub(super) fn draw(&mut self, s: &mut Scene, [w, h, f]: [f32; 3], colors: [u32; 8]) {
        let [bg, ink, sub, _, tonal, primary, _, _] = colors;
        let columns = if w > h { 4 } else { 2 };
        let bar = if w > h { 48. } else { 56. };
        let width = ((w - 8.) / columns as f32 - 8.).max(1.);
        let mut pos = [8f32; 4];
        let mut cards = Vec::new();
        for row in &self.rows {
            let col = (0..columns)
                .min_by(|&i, &j| pos[i].total_cmp(&pos[j]))
                .unwrap();
            let title = wrap(&row.name, width - 52., 16. * f, 2);
            let desc = wrap(&row.description, width - 16., 12. * f, usize::MAX);
            let header = (24. * f * title.len() as f32).max(36.);
            let height = 16. + header + (desc.len() + 1) as f32 * 16. * f;
            cards.push((
                8. + col as f32 * (width + 8.),
                pos[col],
                height,
                header,
                title,
                desc,
            ));
            pos[col] += height + 8.;
        }
        let end = pos.into_iter().fold(0f32, f32::max);
        self.limit = (end + bar + 88. - h).max(0.);
        self.offset = self.offset.min(self.limit);
        let top = (bar - self.offset).max(0.);
        s.graph = rect(0., 0., w, h);
        s.fill(s.graph, 0., bg);
        for (i, (x, y, height, head, title, desc)) in cards.into_iter().enumerate() {
            let row = &self.rows[i];
            let y = y + bar - self.offset;
            let b = rect(x, y, width, height);
            let Some(area) = b.clip(s.graph) else {
                continue;
            };
            let id = ROW + i as i32 * 2;
            s.fill(b, 16., if s.dark { 0x343338 } else { 0xe6e6e6 });
            s.node(id, area, &row.name, false);
            let mut ty = y + 8. + (head - title.len() as f32 * 24. * f) / 2.;
            for line in title {
                left(
                    s,
                    rect(x + 8., ty, width - 52., 24. * f),
                    16. * f,
                    ink,
                    &line,
                );
                ty += 24. * f
            }
            let cy = y + 8. + head / 2.;
            let delete = rect(x + width - 44., cy - 18., 36., 36.);
            let armed = self.armed(&row.id);
            let error = if s.dark { 0xffb4ab } else { 0xba2924 };
            if armed {
                s.fill(rect(delete.x + 4., cy - 14., 28., 28.), 12., error)
            }
            s.label(
                rect(delete.x + 6., cy - 12., 24., 24.),
                -24.,
                if armed {
                    if s.dark {
                        0x690005
                    } else {
                        0xffffff
                    }
                } else {
                    error
                },
                "delete",
            );
            if let Some(hit) = delete.clip(s.graph) {
                s.node(
                    id + 1,
                    hit,
                    if armed {
                        "再次点击确认删除"
                    } else {
                        "删除模型"
                    },
                    armed,
                )
            }
            let mut y = y + 8. + head;
            for line in desc {
                if y > h {
                    break;
                }
                if y + 16. * f < 0. {
                    y += 16. * f;
                    continue;
                }
                left(
                    s,
                    rect(x + 8., y, width - 16., 16. * f),
                    12. * f,
                    sub,
                    &line,
                );
                y += 16. * f
            }
            let time = format!("{}-{}", row.kind, row.date);
            // 日期右对齐，先保留大写模型名和数字的完整宽度，剩余空间才给作者。
            let units = time
                .chars()
                .map(|c| match c {
                    'A'..='Z' => 0.75,
                    '0'..='9' => 0.6,
                    '-' => 0.44,
                    _ => 1.04,
                })
                .sum::<f32>();
            let date_font = (12. * f).min((width - 20.).max(1.) / units);
            let tw = (date_font * units + 4.).min((width - 16.).max(0.));
            let aw = width - 16. - tw;
            if aw > 12. {
                left(
                    s,
                    rect(x + 8., y, aw, 16. * f),
                    12. * f,
                    sub,
                    &wrap(&row.author, aw, 12. * f, 1)[0],
                )
            }
            s.label(
                rect(x + width - 8. - tw, y, tw, 16. * f),
                date_font,
                sub,
                &time,
            )
        }
        if top > 0. {
            s.fill(rect(0., 0., w, top), 0., bg);
            s.label(
                rect(16., top - bar / 2. - 12., 24., 24.),
                -24.,
                ink,
                "arrow_back",
            );
            left(
                s,
                rect(64., top - bar, w - 72., bar),
                22. * f,
                ink,
                "模型管理",
            );
            s.node(24, rect(0., 0., 56., top), "返回上一级", false)
        }
        let fab = rect(w - 80., h - 80., 56., 56.);
        s.fill(fab, 16., tonal);
        s.label(
            rect(fab.x + 16., fab.y + 16., 24., 24.),
            -24.,
            primary,
            "add",
        );
        s.node(IMPORT, fab, "添加模型", false);
        if let Some(i) = self.modal {
            self.dialog(s, [w, h, f], colors, i)
        }
    }
}
impl Manager {
    // 窗口因输入法缩小时仅滚动内容；标题与取消、确定仍可操作。
    fn dialog(&mut self, s: &mut Scene, [w, h, f]: [f32; 3], colors: [u32; 8], i: usize) {
        let [_, ink, sub, surface, _, primary, _, grid] = colors;
        let row = &self.rows[i];
        let labels = row.labels.as_deref();
        let title = if labels.is_some() {
            "模型标签"
        } else {
            "OCR 检测参数"
        };
        for item in &mut s.items {
            let c = item.color;
            item.color = ((c & 0xfefefe) >> 1) + ((c & 0xf8f8f8) >> 3)
        }
        s.nodes.clear();
        s.node(CANCEL, rect(0., 0., w, h), "取消", false);
        let width = (w - 48.).clamp(1., 420.);
        let head = if h < 260. { 40. } else { 68. };
        let foot = if labels.is_some() {
            16.
        } else if h < 260. {
            44.
        } else {
            64.
        };
        let gap = if h < 260. { 4. } else { 16. };
        let line = 48. * f.max(1.);
        let error_line = 20. * f;
        let content = if let Some(list) = labels {
            list.len() as f32 * line
        } else {
            208. + self.errors.iter().filter(|&&e| e).count() as f32 * error_line
        };
        let height = (head + content + foot).min((h - gap * 2.).max(1.));
        let x = (w - width) / 2.;
        let y = (h - height) / 2.;
        let panel = rect(x, y, width, height);
        s.fill(panel, 28., surface);
        s.node(56, panel, title, false);
        left(
            s,
            rect(x + 24., y, width - 48., head),
            if h < 260. { 18. } else { 23. * f.min(1.2) },
            ink,
            title,
        );
        let clip = rect(
            x + 8.,
            y + head,
            width - 16.,
            (height - head - foot).max(0.),
        );
        s.graph = clip;
        self.limit = (content - clip.h).max(0.);
        // 首次聚焦和软键盘改变可见高度时，滚到当前输入框。
        if self.reveal || self.popup_height != clip.h {
            self.popup_height = clip.h;
            if let Some(j) = self.focus {
                let sy = j as f32 * 68.
                    + self.errors[..j].iter().filter(|&&e| e).count() as f32 * error_line;
                self.popup_offset = self.popup_offset.min(sy).max(sy + 68. - clip.h)
            }
            self.reveal = false;
        }
        self.popup_offset = self.popup_offset.clamp(0., self.limit);
        let mut ty = clip.y - self.popup_offset;
        if let Some(list) = labels {
            for (j, label) in list.iter().enumerate() {
                if let Some(area) = rect(clip.x, ty, clip.w, line).clip(clip) {
                    if area.h >= 18. {
                        left(
                            s,
                            rect(area.x + 16., area.y, area.w - 32., area.h),
                            16. * f,
                            ink,
                            label,
                        );
                        s.node(ROW + j as i32, area, label, false)
                    }
                }
                ty += line
            }
            return;
        }
        for (j, &hint) in LABELS.iter().enumerate() {
            let active = self.focus == Some(j);
            let error = if s.dark { 0xffb4ab } else { 0xba2924 };
            let stroke = if self.errors[j] {
                error
            } else if active {
                primary
            } else {
                sub
            };
            let size = if active { 2. } else { 1. };
            let b = rect(clip.x, ty + 8., clip.w, 56.);
            if let Some(a) = b.clip(clip).filter(|a| a.h >= 24.) {
                s.fill(a, 16., stroke);
                s.fill(
                    rect(a.x + size, a.y + size, a.w - size * 2., a.h - size * 2.),
                    16. - size,
                    surface,
                );
                let text = &self.draft[j];
                let tag_width = (crate::catalog::text_width(hint) * f + 8.).min(a.w - 24.);
                if ty >= clip.y {
                    let tag = rect(a.x + 12., a.y - 8., tag_width, 16.);
                    s.fill(tag, 0., surface);
                    s.label(tag, 12. * f.min(1.2), stroke, hint)
                }
                left(s, rect(a.x + 16., a.y, a.w - 32., a.h), 16. * f, ink, text);
                if active {
                    let cursor = (crate::catalog::text_width(text) * 1.3 * f).min(a.w - 34.);
                    s.fill(
                        rect(a.x + 16. + cursor, a.y + a.h / 2. - 10., 1.5, 20.),
                        0.,
                        primary,
                    )
                }
                s.node(
                    if active { EDIT } else { FIELD + j as i32 },
                    a,
                    hint,
                    active,
                );
            }
            ty += 68.;
            if self.errors[j] {
                if let Some(r) = rect(clip.x + 12., ty, clip.w - 24., error_line)
                    .clip(clip)
                    .filter(|b| b.h > 12.)
                {
                    let msg = format!("请输入大于 0 且不超过 {:.1} 的数值", MAX[j]);
                    left(s, r, (12. * f).min(r.w / 19.), error, &msg)
                }
                ty += error_line;
            }
        }
        let by = y + height - foot;
        for (id, label, offset) in [(57, "取消", 144.), (APPLY, "确定", 80.)] {
            let b = rect(x + width - offset, by, 64., foot.min(48.));
            s.button(id, b, label, surface, primary, 14. * f, false)
        }
        if self.limit > 0. {
            let rh = (clip.h * clip.h / content).max(4.);
            s.fill(
                rect(
                    x + width - 6.,
                    clip.y + (clip.h - rh) * self.popup_offset / self.limit,
                    2.,
                    rh,
                ),
                1.,
                grid,
            )
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ABI;
    fn manager() -> (Runtime, u64) {
        let mut r = Runtime::default();
        let id = r.attach(ABI, 0, 0);
        assert_eq!(r.open_ocr_models(), 91);
        assert_eq!(r.ocr_models_request(), r#"{"op":"list"}"#);
        let models = json!({"models":[
            {"id":"ocr","name":"中文文字识别","author":"作者","date":"12月17日","description":"识别图片中的中文和数字","type":"OCR","detThreshold":0.1,"boxScore":0.3,"unclipRatio":1.5},
            {"id":"yolo","name":"识别","type":"YOLO","labels":["人","自行车","汽车"]},
            {"id":"rec","name":"识别","type":"OCR"},
            {"id":"other","name":"示例","type":"OCR"}
        ]});
        assert_eq!(r.ocr_models_result(&models.to_string()), 1);
        (r, id)
    }
    #[test]
    fn model_choices_refresh_in_cards_and_history() {
        use crate::{catalog::index, graph::Action};
        let (mut r, _) = manager();
        for code in [
            "GET_OCR_TEXT",
            "FIND_OCR_TEXT",
            "IS_OCR_TEXT_EXIST",
            "YOLO_DETECT",
        ] {
            r.demo.graph.add(Action::from_def(index(code)));
        }
        for card in r.demo.graph.cards.values().skip(2) {
            let m = card.model.as_ref().unwrap();
            let p = m.pins.iter().find(|p| p.title == "模型").unwrap();
            if card.definition().id == "YOLO_DETECT" {
                assert_eq!(p.options, ["识别"])
            } else {
                assert_eq!(p.options, ["中文文字识别", "识别", "示例"])
            }
        }
        r.demo.graph.history(false);
        r.ocr_models_result(r#"{"models":[]}"#);
        r.demo.graph.history(true);
        assert_eq!(r.demo.graph.cards.len(), 6);
        for card in r.demo.graph.cards.values().skip(2) {
            let m = card.model.as_ref().unwrap();
            assert!(m
                .pins
                .iter()
                .find(|p| p.title == "模型")
                .unwrap()
                .options
                .is_empty());
        }
    }
    fn tap(r: &mut Runtime, id: u64, target: i32) -> i32 {
        let scene = r.layout(id, 412., 850., 1., false, 0).unwrap();
        let b = scene
            .nodes
            .iter()
            .find(|n| n.id == target)
            .unwrap_or_else(|| panic!("missing {target}"))
            .bounds;
        let x = b.x + b.w / 2.;
        let y = b.y + b.h / 2.;
        assert_eq!(scene.hit(x, y), target);
        r.pointer(id, 0, x, y, 0.);
        r.pointer(id, 1, x, y, 0.)
    }
    #[test]
    fn external_route_is_window_scoped_and_preserves_task_input() {
        let (mut r, id) = manager();
        let overlay = r.attach(ABI, 1, 0);
        r.back();
        r.page = 5;
        r.edit("函数名称".into(), 2, 3, -1, -1);
        assert_eq!(r.model_link(overlay), 0);
        assert_eq!(r.model_link(0), 0);
        assert_eq!(r.model_link(id), 91);
        assert_eq!(r.page, 7);
        assert_eq!(r.model_link(id), 1);
        r.edit("0.17".into(), 0, 0, -1, -1);
        r.back();
        assert_eq!(r.page, 5);
        assert_eq!(r.text, "函数名称");
        assert_eq!(r.selection, [2, 3]);
    }
    #[test]
    fn tool_link_and_body_are_distinct() {
        let mut r = Runtime::default();
        let id = r.attach(ABI, 0, 0);
        assert_eq!(tap(&mut r, id, 21), 1);
        for (w, h) in [(412., 850.), (850., 412.)] {
            let s = r.layout(id, w, h, 1., false, 0).unwrap();
            for hit in [95, 96] {
                let b = s.nodes.iter().find(|n| n.id == hit).unwrap().bounds;
                assert_eq!(s.hit(b.x + b.w / 2., b.y + b.h / 2.), hit);
            }
            assert_eq!(r.activate(id, 96), 93);
            assert_eq!(r.page, 1);
            assert_eq!(r.activate(id, 95), 91);
            assert_eq!(r.page, 7);
            assert_eq!(r.back(), 16);
        }
    }
    #[test]
    fn detector_draft_keeps_original_on_cancel_and_validates_together() {
        let (mut r, id) = manager();
        assert_eq!(tap(&mut r, id, ROW), 1);
        for (i, value) in ["0", "1.001", "NaN"].iter().enumerate() {
            assert_eq!(tap(&mut r, id, FIELD + i as i32), 22);
            r.edit(value.to_string(), 0, 0, -1, -1);
        }
        assert_eq!(tap(&mut r, id, APPLY), 16);
        assert_eq!(r.models.errors, [true; 3]);
        assert_eq!(r.models.request["op"], "list");
        assert!(r.models.modal.is_none());
        tap(&mut r, id, ROW);
        assert_eq!(tap(&mut r, id, 57), 16);
        tap(&mut r, id, ROW);
        assert_eq!(r.models.draft, ["0.1", "0.3", "1.5"]);
        for (i, value) in ["1", " 0.25 ", "10"].iter().enumerate() {
            assert_eq!(tap(&mut r, id, FIELD + i as i32), 22);
            r.edit(value.to_string(), 0, 0, -1, -1);
            assert_eq!(r.activate(id, 56), 16)
        }
        assert_eq!(tap(&mut r, id, APPLY), 91);
        assert_eq!(
            r.models.request,
            json!({"op":"save","id":"ocr","detThreshold":1.0,"boxScore":0.25,"unclipRatio":10.0})
        )
    }
    #[test]
    fn delete_confirmation_is_per_model_and_expires() {
        let (mut r, id) = manager();
        assert_eq!(tap(&mut r, id, ROW + 1), 92);
        assert_eq!(tap(&mut r, id, ROW + 3), 92);
        assert!(r.models.armed("ocr"));
        *r.models.deletes.get_mut("ocr").unwrap() -= Duration::from_secs(3);
        assert!(!r.models.armed("ocr"));
        assert_eq!(tap(&mut r, id, ROW + 1), 92);
        assert_eq!(tap(&mut r, id, ROW + 1), 91);
        assert_eq!(r.models.request, json!({"op":"delete","id":"ocr"}));
        assert_eq!(r.ocr_models_result(r#"{"models":[]}"#), 1);
        assert!(!r.models.armed("yolo"));
        assert_eq!(tap(&mut r, id, IMPORT), 91);
        assert_eq!(r.models.request, json!({"op":"import"}));
        assert_eq!(tap(&mut r, id, 24), 16);
        assert_eq!(r.page, 1);
        assert_eq!(r.ocr_models_result(r#"{"models":[]}"#), 0)
    }
    #[test]
    fn columns_labels_and_keyboard_viewport() {
        let (mut r, id) = manager();
        for (w, h, night, cols) in [(412., 850., false, 2), (850., 412., true, 4)] {
            let s = r.layout(id, w, h, 1., night, 0).unwrap();
            assert_eq!(
                s.nodes
                    .iter()
                    .filter(|n| n.id >= ROW && n.id % 2 == 0 && n.bounds.y < 80.)
                    .count(),
                cols
            )
        }
        assert_eq!(tap(&mut r, id, ROW + 4), 0);
        assert_eq!(tap(&mut r, id, ROW + 2), 1);
        assert_eq!(tap(&mut r, id, ROW + 1), 91);
        assert_eq!(r.models.request, json!({"op":"copy","text":"自行车"}));
        tap(&mut r, id, ROW);
        tap(&mut r, id, FIELD + 2);
        r.layout(id, 412., 850., 1., false, 0);
        let scene = r.layout(id, 800., 168., 1.2, true, 0).unwrap();
        for id in [EDIT, 57, APPLY] {
            let b = scene.nodes.iter().find(|n| n.id == id).unwrap().bounds;
            assert!(b.y >= 0. && b.y + b.h <= 168.);
            assert_eq!(scene.hit(b.x + b.w / 2., b.y + b.h / 2.), id)
        }
        assert_eq!(r.back(), 16);
        assert_eq!(r.page, 7)
    }
}
