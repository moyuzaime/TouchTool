//! P0 纯 Rust 状态与场景。平台只传入尺寸、输入和系统能力。
// 非 Android 主机只构建测试和预览，不导出 JNI 入口。
#![cfg_attr(not(target_os = "android"), allow(dead_code))]
#[cfg(target_os = "android")]
mod android;
mod apps;
mod arrange;
mod blueprint;
mod catalog;
mod editors;
mod execution;
mod expanded;
mod gamepad;
mod links;
#[cfg(any(test, target_os = "android"))]
mod ocr;
mod ocr_models;
mod overview;
mod persistence;
mod picker;
mod recognition;
mod screen_picker;
mod shortcut;
mod task_menu;
mod triggers;
use catalog::*;
#[cfg(test)]
mod blueprint_tests;
mod graph;
use graph::*;
#[cfg(target_os = "android")]
mod gpu;
mod scene;
#[cfg(test)]
use scene::Rect;
use scene::Scene;
use std::{collections::HashMap, time::Instant};
use unicode_segmentation::UnicodeSegmentation;

const ABI: i32 = 1;
const START: i32 = 1;
const FLOAT: i32 = 2;
const EDIT: i32 = 3;
const RESET: i32 = 4;
const MODE: i32 = 5;
const THEME: i32 = 6;

#[derive(Default)]
struct Runtime {
    models: ocr_models::Manager,
    picker_shared: picker::Shared,
    demo: blueprint::Editor,
    documents: HashMap<usize, Graph>,
    model_options: [Vec<String>; 2],
    page: i32,
    group: usize,
    tasks: Vec<(String, bool)>,
    current: usize,
    editing: Option<usize>,
    serial: u64,
    windows: HashMap<u64, Window>,
    started: Option<Instant>,
    runs: u64,
    text: String,
    selection: [usize; 2],
    composing: Option<[usize; 2]>,
    pan: [f32; 2],
    zoom: f32,
    overview_floor: f32,
    execution: execution::Execution,
    triggers: triggers::Triggers,
    pub(crate) log_float: task_menu::TaskMenu,
    selected: usize,
    software: bool,
    dark: Option<bool>,
    overlays: bool,
    llm_summary: String,
    feedback_open: bool,
    gesture_trace: bool,
}
struct Window {
    role: i32,
    display: i32,
    scene: Scene,
    drag: Option<Gesture>,
}
#[derive(Clone, Copy)]
struct Gesture {
    start: [f32; 2],
    origin: [f32; 2],
    scale: f32,
    span: f32,
    hit: i32,
    moved: bool,
    pointer: [f32; 2],
}

