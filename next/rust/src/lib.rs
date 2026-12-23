//! P0 纯 Rust 状态与场景。平台只传入尺寸、输入和系统能力。
// 非 Android 主机只构建测试和预览，不导出 JNI 入口。
#![cfg_attr(not(target_os = "android"), allow(dead_code))]
#[cfg(target_os = "android")]
mod android;
mod blueprint;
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
    demo: blueprint::Demo,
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
    selected: usize,
    software: bool,
    dark: Option<bool>,
    overlays: bool,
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
}

impl Runtime {
    // 代次单调增长，即使同一显示器重建也不复用旧窗口。
    fn attach(&mut self, abi: i32, role: i32, display: i32) -> u64 {
        if abi != ABI || !(0..=2).contains(&role) {
            return 0;
        }
        if self.serial == 0 {
            self.zoom = 1.;
            self.tasks.push(("计时示例".into(), true));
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
        self.text = input;
    }
    // 蓝图和编辑框回到任务列表，验证页回到工具。
    fn back(&mut self) -> i32 {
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
        match hit {
            30..=39 => {
                self.demo.toggle(hit, &mut self.tasks[self.current].1);
                1
            }
            40 => {
                self.demo.compact = !self.demo.compact;
                1
            }
            41 => {
                self.demo.menu = !self.demo.menu;
                1
            }
            42 => {
                self.pan = [0.; 2];
                self.zoom = 1.;
                self.demo.menu = false;
                1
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
                self.zoom = 1.;
                1
            }
            24 => self.back(),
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
                        self.current = index;
                        self.page = 4;
                        self.demo.menu = false;
                        self.pan = [0.; 2];
                        self.zoom = 1.;
                        self.selected = 0;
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
        match action {
            0 | 5 | 6 => {
                let hit = s.hit(x, y);
                w.drag = Some(Gesture {
                    start: [x, y],
                    origin: self.pan,
                    scale: self.zoom,
                    span,
                    hit,
                    moved: action != 0,
                });
                0
            }
            2 => {
                let Some(g) = w.drag.as_mut() else { return 0 };
                let dx = x - g.start[0];
                let dy = y - g.start[1];
                if dx.hypot(dy) > 6. || span > 0. {
                    g.moved = true
                }
                if !g.moved || !s.graph.contains(g.start[0], g.start[1]) {
                    return 0;
                }
                let factor = if span > 0. && g.span > 0. {
                    span / g.span
                } else {
                    1.
                };
                self.zoom = (g.scale * factor).clamp(0.25, 2.5);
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
        assert!(s.nodes.iter().any(|n| n.id == 34 && n.selected));
        assert!(!s.nodes.iter().any(|n| n.id >= 100));
        r.activate(id, 34);
        assert!(!r.tasks[0].1);
        r.activate(id, 30);
        assert!(!r
            .layout(id, 412., 850., 1., false, 0)
            .unwrap()
            .nodes
            .iter()
            .any(|n| n.id == 34));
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
