//! 手柄输入卡的配置草稿、前台录入和测试。原生桥只报告系统设备和按键、轴原始值。
use crate::{
    catalog::Model,
    graph::Graph,
    scene::{rect, Rect, Scene},
    Runtime,
};
use serde::Deserialize;
use std::{
    collections::HashMap,
    time::{Duration, Instant},
};

const NONE: &str = "没有检测到手柄，请先连接蓝牙或 USB 手柄";
const MISSING: &str = "上次绑定的手柄不在线，请重新绑定";
const GROUPS: [(usize, &str); 5] = [
    (0, "面键"),
    (4, "方向键"),
    (8, "肩键与扳机"),
    (12, "摇杆"),
    (22, "系统键"),
];
// 与 GamepadButton 的存档枚举、Android KeyEvent 常量、显示名及兼容说明逐项对应。
const KEYS: [(&str, i32, &str, &str); 24] = [
    (
        "BUTTON_SOUTH",
        96,
        "A（下方）",
        "Xbox A · PlayStation × · Switch B",
    ),
    (
        "BUTTON_EAST",
        97,
        "B（右侧）",
        "Xbox B · PlayStation ○ · Switch A",
    ),
    (
        "BUTTON_WEST",
        99,
        "X（左侧）",
        "Xbox X · PlayStation □ · Switch Y",
    ),
    (
        "BUTTON_NORTH",
        100,
        "Y（上方）",
        "Xbox Y · PlayStation △ · Switch X",
    ),
    ("DPAD_UP", 19, "十字键上", "D-pad ↑"),
    ("DPAD_DOWN", 20, "十字键下", "D-pad ↓"),
    ("DPAD_LEFT", 21, "十字键左", "D-pad ←"),
    ("DPAD_RIGHT", 22, "十字键右", "D-pad →"),
    (
        "SHOULDER_LEFT",
        102,
        "LB（左肩）",
        "Xbox LB · PlayStation L1 · Switch L",
    ),
    (
        "SHOULDER_RIGHT",
        103,
        "RB（右肩）",
        "Xbox RB · PlayStation R1 · Switch R",
    ),
    (
        "TRIGGER_LEFT",
        104,
        "LT（左扳机）",
        "Xbox LT · PlayStation L2 · Switch ZL；数字键与轴值合并为一个逻辑扳机",
    ),
    (
        "TRIGGER_RIGHT",
        105,
        "RT（右扳机）",
        "Xbox RT · PlayStation R2 · Switch ZR；数字键与轴值合并为一个逻辑扳机",
    ),
    (
        "STICK_LEFT",
        106,
        "LS（左摇杆按下）",
        "Xbox LS · PlayStation L3",
    ),
    (
        "STICK_RIGHT",
        107,
        "RS（右摇杆按下）",
        "Xbox RS · PlayStation R3",
    ),
    ("STICK_LEFT_UP", 0, "左摇杆上", "左摇杆越过方向阈值向上偏转"),
    (
        "STICK_LEFT_DOWN",
        0,
        "左摇杆下",
        "左摇杆越过方向阈值向下偏转",
    ),
    (
        "STICK_LEFT_LEFT",
        0,
        "左摇杆左",
        "左摇杆越过方向阈值向左偏转",
    ),
    (
        "STICK_LEFT_RIGHT",
        0,
        "左摇杆右",
        "左摇杆越过方向阈值向右偏转",
    ),
    (
        "STICK_RIGHT_UP",
        0,
        "右摇杆上",
        "右摇杆越过方向阈值向上偏转",
    ),
    (
        "STICK_RIGHT_DOWN",
        0,
        "右摇杆下",
        "右摇杆越过方向阈值向下偏转",
    ),
    (
        "STICK_RIGHT_LEFT",
        0,
        "右摇杆左",
        "右摇杆越过方向阈值向左偏转",
    ),
    (
        "STICK_RIGHT_RIGHT",
        0,
        "右摇杆右",
        "右摇杆越过方向阈值向右偏转",
    ),
    (
        "START",
        108,
        "开始",
        "Xbox Menu · PlayStation Options · Switch +",
    ),
    (
        "SELECT",
        109,
        "选择",
        "Xbox View · PlayStation Create · Switch −",
    ),
];
fn selected(m: &Model) -> Option<usize> {
    KEYS.iter()
        .position(|k| k.0 == m.pins[5].value || k.2 == m.pins[5].value)
}
pub(crate) fn summary(m: &Model) -> Option<String> {
    let key = KEYS[selected(m)?].2;
    let trigger = if m.pins[6].index == 2 {
        format!("长按 {} ms", m.pins[7].value)
    } else {
        m.pins[6].show().into()
    };
    let device = if m.pins[8].index == 0 {
        "任意手柄"
    } else if m.pins[10].value.is_empty() {
        "未绑定"
    } else {
        &m.pins[10].value
    };
    Some(format!("{key} · {trigger} · {device}"))
}