impl Runtime {
    // 代次单调增长，即使同一显示器重建也不复用旧窗口。
    fn attach(&mut self, abi: i32, role: i32, display: i32) -> u64 {
        if abi != ABI || !(0..=2).contains(&role) {
            return 0;
        }
        if self.serial == 0 {
            self.overview_floor = 0.;
            self.zoom = 1.;
            self.restore_tasks();
        }
        self.serial += 1;
        self.windows.insert(
            self.serial,
            Window {
                role,
                display,
                scene: Scene::default(),
                drag: None,
            },
        );
        self.serial
    }
    fn detach(&mut self, id: u64) -> bool {
        self.windows.remove(&id).is_some()
    }
    // 计时由服务生命周期控制，页面和浮层只观察同一实例。
    fn running(&mut self, on: bool) {
        if on && self.started.is_none() {
            self.runs += 1;
            self.started = Some(Instant::now())
        }
        if !on {
            self.started = None;
            self.overlays = false;
        }
    }
    // UTF-16 的选区向字形簇边界扩展，避免截断代理对和组合字符。
    fn edit(&mut self, input: String, start: usize, end: usize, cs: i32, ce: i32) {
        let (mut n, mut left, mut right) = (0, 0, None);
        for g in input.graphemes(true) {
            if n <= start.min(end) {
                left = n
            }
            if n >= start.max(end) && right.is_none() {
                right = Some(n)
            }
            n += g.encode_utf16().count();
        }
        if start.min(end) >= n {
            left = n
        }
        let right = right.unwrap_or(n);
        self.selection = if start == end {
            [left, left]
        } else if start < end {
            [left, right]
        } else {
            [right, left]
        };
        self.composing =
            (cs >= 0 && ce >= cs && ce as usize <= n).then_some([cs as usize, ce as usize]);
        if self.page == 4 && self.task_menu_editing() {
            self.task_menu_commit(&input);
            self.text = input;
            return;
        }
        if self.page == 7 {
            self.models.edit(&input);
            self.text = input;
            return;
        }
        if self.page == 4 && self.demo.graph.popup == 45 {
            self.demo.graph.picker.offset = [0.; 2]
        }
        if let Some(p) = self.demo.graph.apps.as_mut() {
            p.search(&input);
        }
        if let Some(p) = self.demo.graph.gamepad.as_mut() {
            p.edit(&input);
        }
        if let Some(p) = self.demo.graph.icons.as_mut() {
            p.filter(&input)
        }
        if let Some(q) = self.demo.graph.fields.multi.as_mut() {
            q.clone_from(&input);
            self.demo.graph.options_offset = 0.;
        }
        self.text = input;
        self.expanded_changed();
    }
    // 蓝图和编辑框回到任务列表，验证页回到工具。
    fn back(&mut self) -> i32 {
        if self.page == 7 {
            return self.model_back();
        }
        if self.page == 4 {
            if self.demo.graph.expanded.is_some() {
                return self.expanded_action(50);
            }
            if self.demo.graph.apps.is_some() {
                return self.app_action(50);
            }
            if self.demo.menu {
                return self.task_menu_back();
            }
            if self.demo.graph.popup == 45 && self.picker_back() {
                return 16;
            }
            if self.demo.graph.popup == 0 && self.picker_return() {
                return 1;
            }
            let graph = &mut self.demo.graph;
            if graph.popup != 0 {
                if graph.fields.filter.as_mut().is_some_and(|d| d.back()) {
                    return 16;
                }
                graph.commit_inline(&self.text);
                graph.fields = Default::default();
                graph.icons = None;
                if graph.gamepad.as_mut().is_some_and(|p| p.back()) {
                    return 16;
                }
                graph.gamepad = None;
                graph.picker.close();
                graph.options_offset = 0.;
                graph.popup = 0;
                graph.source = None;
                graph.pending_move = None;
                graph.place = None;
                return 16;
            }
            graph.clear();
        }
        self.page = match self.page {
            0 => return 0,
            3 => 1,
            _ => 0,
        };
        16
    }
    fn activate(&mut self, id: u64, hit: i32) -> i32 {
        let Some(w) = self.windows.get(&id) else {
            return 0;
        };
        if !w.scene.nodes.iter().any(|n| n.id == hit) {
            return 0;
        }
        if self.page == 7 && w.role == 0 {
            return self.model_action(hit);
        }
        if self.page == 4 && w.role == 0 {
            if self.demo.menu && hit != 42 {
                return self.task_menu_click(hit);
            }
            if self.demo.graph.expanded.is_some() {
                return self.expanded_action(hit);
            }
            if let Some(result) = self.icon_action(hit) {
                return result;
            }
            if self.demo.graph.fields.filter.is_some() {
                return self.filter_action(hit);
            }
            if self.demo.graph.fields.script {
                return self.script_action(hit);
            }
            if hit >= BASE && decode(hit).1 >= FIELD {
                let result = self.begin_field(hit);
                if result != 0 {
                    return result;
                }
            }
            let w = &self.windows[&id];
            let graph = &mut self.demo.graph;
            if graph.apps.is_some() {
                return self.app_action(hit);
            }
            if hit == 4133 && graph.gamepad.is_some() {
                let s = graph.gamepad.as_mut().unwrap().focus_threshold();
                let n = s.encode_utf16().count();
                self.edit(s, 0, n, -1, -1);
                return 21;
            }
            if let Some(result) = graph.special_dialog(hit) {
                return result;
            }
            let mut result = 1;
            match hit {
                73 => {
                    if let Some(pan) = graph.jump.take() {
                        self.pan = pan
                    }
                }
                100..=9999 if graph.popup == 74 => {
                    if let Some(&i) = graph.branches.get((hit - 100) as usize) {
                        self.zoom = overview::edit_zoom(self.zoom);
                        graph.focus(i, w.scene.graph, &mut self.pan, self.zoom)
                    }
                }
                70..=72 => result = graph.batch(hit),
                40 => {
                    self.demo.readonly = !self.demo.readonly;
                    graph.selected.clear()
                }
                41 => {
                    self.demo.menu = !self.demo.menu;
                    if self.demo.menu {
                        graph.task_menu.reset();
                        return 104;
                    }
                }
                42 => {
                    self.demo.menu = false;
                    overview::fit(
                        graph,
                        w.scene.graph,
                        &mut self.pan,
                        &mut self.zoom,
                        &mut self.overview_floor,
                    );
                }
                49 => return 110,
                44 => graph.arrange(),
                45 => {
                    graph.picker.open();
                    graph.popup = 45;
                    graph.source = None;
                    graph.pending_move = None;
                    graph.place = None;
                    self.refresh_picker();
                    return 1;
                }
                46 | 47 => graph.history(hit == 47),
                50 | 55 => return self.back(),
                90 => return 0,
                75..=89 | 500..=527 | 4000..=9999 if graph.popup == 45 => {
                    return self.picker_action(hit)
                }
                2000..=3999 if graph.popup == 45 && graph.picker.target.is_some() => {
                    return self.select_object(hit)
                }
                53 | 54 | 1000..=1241 | 2000..=3999 if graph.popup == 45 => {
                    if !graph.choose(hit, &w.scene, self.pan, self.zoom) {
                        return 0;
                    }
                    result = 16
                }
                3 if graph.fields.multi.is_some() => return 86,
                94 if graph.fields.multi.is_some() => {
                    let (i, f) = decode(graph.popup);
                    graph.update(i, |a| {
                        if let Some(p) = a.model.as_mut().and_then(|m| m.pin_mut(f)) {
                            p.value.clear()
                        }
                    });
                    return 1;
                }
                300..=499 if graph.popup >= BASE => return graph.temporal_action(hit),
                600..=999 if graph.popup >= BASE => {
                    let (i, f) = decode(graph.popup);
                    let Some(pin) = graph
                        .cards
                        .get(&i)
                        .and_then(|c| c.model.as_ref())
                        .and_then(|m| m.pin(f))
                    else {
                        return 0;
                    };
                    let multi = pin.multi();
                    graph.update(i, |a| {
                        a.model
                            .as_mut()
                            .unwrap()
                            .pin_mut(f)
                            .unwrap()
                            .change((hit - 600) as usize)
                    });
                    if !multi {
                        graph.popup = 0;
                        graph.options_offset = 0.
                    }
                }
                56 | 60..=68 => {
                    if graph.popup < BASE {
                        return 0;
                    }
                    if graph.inline_target() {
                        graph.commit_inline(&self.text);
                        graph.popup = 0;
                        return 16;
                    }
                    let (i, f) = decode(graph.popup);
                    if f >= FIELD {
                        if hit != 56 {
                            return 0;
                        }
                        let value = self.text.clone();
                        graph.update(i, |a| {
                            if let Some(p) = a.model.as_mut().and_then(|m| m.pin_mut(f)) {
                                if f >= 65536 {
                                    p.set_part((f % 8) as usize, &value)
                                } else {
                                    p.value = value
                                }
                            }
                        });
                        graph.popup = 0;
                        return 16;
                    }
                    if hit != 56
                        && ((hit - 60) as usize >= graph.cards[&i].options(f).len()
                            || !matches!(f, DISPLAY | RESTART | LENGTH | GRAVITY | ANCHOR))
                    {
                        return 0;
                    }
                    graph.update(i, |a| match f {
                        NOTE => a.note = self.text.clone(),
                        CONTENT => a.content = self.text.clone(),
                        _ => a.values[f as usize] = (hit - 60) as usize,
                    });
                    graph.popup = 0;
                    result = 16;
                }
                BASE.. => {
                    let (i, f) = decode(hit);
                    if !graph.cards.contains_key(&i) {
                        return 0;
                    }
                    if f == 24 {
                        if let Some(id) = graph.cards[&i].reference {
                            return self.enter_task(id);
                        }
                        return 0;
                    }
                    if (FIELD..65536).contains(&f) && f % 8 == VALUE {
                        if let Some(p) = graph.cards[&i].model.as_ref().and_then(|m| m.pin(f)) {
                            if matches!(p.class(), "PinTaskString" | "PinVariableString") {
                                let tab = if p.class() == "PinTaskString" { 1 } else { 2 };
                                let picker = &mut graph.picker;
                                picker.open();
                                picker.target = Some((hit, picker.tab, picker.scope));
                                picker.tab = tab;
                                picker.scope = 0;
                                graph.popup = 45;
                                self.refresh_picker();
                                return 1;
                            }
                        }
                    }
                    if let Some(title) = graph.config_title(hit) {
                        let text = title.to_owned();
                        let n = text.encode_utf16().count();
                        graph.popup = hit;
                        self.edit(text, n, n, -1, -1);
                        return 14;
                    }
                    if f >= FIELD && graph.is_app_hit(hit) {
                        return self.open_apps(hit);
                    }
                    if (21..=25).contains(&f) || (FIELD..65536).contains(&f) && f % 8 >= 6 {
                        return graph.special_click(hit);
                    }
                    if f >= FIELD {
                        result = graph.edit_pin(hit);
                        if result == 14 {
                            let a = &graph.cards[&i];
                            let p = if a.manual {
                                &a.point
                            } else {
                                a.model.as_ref().unwrap().pin(f).unwrap()
                            };
                            let text = if f >= 65536 {
                                p.parts().get((f % 8) as usize).cloned().unwrap_or_default()
                            } else {
                                p.value.clone()
                            };
                            let n = text.encode_utf16().count();
                            let code = if p.class() == "PinSingleLineString" {
                                87
                            } else {
                                graph.number_input()
                            };
                            self.edit(text, n, n, -1, -1);
                            return code;
                        }
                    } else if f >= CLIP {
                        Clip::use_on(&mut self.demo.clip, graph, i, f - CLIP)
                    } else {
                        result = graph.click(hit)
                    }
                    if matches!(f, NOTE | CONTENT) {
                        let a = &graph.cards[&i];
                        let text = if f == NOTE { &a.note } else { &a.content };
                        let len = text.encode_utf16().count();
                        let value = text.clone();
                        self.edit(value, len, len, -1, -1);
                        return 14;
                    }
                }
                START => return 111,
                24 => return self.back(),
                EDIT => return graph.number_input(),
                _ => {
                    graph.selected.clear();
                    return 1;
                }
            }
            if let Some(i) = self.picker_shared.root_index(self.current) {
                self.tasks[i].1 = graph
                    .cards
                    .values()
                    .any(|a| a.manual && a.values[ENABLE as usize] != 0);
            }
            return result;
        }
        match hit {
            95 => self.open_ocr_models(),
            96 => 93,
            99 if self.page == 2 => 115,
            97 if self.page == 2 => {
                self.feedback_open = !self.feedback_open;
                1
            }
            98 if self.page == 2 && self.feedback_open => {
                self.gesture_trace = !self.gesture_trace;
                if self.gesture_trace {
                    94
                } else {
                    95
                }
            }
            43 => {
                self.demo.dynamic = !self.demo.dynamic;
                1
            }
            20..=22 => {
                self.page = hit - 20;
                1
            }
            23 => {
                self.page = 3;
                self.pan = [0.; 2];
                self.overview_floor = 0.;
                self.zoom = 1.;
                1
            }
            24 => self.back(),
            // 标签图标和示例页签同向跳转，读屏节点必须独立。
            30 => {
                self.group = 0;
                1
            }
            25 | 26 => {
                self.group = (hit - 25) as usize;
                1
            }
            27 | 28 => {
                self.page = if hit == 27 { 5 } else { 6 };
                self.editing = None;
                self.edit(String::new(), 0, 0, -1, -1);
                14
            }
            29 => {
                if self.text.trim().is_empty()
                    || (self.editing.is_none() && self.tasks.len() >= 1000)
                {
                    return 0;
                }
                if let Some(i) = self.editing {
                    self.tasks[i].0 = self.text.clone()
                } else {
                    self.tasks.push((self.text.clone(), false));
                    self.group = 1;
                }
                self.page = 0;
                16
            }
            2000..=4999 => {
                let index = (hit % 1000) as usize;
                let Some(task) = self.tasks.get_mut(index) else {
                    return 0;
                };
                match hit / 1000 {
                    2 => {
                        if self.current != index {
                            self.demo.graph.clear();
                            self.documents
                                .insert(self.current, std::mem::take(&mut self.demo.graph));
                            self.demo.graph = self.documents.remove(&index).unwrap_or_default();
                            self.demo.graph.set_model_options(&self.model_options);
                            self.current = index;
                        }
                        self.page = 4;
                        self.demo.menu = false;
                        self.pan = [0.; 2];
                        self.overview_floor = 0.;
                        self.zoom = 1.;
                        self.selected = 0;
                        self.refresh_picker();
                        16
                    }
                    3 => {
                        self.editing = Some(index);
                        self.page = 5;
                        let text = task.0.clone();
                        self.edit(text, 0, 0, -1, -1);
                        14
                    }
                    _ => {
                        task.1 = !task.1;
                        let graph = if self.current == index {
                            Some(&mut self.demo.graph)
                        } else {
                            self.documents.get_mut(&index)
                        };
                        if let Some(graph) = graph {
                            for card in graph.cards.values_mut().filter(|a| a.manual) {
                                card.values[ENABLE as usize] = task.1 as usize;
                            }
                        }
                        1
                    }
                }
            }

            START => {
                if self.started.is_none() {
                    10
                } else {
                    11
                }
            }
            FLOAT => {
                if self.overlays {
                    13
                } else {
                    12
                }
            }
            EDIT => 14,
            RESET => {
                self.pan = [0., 0.];
                self.overview_floor = 0.;
                self.zoom = 1.;
                self.selected = 0;
                1
            }
            MODE => {
                self.software = !self.software;
                15
            }
            THEME => {
                self.dark = Some(!w.scene.dark);
                1
            }
            100..=1099 => {
                self.selected = (hit - 100) as usize;
                1
            }
            _ => 0,
        }
    }
    // 单指平移和双指缩放只在蓝图区更新，取消时恢复手势起点。
    fn pointer(&mut self, id: u64, action: i32, x: f32, y: f32, span: f32) -> i32 {
        if ![x, y, span].iter().all(|v| v.is_finite()) {
            return 0;
        }
        let Some(w) = self.windows.get_mut(&id) else {
            return 0;
        };
        let s = &w.scene;
        // 菜单列表的条目编号不能作为卡片、针脚或长按拖动目标。
        let menu = self.page == 4 && w.role == 0 && self.demo.menu;
        match action {
            80..=82 if menu && self.demo.graph.apps.is_none() => 0,
            0 | 5 | 6 => {
                let mut hit = s.hit(x, y);
                if self.page == 4 && w.role == 0 && !menu {
                    let graph = &mut self.demo.graph;
                    graph.area = None;
                    graph.drag_pin = None;
                    graph.resizing = None;
                    graph.moving = false;
                    if action != 0 {
                        graph.settle();
                        graph.wire = None;
                        hit = 0
                    }
                    if overview::active(self.zoom) && graph.popup == 0 && hit >= BASE {
                        hit = 0;
                    }
                    if hit >= BASE {
                        let (i, f) = decode(hit);
                        if f == BODY && graph.cards.get(&i).is_some_and(|a| a.locked) {
                            hit = 0
                        } else if f == BODY || is_slot(f) {
                            graph.front = Some(i)
                        }
                    }
                }
                w.drag = Some(Gesture {
                    start: [x, y],
                    origin: self.pan,
                    scale: self.zoom,
                    span,
                    hit,
                    moved: action != 0,
                    pointer: [x, y],
                });
                0
            }
            82 if w.role == 0 && self.page == 4 => {
                if self.demo.graph.popup == 0 && w.drag.is_none() {
                    self.demo.graph.follow(s.graph, &mut self.pan, self.zoom)
                } else {
                    self.demo.graph.last_pin = None
                }
                1
            }
            80 => {
                // 平台只提供长按计时信号，当前手势能否进入框选或挪线由 Rust 决定。
                let Some(g) = w.drag.as_mut() else { return 0 };
                if g.moved
                    || w.role != 0
                    || self.page != 4
                    || self.demo.readonly
                    || self.zoom * 0.75 < 0.2
                {
                    return 0;
                }
                let graph = &mut self.demo.graph;
                if graph.apps.is_some() {
                    g.moved = true;
                    return graph.app_long(g.hit);
                }
                if g.hit == EDIT && graph.inline_string() {
                    let code = self.open_expanded(EDIT);
                    if code != 0 {
                        if let Some(w) = self.windows.get_mut(&id) {
                            w.drag = None
                        }
                    }
                    return code;
                }
                if g.hit == 0 {
                    graph.area = Some(scene::Rect::default());
                    g.moved = true;
                    return 18;
                }
                if g.hit >= BASE {
                    let (i, f) = decode(g.hit);
                    if graph.cards.get(&i).is_some_and(|a| !a.locked) {
                        if let Some(n) = s.nodes.iter().rev().find(|n| {
                            n.id >= BASE
                                && decode(n.id).0 == i
                                && decode(n.id).1 >= FIELD
                                && decode(n.id).1 % 8 == DRAG
                                && n.bounds.contains(g.start[0], g.start[1])
                        }) {
                            graph.drag_pin = Some((n.id, n.id, 0., 0.));
                            g.moved = true;
                            return 18;
                        }
                    }
                    if is_slot(f) && graph.linked(g.hit) && !graph.cards[&i].locked {
                        graph.moving = true;
                        graph.wire = Some((g.hit, g.start));
                        g.moved = true;
                        return 19;
                    }
                    if graph.popup == 0 && !is_slot(f) {
                        let hit = g.hit;
                        let code = self.open_expanded(hit);
                        if code != 0 {
                            if let Some(w) = self.windows.get_mut(&id) {
                                w.drag = None
                            }
                            return code;
                        }
                    }
                }
                0
            }
            81 => {
                let Some(g) = w.drag.as_mut() else { return 0 };
                if !g.moved || w.role != 0 || self.page != 4 {
                    return 0;
                }
                let graph = &mut self.demo.graph;
                if graph.drag_pin.is_some() {
                    return 0;
                }
                if graph.area.is_none()
                    && graph.wire.is_none()
                    && (g.hit < BASE || decode(g.hit).1 != BODY)
                {
                    return 0;
                }
                let step = [edge(g.pointer[0], s.graph.w), edge(g.pointer[1], s.graph.h)];
                if step == [0.; 2] {
                    return 0;
                }
                for (i, d) in step.into_iter().enumerate() {
                    self.pan[i] += d;
                    g.start[i] += d
                }
                if graph.area.is_some() {
                    graph.select(
                        g.start,
                        g.pointer,
                        [(s.graph.w - 234.) / 2. + self.pan[0], 62. + self.pan[1]],
                        self.zoom * 0.75,
                    )
                } else if graph.wire.is_none() {
                    graph.offset =
                        std::array::from_fn(|i| (g.pointer[i] - g.start[i]) / (self.zoom * 0.75))
                }
                1
            }
            2 => {
                let Some(g) = w.drag.as_mut() else { return 0 };
                let scroll = g.pointer[1] - y;
                g.pointer = [x, y];
                let dx = x - g.start[0];
                let dy = y - g.start[1];
                let first = !g.moved;
                if dx.abs().max(dy.abs()) > 8. || span > 0. {
                    g.moved = true
                }
                if !g.moved || !s.graph.contains(g.start[0], g.start[1]) {
                    return 0;
                }
                if self.page == 7 && w.role == 0 {
                    return self.models.scroll(scroll);
                }
                if self.page == 4 && w.role == 0 {
                    let graph = &mut self.demo.graph;
                    if graph.area.is_some() {
                        graph.select(
                            g.start,
                            [x, y],
                            [(s.graph.w - 234.) / 2. + self.pan[0], 62. + self.pan[1]],
                            self.zoom * 0.75,
                        );
                        return 1;
                    }
                    if let Some(p) = graph.expanded.as_mut() {
                        p.scroll(scroll);
                        return 1;
                    }
                    if let Some(p) = graph.icons.as_mut() {
                        p.swipe(dx, dy, first, scroll, s.graph.w, s.graph.h);
                        return 1;
                    }
                    if let Some(d) = graph.fields.filter.as_mut() {
                        d.scroll(scroll, s.graph.h);
                        return 1;
                    }
                    if let Some(p) = graph.gamepad.as_mut() {
                        p.scroll(g.hit, scroll, s.graph.w, s.graph.h);
                        return 1;
                    }
                    if let Some(apps) = graph.apps.as_mut() {
                        apps.scroll(scroll);
                        return 1;
                    }
                    if graph.popup == 45 && !graph.picker.creating {
                        let col = usize::from(g.start[0] >= 96.);
                        graph.picker.scroll(col, scroll);
                        return 1;
                    }
                    if graph.popup >= BASE {
                        if graph.scroll_types(s, scroll) {
                            return 1;
                        }
                        let (i, f) = decode(graph.popup);
                        if let Some(pin) = graph
                            .cards
                            .get(&i)
                            .and_then(|a| a.model.as_ref())
                            .and_then(|m| m.pin(f))
                        {
                            let max = if let Some(q) = graph.fields.multi.as_ref() {
                                pin.matching_options(q).len() as f32 * 44.
                                    - (s.graph.h - 64.).min(220.)
                            } else {
                                pin.options.len() as f32 * 44. - s.graph.h
                            };
                            graph.options_offset =
                                (graph.options_offset + scroll).clamp(0., max.max(0.));
                            return 1;
                        }
                    }
                    if let Some((start, _, _, _)) = graph.drag_pin {
                        graph.drag_row(start, dx, dy, self.zoom * 0.75);
                        return 1;
                    }
                    if self.demo.menu {
                        graph.task_menu.scroll(-scroll);
                        return 1;
                    }
                    if graph.popup != 0 {
                        return 0;
                    }
                    if g.hit >= BASE {
                        let (i, f) = decode(g.hit);
                        if !graph.cards.contains_key(&i) {
                            return 0;
                        }
                        match f {
                            25 => {
                                graph.resizing =
                                    Some((i, dx / (0.75 * self.zoom), dy / (0.75 * self.zoom)));
                                return 1;
                            }
                            BODY => {
                                if graph.cards[&i].locked {
                                    return 0;
                                }
                                if first {
                                    if !graph.selected.contains(&i) {
                                        graph.selected = vec![i]
                                    }
                                    g.start = [x, y];
                                    return 1;
                                }
                                graph.offset = [dx / (0.75 * self.zoom), dy / (0.75 * self.zoom)];
                                return 1;
                            }
                            _ if is_slot(f) => {
                                if !graph.cards[&i].locked {
                                    graph.selected.clear();
                                    graph.wire = Some((g.hit, [x, y]))
                                }
                                return 1;
                            }
                            _ => return 0,
                        }
                    }
                    if g.hit != 0 {
                        return 0;
                    }
                }
                let factor = if span > 0. && g.span > 0. {
                    span / g.span
                } else {
                    1.
                };
                self.zoom = if self.page == 4 {
                    overview::clamp(g.scale * factor, self.overview_floor)
                } else {
                    (g.scale * factor).clamp(0.25, 2.5)
                };
                for i in 0..2 {
                    let origin = if self.page == 4 {
                        [(s.graph.w - 234.) / 2., 62.]
                    } else {
                        [s.graph.x, s.graph.y]
                    };
                    let anchor = g.start[i] - origin[i];
                    self.pan[i] =
                        (g.origin[i] - anchor) * self.zoom / g.scale + anchor + [dx, dy][i];
                }
                1
            }
            1 | 3 => {
                let Some(g) = w.drag.take() else { return 0 };
                if self.page == 4 && w.role == 0 && !menu {
                    let graph = &mut self.demo.graph;
                    graph.resizing = None;
                    if let Some((first, last, _, _)) = graph.drag_pin.take() {
                        if action == 1 && first != last {
                            let (i, f) = decode(first);
                            graph
                                .update(i, |a| a.model.as_mut().unwrap().reorder(f, decode(last).1))
                        }
                        return 1;
                    }
                    if graph.area.take().is_some() && action == 1 {
                        return 1;
                    }
                    if action == 3 {
                        graph.moving = false;
                        graph.offset = [0.; 2];
                        graph.wire = None
                    } else if g.moved && g.hit >= BASE {
                        if decode(g.hit).1 == 25 {
                            graph.special_resize(
                                g.hit,
                                (x - g.start[0]) / (self.zoom * 0.75),
                                (y - g.start[1]) / (self.zoom * 0.75),
                            );
                            return 1;
                        }
                        graph.settle();
                        graph.drop_wire(s, x, y, self.pan, self.zoom);
                        if graph.popup == 45 {
                            self.refresh_picker();
                        }
                        return 1;
                    } else if !g.moved && g.hit == 0 {
                        if action == 1
                            && !self.demo.menu
                            && graph.popup == 0
                            && overview::active(self.zoom)
                            && overview::tap(graph, s.graph, &mut self.pan, &mut self.zoom, x, y)
                        {
                            return 1;
                        }
                        graph.selected.clear();
                        return 1;
                    }
                }
                if action == 3 {
                    self.pan = g.origin;
                    self.zoom = g.scale;
                    return 1;
                }
                if !g.moved && s.hit(x, y) == g.hit {
                    self.activate(id, g.hit)
                } else {
                    0
                }
            }
            _ => 0,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn task_tabs_have_independent_accessibility_ids() {
        let mut rt = Runtime::default();
        let id = rt.attach(1, 0, 0);
        for (w, h) in [(360., 780.), (780., 360.)] {
            let page = rt.layout(id, w, h, 1., false, 0).unwrap();
            let mut ids = std::collections::HashSet::new();
            for node in &page.nodes {
                assert!(ids.insert(node.id), "{}", node.title);
            }
            for button in [25, 30] {
                assert_eq!(rt.activate(id, 26), 1);
                assert_eq!(rt.group, 1);
                assert_eq!(rt.activate(id, button), 1);
                assert_eq!(rt.group, 0);
            }
        }
    }

    #[test]
    fn gesture_feedback_defaults_off_and_keeps_navigation_clear() {
        let mut r = Runtime::default();
        let id = r.attach(1, 0, 0);
        r.page = 2;
        assert!(!r.gesture_trace);
        for (w, h) in [(360., 780.), (780., 360.)] {
            let scene = r.layout(id, w, h, 1., false, 0).unwrap();
            assert!(!scene.nodes.iter().any(|n| n.id == 98));
            assert_eq!(r.activate(id, 97), 1);
            let scene = r.layout(id, w, h, 1., false, 0).unwrap();
            let row = scene.nodes.iter().find(|n| n.id == 98).unwrap().bounds;
            assert!(row.y + row.h <= h - 76.);
            assert_eq!(r.activate(id, 98), 94);
            assert!(r.gesture_trace);
            assert_eq!(r.activate(id, 98), 95);
            assert!(!r.gesture_trace);
            assert_eq!(r.activate(id, 97), 1);
        }
    }

    #[test]
    fn service_survives_windows() {
        let mut r = Runtime::default();
        r.running(true);
        assert_eq!(r.attach(2, 0, 0), 0);
        for _ in 0..100 {
            let id = r.attach(1, 0, 0);
            r.running(true);
            assert!(r.detach(id));
            assert!(!r.detach(id));
            assert_eq!(r.activate(id, START), 0);
        }
        assert_eq!(r.runs, 1);
        assert!(r.windows.is_empty());
        r.running(false);
        assert!(r.started.is_none());
    }
    #[test]
    fn graphemes() {
        let mut r = Runtime::default();
        r.edit("中👩‍💻e\u{301}".into(), 2, 7, 0, 1);
        assert_eq!(r.selection, [1, 8]);
        assert_eq!(r.composing, Some([0, 1]));
        r.edit("好".into(), 9, 9, -1, -1);
        assert_eq!(r.selection, [1, 1]);
        assert!(r.composing.is_none());
    }
    #[test]
    fn ime_does_not_cover_landscape_controls() {
        let mut r = Runtime::default();
        let id = r.attach(ABI, 0, 0);
        r.page = 5;
        r.edit("测试".into(), 2, 2, -1, -1);
        for h in [80., 120., 243., 244., 350.] {
            let s = r.layout(id, 828., h, 1.3, false, 0).unwrap();
            for key in [EDIT, 24, 29] {
                let b = s.nodes.iter().find(|n| n.id == key).unwrap().bounds;
                assert!(b.y >= 0. && b.y + b.h <= h && b.h >= 48.);
                assert_eq!(s.hit(b.x + b.w / 2., b.y + b.h / 2.), key);
            }
        }
        assert_eq!(r.text, "测试");
    }
    #[test]
    fn task_opens_cards_not_benchmark() {
        let mut r = Runtime::default();
        let id = r.attach(1, 0, 0);
        r.layout(id, 412., 850., 1., false, 0);
        assert_eq!(r.activate(id, 2000), 16);
        let s = r.layout(id, 412., 850., 1., false, 0).unwrap();
        assert!(s.items.iter().any(|v| v.text == "弹出提示"));
        assert!(s.nodes.iter().any(|n| n.id == key(0, ENABLE) && n.selected));
        assert!(!s.nodes.iter().any(|n| (100..1100).contains(&n.id)));
        r.activate(id, key(0, ENABLE));
        assert!(!r.tasks[0].1);
        r.activate(id, key(0, EYE));
        assert!(!r
            .layout(id, 412., 850., 1., false, 0)
            .unwrap()
            .nodes
            .iter()
            .any(|n| n.id == key(0, ENABLE)));
        assert_eq!(r.back(), 16);
        assert_eq!(r.page, 0);
    }
    #[test]
    fn scene_and_gestures() {
        let mut r = Runtime::default();
        let id = r.attach(1, 0, 0);
        r.page = 3;
        for (w, h) in [(411., 820.), (820., 411.), (320., 540.)] {
            let s = r.layout(id, w, h, 1., false, 0).unwrap();
            assert!(s.nodes.len() > 6 && s.nodes.len() < 100);
            for n in &s.nodes {
                assert!(
                    n.bounds.x >= 0.
                        && n.bounds.y >= 0.
                        && n.bounds.x + n.bounds.w <= w + 0.1
                        && n.bounds.y + n.bounds.h <= h + 0.1
                )
            }
            let x = s.graph.x + 30.;
            let y = s.graph.y + 32.;
            r.pointer(id, 5, x, y, 40.);
            r.pointer(id, 2, x, y, 80.);
            assert_eq!(r.zoom, 2.);
            r.pointer(id, 3, x, y, 0.);
            assert_eq!(r.zoom, 1.);
        }
    }
}
#[cfg(test)]
mod preview;