#[derive(Deserialize, Default)]
struct Device {
    id: i32,
    descriptor: String,
    name: String,
    keys: Vec<i32>,
    ranges: Vec<(i32, f32, f32, f32)>,
}
impl Device {
    fn label(&self) -> &str {
        if self.name.is_empty() {
            "未知手柄"
        } else {
            &self.name
        }
    }
    fn matches(&self, m: &Model) -> bool {
        let saved = &m.pins[9].value;
        if !saved.is_empty() && !self.descriptor.is_empty() {
            saved == &self.descriptor
        } else {
            self.name == m.pins[10].value
        }
    }
    fn bind(&self, m: &mut Model) {
        m.pins[9].value.clone_from(&self.descriptor);
        m.pins[10].value.clone_from(&self.name);
    }
    // 安卓 HAT_X/Y、LTRIGGER/RTRIGGER、BRAKE/GAS 和两组摇杆的轴号。
    fn available(&self, k: usize) -> bool {
        let axes: &[i32] = match k {
            4..=7 => &[15, 16],
            10 => &[17, 23],
            11 => &[18, 22],
            14..=17 => &[0, 1],
            18..=21 => &[11, 14],
            _ => &[],
        };
        self.keys.contains(&KEYS[k].1) || self.ranges.iter().any(|v| axes.contains(&v.0))
    }
    fn normalized(&self, axis: i32, raw: f32) -> f32 {
        let Some(&(_, lo, hi, flat)) = self.ranges.iter().find(|v| v.0 == axis) else {
            return raw;
        };
        let span = hi - lo;
        if span <= 0. {
            return 0.;
        }
        if matches!(axis, 17 | 18 | 22 | 23) {
            return ((raw - lo) / span).clamp(0., 1.);
        }
        let value = ((raw - (lo + hi) * 0.5) / (span * 0.5)).clamp(-1., 1.);
        if value.abs() <= (2. * flat / span).clamp(0., 0.4) {
            0.
        } else {
            value
        }
    }
}
#[derive(Deserialize)]
#[serde(untagged)]
enum Input {
    Devices {
        devices: Vec<Device>,
    },
    Digital {
        id: i32,
        code: i32,
        down: bool,
        repeat: i32,
    },
    Motion {
        id: i32,
        axes: Vec<(i32, f32)>,
    },
}

#[derive(PartialEq, Eq, Clone, Copy)]
enum Mode {
    Idle,
    Record,
    Test,
}
#[derive(Default)]
struct Held {
    sources: u8,
    since: Option<Instant>,
}
pub(crate) struct Dialog {
    draft: Model,
    devices: Vec<Device>,
    capture: Mode,
    deadline: Option<Instant>,
    held: HashMap<(i32, usize), Held>,
    status: String,
    error: &'static str,
    threshold: String,
    focused: bool,
    picker: bool,
    form_scroll: f32,
    key_scroll: f32,
    device_scroll: f32,
}
impl Dialog {
    pub(crate) fn new(m: &Model) -> Self {
        Self {
            draft: m.clone(),
            devices: vec![],
            capture: Mode::Idle,
            deadline: None,
            held: HashMap::new(),
            status: String::new(),
            error: "",
            threshold: m.pins[7].value.clone(),
            focused: false,
            picker: false,
            form_scroll: 0.,
            key_scroll: 0.,
            device_scroll: 0.,
        }
    }
    pub(crate) fn edit(&mut self, text: &str) {
        if self.focused {
            self.threshold = text.into();
            self.error = ""
        }
    }
    pub(crate) fn focus_threshold(&mut self) -> String {
        self.focused = true;
        self.form_scroll = f32::MAX;
        self.threshold.clone()
    }
    pub(crate) fn back(&mut self) -> bool {
        if self.picker {
            self.picker = false;
            true
        } else if self.focused {
            self.focused = false;
            true
        } else {
            false
        }
    }
    fn specific(&self) -> bool {
        self.draft.pins[8].index == 1
    }
    fn long(&self) -> bool {
        self.draft.pins[6].index == 2
    }
    fn device(&self) -> Option<&Device> {
        if !self.specific()
            || (self.draft.pins[9].value.is_empty() && self.draft.pins[10].value.is_empty())
        {
            return None;
        }
        self.devices.iter().find(|v| v.matches(&self.draft))
    }
    fn hint(&self) -> &'static str {
        if !self.specific() {
            ""
        } else if self.devices.is_empty() {
            NONE
        } else if self.device().is_none()
            && (!self.draft.pins[9].value.is_empty() || !self.draft.pins[10].value.is_empty())
        {
            MISSING
        } else {
            ""
        }
    }
    fn validate(&mut self) -> bool {
        let threshold = self
            .threshold
            .trim()
            .parse::<u32>()
            .ok()
            .filter(|x| (100..=5000).contains(x));
        self.error = if selected(&self.draft).is_none() {
            "请先选择一个按键，或点「录入按键」按一下手柄"
        } else if self.specific()
            && self.draft.pins[9].value.is_empty()
            && self.draft.pins[10].value.is_empty()
        {
            "请先选择手柄，或改用任意手柄"
        } else if self.long() && threshold.is_none() {
            "请输入 100–5000 之间的整数"
        } else {
            ""
        };
        if !self.error.is_empty() {
            self.form_scroll = f32::MAX;
            return false;
        }
        if self.long() {
            self.draft.pins[7].value = threshold.unwrap().to_string()
        }
        if !self.specific() {
            self.draft.pins[9].value.clear();
            self.draft.pins[10].value.clear()
        }
        true
    }
    fn capture(&mut self, mode: Mode, now: Instant) {
        self.capture = mode;
        self.held.clear();
        self.deadline = (mode != Mode::Idle).then_some(now + Duration::from_secs(12));
        self.status = match mode {
            Mode::Idle => "",
            Mode::Record => "请按下手柄按键",
            Mode::Test => "测试只显示命中的手柄、按键与事件，不会触发任务",
        }
        .into()
    }
}
impl Graph {
    pub(crate) fn pad_click(&mut self, i: i32, hit: i32) -> Option<i32> {
        let d = self.gamepad.as_mut()?;
        let mut result = if std::mem::take(&mut d.focused) {
            16
        } else {
            1
        };
        if d.picker {
            if let Some(device) = d.devices.get((hit - 4200) as usize) {
                device.bind(&mut d.draft);
                d.draft.pins[8].index = 1;
            }
            d.picker = false;
            return Some(result);
        }
        match hit {
            4100..=4123 => {
                let n = (hit - 4100) as usize;
                if d.device().is_none_or(|v| v.available(n)) {
                    d.draft.pins[5].value = KEYS[n].0.into();
                    d.status.clear();
                }
            }
            4124..=4126 => {
                d.draft.pins[6].index = hit - 4124;
                if d.long() {
                    d.form_scroll = f32::MAX
                }
            }
            4127..=4128 => d.draft.pins[8].index = hit - 4127,
            4129 => {
                if d.validate() {
                    let model = self.gamepad.take().unwrap().draft;
                    self.update(i, |a| a.model = Some(model));
                    self.popup = 0;
                    result = 16
                }
            }
            4130 | 4131 => {
                let mode = if hit == 4130 {
                    Mode::Record
                } else {
                    Mode::Test
                };
                d.capture(
                    if d.capture == mode { Mode::Idle } else { mode },
                    Instant::now(),
                )
            }
            4132 if !d.devices.is_empty() => {
                d.picker = true;
                d.device_scroll = 0.;
            }
            50 | 55 => {
                self.gamepad = None;
                self.popup = 0;
                result = 16
            }
            _ => {}
        }
        Some(result)
    }
}
impl Runtime {
    // 返回值低两位对应关闭、显示、采集。4 表示需要重画，8 表示消费本事件。
    pub(crate) fn gamepad_event(&mut self, id: u64, payload: &str) -> i32 {
        if self.page != 4 || self.windows.get(&id).is_none_or(|w| w.role != 0) {
            return 0;
        }
        let Some(d) = &mut self.demo.graph.gamepad else {
            return 0;
        };
        let now = Instant::now();
        let flags = if payload == "tick" {
            d.tick(now)
        } else if payload.is_empty() {
            0
        } else if let Ok(input) = serde_json::from_str(payload) {
            d.input(input, now)
        } else {
            0
        };
        flags | if d.capture == Mode::Idle { 1 } else { 2 }
    }
}

impl Dialog {
    fn device_label(&self, id: i32) -> &str {
        self.devices
            .iter()
            .find(|d| d.id == id)
            .map_or("未知手柄", Device::label)
    }
    fn tick(&mut self, now: Instant) -> i32 {
        if self.deadline.is_some_and(|t| now >= t) {
            if self.capture == Mode::Record {
                self.capture(Mode::Idle, now)
            }
            self.deadline = None;
            self.status = "没有收到手柄按键，请确认手柄已连接后重试".into();
            return 4;
        }
        let delay = Duration::from_millis(if self.long() {
            self.threshold
                .parse::<u64>()
                .unwrap_or(500)
                .clamp(100, 5000)
        } else {
            500
        });
        let mut last = None;
        for (&(id, k), held) in &mut self.held {
            if held.since.is_some_and(|t| now.duration_since(t) >= delay) {
                held.since = None;
                last = Some((id, k));
            }
        }
        if let Some((id, k)) = last.filter(|_| self.capture == Mode::Test) {
            self.status = format!("{} · {} · 长按", self.device_label(id), KEYS[k].2);
            return 4;
        }
        0
    }
    // 一个逻辑键可同时持有数字及轴来源，只有有效状态变化才报告按下或松开。
    fn update(&mut self, id: i32, k: usize, source: u8, value: f32, now: Instant) {
        if self.capture == Mode::Idle {
            return;
        }
        let state = self.held.entry((id, k)).or_default();
        let old = state.sources != 0;
        let active = state.sources & source != 0;
        let down = match (k, source) {
            (10 | 11, 2) => {
                if active {
                    value > 0.4
                } else {
                    value >= 0.6
                }
            }
            (14..=21, 2) => {
                if active {
                    value >= 0.35
                } else {
                    value >= 0.5
                }
            }
            _ => value >= 0.5,
        };
        if down {
            state.sources |= source
        } else {
            state.sources &= !source
        }
        let pressed = state.sources != 0;
        if pressed != old {
            state.since = pressed.then_some(now)
        }
        if self.capture == Mode::Record && !old && pressed {
            self.draft.pins[5].value = KEYS[k].0.into();
            if self.specific() && self.draft.pins[9].value.is_empty() {
                if let Some(d) = self.devices.iter().find(|d| d.id == id) {
                    d.bind(&mut self.draft)
                }
            }
            self.capture(Mode::Idle, now);
            self.status = format!("已录入：{} · {}", KEYS[k].2, self.device_label(id))
        } else if self.capture == Mode::Test && (old || pressed) {
            let label = self.device_label(id);
            let key = KEYS[k].2;
            if old != pressed {
                self.status = format!(
                    "{label} · {key} · {}",
                    if pressed { "按下" } else { "松开" }
                )
            } else if source == 2 && down {
                self.status = format!("{label} · {key} {value:.2}")
            }
        }
    }
    fn input(&mut self, input: Input, now: Instant) -> i32 {
        match input {
            Input::Devices { devices } => {
                self.devices = devices;
                self.held
                    .retain(|(id, _), _| self.devices.iter().any(|d| d.id == *id));
                let lost = if self.specific() {
                    !self.draft.pins[9].value.is_empty() && self.device().is_none()
                } else {
                    self.devices.is_empty()
                };
                if lost && self.capture == Mode::Record {
                    self.capture(Mode::Idle, now);
                    self.status = if self.devices.is_empty() {
                        NONE
                    } else {
                        MISSING
                    }
                    .into()
                }
                return 4;
            }
            _ if self.capture == Mode::Idle => return 0,
            Input::Digital {
                id,
                code,
                down,
                repeat,
            } => {
                let Some(k) = KEYS.iter().position(|v| code > 0 && v.1 == code) else {
                    return 0;
                };
                if repeat > 0 {
                    return 8;
                }
                self.update(id, k, 1, if down { 1. } else { 0. }, now)
            }
            Input::Motion { id, axes } => {
                let device = self.devices.iter().find(|d| d.id == id);
                let axis = |n| axes.iter().find(|v| v.0 == n).map(|v| v.1);
                let norm = |n| axis(n).map(|raw| device.map_or(raw, |d| d.normalized(n, raw)));
                let mut values = Vec::with_capacity(14);
                if axis(15).is_some() || axis(16).is_some() {
                    let x = axis(15).unwrap_or(0.);
                    let y = axis(16).unwrap_or(0.);
                    values.extend([(6, -x), (7, x), (4, -y), (5, y)]);
                }
                for (k, a, b) in [(10, 17, 23), (11, 18, 22)] {
                    if let Some(v) = norm(a).or_else(|| norm(b)) {
                        values.push((k, v))
                    }
                }
                for (k, a, b) in [(14, 0, 1), (18, 11, 14)] {
                    if axis(a).is_none() && axis(b).is_none() {
                        continue;
                    }
                    let (x, y) = (norm(a).unwrap_or(0.), norm(b).unwrap_or(0.));
                    let dir = if x.abs() >= y.abs() {
                        if x > 0. {
                            3
                        } else {
                            2
                        }
                    } else if y > 0. {
                        1
                    } else {
                        0
                    };
                    for n in 0..4 {
                        if n != dir {
                            values.push((k + n, 0.))
                        }
                    }
                    values.push((k + dir, x.abs().max(y.abs())));
                }
                if values.is_empty() {
                    return 0;
                }
                for (k, v) in values {
                    self.update(id, k, 2, v, now)
                }
            }
        }
        if self.capture != Mode::Idle {
            self.deadline = Some(now + Duration::from_secs(12))
        }
        12
    }
}
const KEY_HEIGHT: f32 = 56.;
const HEADER: f32 = 32.;
const KEY_TOTAL: f32 = 24. * KEY_HEIGHT + 5. * HEADER;
struct Layout {
    wide: bool,
    panel: Rect,
    area: Rect,
    list: f32,
    keys: f32,
    trigger: f32,
    max_scroll: f32,
}
impl Dialog {
    fn layout(&self, w: f32, h: f32) -> Layout {
        let wide = w > h;
        let width = (w - 32.).min(if wide { 720. } else { 420. });
        let list = if wide {
            (h * 0.42).min(340.)
        } else {
            (h * 0.24).min(220.)
        };
        let device = 76.
            + if self.specific() { 48. } else { 0. }
            + if self.hint().is_empty() { 0. } else { 40. };
        let keys = if wide { 0. } else { device };
        let key_end = keys + 76. + list + 52. + if self.status.is_empty() { 0. } else { 40. };
        let trigger = if wide { device } else { key_end };
        let end = trigger
            + 132.
            + if self.long() { 68. } else { 0. }
            + if self.error.is_empty() { 0. } else { 44. };
        let content = end.max(key_end);
        let height = (content + 112.).min(h - 24.);
        let panel = rect((w - width) * 0.5, (h - height) * 0.5, width, height);
        let area = rect(
            panel.x + 20.,
            panel.y + 60.,
            panel.w - 40.,
            (height - 112.).max(1.),
        );
        Layout {
            wide,
            panel,
            area,
            list,
            keys,
            trigger,
            max_scroll: (content - area.h).max(0.),
        }
    }
    pub(crate) fn scroll(&mut self, hit: i32, dy: f32, w: f32, h: f32) {
        let l = self.layout(w, h);
        if self.picker {
            self.device_scroll = (self.device_scroll + dy)
                .clamp(0., (self.devices.len() as f32 * 48. - (h - 144.)).max(0.));
            return;
        }
        let mut rest = dy;
        if (4100..=4123).contains(&hit) || hit == 4135 {
            let old = self.key_scroll;
            self.key_scroll = (old + dy).clamp(0., (KEY_TOTAL - l.list).max(0.));
            rest -= self.key_scroll - old;
        }
        self.form_scroll = (self.form_scroll.min(l.max_scroll) + rest).clamp(0., l.max_scroll)
    }
    pub(crate) fn draw(&self, s: &mut Scene, colors: [u32; 5]) {
        let [surface, tonal, primary, on, ink] = colors;
        let muted = if s.dark { 0xc7c7c7 } else { 0x585858 };
        let error = if s.dark { 0xffb4ab } else { 0xba1a1a };
        let (w, h) = (s.graph.w, s.graph.h);
        let l = self.layout(w, h);
        let b = l.panel;
        s.node(4134, b, "配置手柄", false);
        s.fill(b, 28., surface);
        s.label(rect(b.x + 20., b.y + 8., 96., 48.), 22., ink, "配置手柄");
        let dy = self.form_scroll.min(l.max_scroll);
        let cw = if l.wide {
            (l.area.w - 16.) / 2.
        } else {
            l.area.w
        };
        let (x, y) = (l.area.x, l.area.y - dy);
        let right = l.area.x + l.area.w - cw;
        let mut ui = Form {
            s,
            area: l.area,
            colors,
        };
        ui.text(rect(x, y, 32., 24.), "手柄", 15., ink);
        for n in 0..2 {
            ui.choice(
                4127 + n,
                rect(x + n as f32 * cw * 0.5, y + 26., cw * 0.5 - 2., 42.),
                ["任意手柄", "指定手柄"][n as usize],
                self.draft.pins[8].index == n,
            )
        }
        if self.specific() {
            let bound = &self.draft.pins[10].value;
            ui.text(
                rect(x, y + 74., cw - 108., 42.),
                if bound.is_empty() { "未绑定" } else { bound },
                14.,
                ink,
            );
            if self.devices.is_empty() {
                ui.text(
                    rect(x + cw - 104., y + 74., 104., 42.),
                    "选择手柄",
                    14.,
                    muted,
                )
            } else {
                ui.choice(
                    4132,
                    rect(x + cw - 104., y + 74., 104., 42.),
                    "选择手柄",
                    false,
                )
            }
            ui.lines(x, y + 118., cw, self.hint(), error);
        }
        let key_y = y + l.keys;
        ui.text(rect(right, key_y, 32., 24.), "按键", 15., ink);
        if let Some(k) = selected(&self.draft) {
            let duration = if self.long() {
                format!(" {}ms", self.threshold)
            } else {
                String::new()
            };
            ui.text(
                rect(right, key_y + 24., cw, 22.),
                &format!("{} {}{duration}", KEYS[k].2, self.draft.pins[6].show()),
                14.,
                ink,
            );
            ui.text(rect(right, key_y + 46., cw, 22.), KEYS[k].3, 12., muted)
        } else {
            ui.text(rect(right, key_y + 26., cw, 28.), "请选择按键", 14., ink)
        }
        let keys = rect(right, key_y + 72., cw, l.list);
        if let Some(clip) = keys.clip(l.area) {
            ui.area = clip;
            ui.s.node(4135, clip, "按键列表", false);
            let mut yy = keys.y - self.key_scroll;
            for (k, &(_, _, name, hint)) in KEYS.iter().enumerate() {
                if let Some(&(_, group)) = GROUPS.iter().find(|v| v.0 == k) {
                    ui.text(
                        rect(
                            right + 4.,
                            yy,
                            group.chars().count() as f32 * 14. + 4.,
                            HEADER,
                        ),
                        group,
                        13.,
                        primary,
                    );
                    yy += HEADER;
                }
                let row = rect(right, yy, cw, KEY_HEIGHT);
                let enabled = self.device().is_none_or(|d| d.available(k));
                let checked = selected(&self.draft) == Some(k);
                if let Some(bounds) = row.clip(clip) {
                    if checked {
                        ui.s.fill(bounds, 12., tonal)
                    }
                    if enabled {
                        ui.s.node(4100 + k as i32, bounds, name, checked)
                    }
                    ui.text(
                        rect(
                            right + 6.,
                            yy + 4.,
                            (name.chars().count() as f32 * 15.).min(cw - 40.),
                            24.,
                        ),
                        name,
                        14.,
                        if enabled { ink } else { muted },
                    );
                    let line = if enabled {
                        hint.into()
                    } else {
                        format!("{hint} · 不在线")
                    };
                    ui.text(
                        rect(
                            right + 6.,
                            yy + 28.,
                            (line.chars().count() as f32 * 10.).min(cw - 32.),
                            22.,
                        ),
                        &line,
                        12.,
                        muted,
                    );
                    if checked {
                        ui.text(
                            rect(right + cw - 30., yy + 14., 24., 24.),
                            "✓",
                            18.,
                            primary,
                        )
                    }
                }
                yy += KEY_HEIGHT
            }
            ui.area = l.area;
        }
        let capture_y = keys.y + keys.h + 6.;
        ui.choice(
            4130,
            rect(right, capture_y, cw / 2. - 3., 42.),
            if self.capture == Mode::Record {
                "取消录入"
            } else {
                "录入按键"
            },
            self.capture == Mode::Record,
        );
        ui.choice(
            4131,
            rect(right + cw / 2. + 3., capture_y, cw / 2. - 3., 42.),
            if self.capture == Mode::Test {
                "停止测试"
            } else {
                "测试输入"
            },
            self.capture == Mode::Test,
        );
        ui.lines(right, capture_y + 46., cw, &self.status, muted);
        let t = y + l.trigger;
        ui.text(rect(x, t, 64., 24.), "触发方式", 15., ink);
        for n in 0..3 {
            ui.choice(
                4124 + n,
                rect(x + cw / 3. * n as f32, t + 26., cw / 3. - 2., 42.),
                ["按下", "松开", "长按"][n as usize],
                self.draft.pins[6].index == n,
            )
        }
        let mut end = t + 74.;
        if self.long() {
            let field = rect(x, end + 6., cw, 52.);
            if let Some(v) = field.clip(l.area) {
                ui.s.fill(v, 6., if self.focused { primary } else { tonal });
                ui.s.node(4133, v, "长按阈值（毫秒）", self.focused);
            }
            ui.text(
                rect(x, end + 8., cw, 20.),
                "长按阈值（毫秒）",
                12.,
                if self.focused { on } else { muted },
            );
            ui.text(
                rect(x, end + 28., cw, 26.),
                &self.threshold,
                16.,
                if self.focused { on } else { ink },
            );
            end += 68.
        }
        if !self.error.is_empty() {
            ui.lines(x, end, cw, self.error, error);
            end += 44.
        }
        ui.lines(
            x,
            end,
            cw,
            "摇杆与扳机的轴值只在前台录入与测试中可用；后台只识别数字按键",
            muted,
        );
        let footer = b.y + b.h - 50.;
        s.button(
            55,
            rect(b.x + b.w - 164., footer, 72., 44.),
            "取消",
            surface,
            primary,
            14.,
            false,
        );
        s.button(
            4129,
            rect(b.x + b.w - 90., footer, 72., 44.),
            "保存",
            surface,
            primary,
            14.,
            false,
        );
        if self.picker {
            s.nodes.clear();
            s.node(50, s.graph, "取消", false);
            let height = (self.devices.len() as f32 * 48. + 104.).min(h - 40.);
            let y = (h - height) / 2.;
            s.fill(rect(b.x, y, b.w, height), 28., surface);
            s.label(rect(b.x, y, b.w, 52.), 20., ink, "选择手柄");
            for (n, d) in self.devices.iter().enumerate() {
                let yy = y + 52. + 48. * n as f32 - self.device_scroll;
                if yy + 48. <= y + 52. || yy >= y + height - 52. {
                    continue;
                }
                let checked = d.matches(&self.draft);
                if let Some(v) =
                    rect(b.x + 12., yy, b.w - 24., 48.).clip(rect(b.x, y + 52., b.w, height - 104.))
                {
                    if v.h > 12. {
                        s.button(
                            4200 + n as i32,
                            v,
                            d.label(),
                            if checked { tonal } else { surface },
                            ink,
                            14.,
                            checked,
                        )
                    }
                }
            }
            s.button(
                55,
                rect(b.x + b.w - 90., y + height - 52., 72., 44.),
                "取消",
                surface,
                primary,
                14.,
                false,
            )
        }
    }
}
// 只给可见部分建立命中区，列表和外层表单分别裁剪。
struct Form<'a> {
    s: &'a mut Scene,
    area: Rect,
    colors: [u32; 5],
}
impl Form<'_> {
    fn text(&mut self, b: Rect, text: &str, size: f32, color: u32) {
        if let Some(v) = b.clip(self.area).filter(|v| v.h >= size) {
            self.s.label(v, size, color, text)
        }
    }
    fn lines(&mut self, x: f32, y: f32, w: f32, text: &str, color: u32) {
        let letters: Vec<_> = text.chars().collect();
        for (i, line) in letters
            .chunks(((w / 12.) as usize).max(1))
            .take(2)
            .enumerate()
        {
            self.text(
                rect(x, y + i as f32 * 19., w, 19.),
                &line.iter().collect::<String>(),
                12.,
                color,
            )
        }
    }
    fn choice(&mut self, id: i32, b: Rect, name: &str, checked: bool) {
        let [_, tonal, primary, on, ink] = self.colors;
        if let Some(v) = b.clip(self.area).filter(|v| v.h >= 14.) {
            self.s.button(
                id,
                v,
                name,
                if checked { primary } else { tonal },
                if checked { on } else { ink },
                14.,
                checked,
            )
        }
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        catalog::index,
        graph::{key, Action},
        ABI,
    };

    fn dialog() -> Dialog {
        Dialog::new(&Model::new(index("GAMEPAD_START")))
    }
    fn digital(code: i32, down: bool) -> Input {
        Input::Digital {
            id: 3,
            code,
            down,
            repeat: 0,
        }
    }
    fn motion(axes: &[(i32, f32)]) -> Input {
        Input::Motion {
            id: 3,
            axes: axes.to_vec(),
        }
    }
    fn connected() -> Input {
        serde_json::from_str(r#"{"devices":[{"id":3,"name":"测试柄","descriptor":"id3","keys":[96,104],"ranges":[[17,-1,1,0],[0,-1,1,0.1],[1,-1,1,0.1]]}]}"#).unwrap()
    }
    #[test]
    fn recording_binds_device_and_stops() {
        let mut d = dialog();
        let now = Instant::now();
        d.input(connected(), now);
        d.draft.pins[8].index = 1;
        d.capture(Mode::Record, now);
        assert_eq!(d.input(digital(66, true), now), 0);
        d.input(digital(96, true), now);
        assert!(d.capture == Mode::Idle);
        assert_eq!(d.draft.pins[5].value, "BUTTON_SOUTH");
        assert_eq!(d.draft.pins[9].value, "id3");
        assert_eq!(d.draft.pins[10].value, "测试柄");
        assert!(!d.device().unwrap().available(1));
        assert!(d.device().unwrap().available(16));
        assert_eq!(summary(&d.draft).unwrap(), "A（下方） · 按下 · 测试柄");
        d.capture(Mode::Record, now);
        d.input(Input::Devices { devices: vec![] }, now);
        assert_eq!(d.status, NONE);
        assert!(d.capture == Mode::Idle);
        d.draft.pins[8].index = 0;
        assert!(d.validate());
        assert_eq!(d.draft.pins[9].value, "");
    }
    #[test]
    fn merge_trigger_sources_and_switch_stick_direction() {
        let mut d = dialog();
        let now = Instant::now();
        d.input(connected(), now);
        d.capture(Mode::Test, now);
        d.input(motion(&[(17, 0.22), (23, 0.)]), now);
        assert_eq!(d.held[&(3, 10)].sources, 2);
        d.input(digital(104, true), now);
        d.input(motion(&[(17, 0.)]), now);
        assert_eq!(d.held[&(3, 10)].sources, 3);
        d.input(digital(104, false), now);
        assert_eq!(d.held[&(3, 10)].sources, 2);
        d.input(motion(&[(17, -0.25)]), now);
        assert_eq!(d.held[&(3, 10)].sources, 0);
        d.input(motion(&[(0, 0.6), (1, 0.6)]), now);
        assert_eq!(d.held[&(3, 17)].sources, 2);
        d.input(motion(&[(0, 0.1), (1, -0.8)]), now);
        assert_eq!(d.held[&(3, 17)].sources, 0);
        assert_eq!(d.held[&(3, 14)].sources, 2);
        d.input(motion(&[(0, 0.), (1, -0.36)]), now);
        assert_eq!(d.held[&(3, 14)].sources, 2);
        d.input(motion(&[(1, 0.04)]), now);
        assert_eq!(d.held[&(3, 14)].sources, 0);
    }
    #[test]
    fn threshold_range_deadline_and_timeout() {
        let mut d = dialog();
        assert!(!d.validate());
        d.draft.pins[5].value = "START".into();
        d.draft.pins[6].index = 2;
        for (text, expected) in [
            ("", false),
            ("99", false),
            ("5001", false),
            ("5000", true),
            ("100", true),
        ] {
            d.focus_threshold();
            d.edit(text);
            assert_eq!(d.validate(), expected)
        }
        let now = Instant::now();
        d.capture(Mode::Test, now);
        d.input(digital(108, true), now);
        assert_eq!(d.tick(now + Duration::from_millis(99)), 0);
        assert_eq!(d.tick(now + Duration::from_millis(100)), 4);
        assert!(d.status.ends_with("长按"));
        assert_eq!(d.tick(now + Duration::from_millis(101)), 0);
        d.capture(Mode::Record, now);
        assert_eq!(d.tick(now + Duration::from_secs(12)), 4);
        assert!(d.capture == Mode::Idle);
    }
    #[test]
    fn dialog_input_save_and_undo() {
        let mut r = Runtime::default();
        let id = r.attach(ABI, 0, 0);
        r.page = 4;
        r.demo.graph = Graph::default();
        r.demo.graph.add(Action::from_def(index("GAMEPAD_START")));
        let tap = |r: &mut Runtime, hit| {
            let s = r.layout(id, 412., 850., 1., false, 0).unwrap();
            let b = s
                .nodes
                .iter()
                .find(|v| v.id == hit)
                .expect("手柄控件可见")
                .bounds;
            assert_eq!(s.hit(b.x + b.w * 0.5, b.y + b.h * 0.5), hit);
            r.activate(id, hit)
        };
        tap(&mut r, key(0, 23));
        assert_eq!(r.gamepad_event(id, ""), 1);
        tap(&mut r, 4130);
        assert_eq!(
            r.gamepad_event(id, r#"{"id":3,"code":96,"down":true,"repeat":0}"#),
            13
        );
        tap(&mut r, 4126);
        assert_eq!(tap(&mut r, 4133), 21);
        r.edit("602".into(), 3, 3, -1, -1);
        tap(&mut r, 4129);
        assert_eq!(r.gamepad_event(id, ""), 0);
        assert_eq!(
            r.demo.graph.cards[&0].model.as_ref().unwrap().pins[7].value,
            "602"
        );
        r.demo.graph.history(false);
        assert_eq!(
            r.demo.graph.cards[&0].model.as_ref().unwrap().pins[7].value,
            "500"
        );
    }
}
