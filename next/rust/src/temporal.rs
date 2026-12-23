//! 定时动作使用本地时分、UTC 日期和毫秒间隔，选择器确认前不改动作。
use super::*;
use crate::scene::Scene;
use std::time::{SystemTime, UNIX_EPOCH};
const DAY: i64 = 86_400_000;
const MIN: i64 = 60_000;
fn now() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as i64
}
#[cfg(target_os = "android")]
fn offset(ms: i64) -> i64 {
    let stamp = (ms / 1000) as libc::time_t;
    let mut date = std::mem::MaybeUninit::<libc::tm>::uninit();
    // localtime_r 成功时才读取由系统写入的本地时区偏移（包含夏令时）。
    unsafe {
        if libc::localtime_r(&stamp, date.as_mut_ptr()).is_null() {
            return 0;
        }
        {
            #[cfg(target_pointer_width = "64")]
            let seconds = date.assume_init().tm_gmtoff;
            #[cfg(target_pointer_width = "32")]
            let seconds = i64::from(date.assume_init().tm_gmtoff);
            seconds * 1000
        }
    }
}
#[cfg(not(target_os = "android"))]
fn offset(_: i64) -> i64 {
    0
}
fn today() -> i64 {
    let t = now();
    (t + offset(t)).div_euclid(DAY)
}
pub(super) fn init(p: &mut Pin) {
    match p.class() {
        "PinDate" => p.value = (today() * DAY).to_string(),
        "PinTime" => p.value = (now() / MIN * MIN).to_string(),
        _ => {}
    }
}
// 公历按 400 年一轮，以三月作为第一月，闰日位于当年结尾。
fn date(day: i64) -> (i64, i64, i64) {
    let n = day + 719468;
    let cycle = n.div_euclid(146097);
    let rem = n.rem_euclid(146097);
    let y = (rem - rem / 1460 + rem / 36524 - rem / 146096) / 365;
    let doy = rem - (y * 365 + y / 4 - y / 100);
    let m = (5 * doy + 2) / 153;
    let d = doy - (153 * m + 2) / 5 + 1;
    (
        cycle * 400 + y + i64::from(m >= 10),
        if m < 10 { m + 3 } else { m - 9 },
        d,
    )
}
fn month_start(day: i64) -> i64 {
    day - date(day).2 + 1
}
fn number(p: &Pin) -> i64 {
    p.value.parse().unwrap_or_default()
}
fn minutes(p: &Pin) -> i64 {
    let n = number(p);
    (if p.class() == "PinTime" {
        n + offset(n)
    } else {
        n
    }) / MIN
}
pub(crate) fn caption(p: &Pin) -> String {
    if p.class() == "PinDate" {
        let (y, m, d) = date(number(p) / DAY);
        return if y == date(today()).0 {
            format!("{m}月{d}日")
        } else {
            format!("{y}年{m}月{d}日")
        };
    }
    let t = minutes(p);
    if p.class() == "PinTime" {
        return format!(
            "{}时{}分0秒",
            t.div_euclid(60).rem_euclid(24),
            t.rem_euclid(60)
        );
    }
    let mut label = String::new();
    if t >= 60 {
        label.push_str(&format!("{}小时", t / 60))
    }
    if t % 60 > 0 {
        label.push_str(&format!("{}分钟", t % 60))
    }
    label
}
fn duration(minutes: i64, last: i64) -> i64 {
    if minutes == 0 && last == 0 {
        DAY
    } else {
        minutes * MIN
    }
}
impl Graph {
    fn temporal_pin(&self, k: i32) -> Option<&Pin> {
        let (i, f) = decode(k);
        self.cards.get(&i)?.model.as_ref()?.pin(f).filter(|p| {
            !(p.dynamic && p.title == "针脚名")
                && matches!(p.class(), "PinDate" | "PinTime" | "PinPeriodic")
        })
    }
    // 状态为选中日和显示月份首日，或选中时分和当前表盘。
    pub(crate) fn open_temporal(&mut self, k: i32) -> i32 {
        let Some(p) = self.temporal_pin(k) else {
            return 0;
        };
        let (i, f) = decode(k);
        if p.class() == "PinDate" && f >= 65536 {
            self.update(i, |a| {
                a.model.as_mut().unwrap().pin_mut(f).unwrap().value = (today() * DAY).to_string()
            });
            return 1;
        }
        self.temporal = if p.class() == "PinDate" {
            let day = number(p).div_euclid(DAY);
            [day, month_start(day), 0]
        } else {
            [minutes(p).rem_euclid(1440), 0, 0]
        };
        self.popup = k;
        1
    }
    pub(crate) fn temporal_action(&mut self, hit: i32) -> i32 {
        let Some(p) = self.temporal_pin(self.popup) else {
            return 0;
        };
        let [v, mode, _] = self.temporal;
        match hit {
            300 => {
                let ms = match p.class() {
                    "PinDate" => v * DAY,
                    "PinPeriodic" => duration(v, number(p)),
                    _ => {
                        let raw = number(p);
                        let local = (raw + offset(raw)).div_euclid(DAY) * DAY + v * MIN;
                        local - offset(local - offset(raw))
                    }
                };
                let (i, f) = decode(self.popup);
                self.update(i, |a| {
                    a.model.as_mut().unwrap().pin_mut(f).unwrap().value = ms.to_string()
                });
                self.popup = 0;
            }
            301 => self.popup = 0,
            302 if date(mode).0 >= 1900 => self.temporal[1] = month_start(mode - 1),
            303 if date(mode).0 <= 2100 => self.temporal[1] = month_start(mode + 31),
            304 | 305 => self.temporal[1] = (hit - 304) as i64,
            310..=340 => self.temporal[0] = mode + (hit - 310) as i64,
            350..=373 => {
                self.temporal[0] = (hit - 350) as i64 * 60 + v % 60;
                self.temporal[1] = 1;
            }
            380..=439 => self.temporal[0] = v / 60 * 60 + (hit - 380) as i64,
            _ => return 0,
        }
        1
    }
    pub(crate) fn draw_temporal(
        &self,
        s: &mut Scene,
        [surface, tonal, primary, on, ink]: [u32; 5],
    ) -> bool {
        let Some(p) = self.temporal_pin(self.popup) else {
            return false;
        };
        let [v, mode, _] = self.temporal;
        let screen = s.graph;
        let calendar = p.class() == "PinDate";
        let landscape = screen.w > screen.h && screen.h < 520.;
        let (w, h) = if landscape {
            (550., 372.)
        } else {
            (344., 510.)
        };
        let scale = (screen.w / (w + 16.)).min(screen.h / (h + 16.)).min(1.);
        let x = screen.x + (screen.w - w * scale) / 2.;
        let y = screen.y + (screen.h - h * scale) / 2.;
        let area = |a: f32, b: f32, c: f32, d: f32| {
            rect(x + a * scale, y + b * scale, c * scale, d * scale)
        };
        let unit = |v: f32| v * scale;
        let (ox, oy) = if landscape { (206., 0.) } else { (0., 138.) };
        let left = if landscape { 103. } else { 172. };
        let top = if landscape { 94. } else { 0. };
        s.fill(area(0., 0., w, h), unit(28.), surface);
        s.node(90, area(0., 0., w, h), "选择器", false);
        if calendar {
            let (_, month, day) = date(v);
            s.label(area(24., top + 14., 64., 32.), unit(14.), ink, "选择日期");
            s.label(
                area(16., top + 50., left * 2. - 32., 64.),
                unit(27.),
                ink,
                &format!("{month}月{day}日"),
            );
            let (year, month, _) = date(mode);
            s.label(
                area(ox + 16., oy, 140., 48.),
                unit(14.),
                ink,
                &format!("{year}年{month}月"),
            );
            for (id, pos, text, title) in [(302, 228., "‹", "上个月"), (303, 280., "›", "下个月")]
            {
                let b = area(ox + pos, oy, 48., 48.);
                s.label(b, unit(26.), ink, text);
                s.node(id, b, title, false);
            }
            for (i, name) in ["日", "一", "二", "三", "四", "五", "六"]
                .iter()
                .enumerate()
            {
                s.label(
                    area(ox + 18. + i as f32 * 44., oy + 46., 44., 32.),
                    unit(13.),
                    ink,
                    name,
                );
            }
            let start = (mode + 4).rem_euclid(7);
            let first = (now() - 2 * DAY + DAY - 1) / DAY;
            let today = today();
            for n in 0..month_start(mode + 31) - mode {
                let k = start + n;
                let b = area(
                    ox + 20. + (k % 7) as f32 * 44.,
                    oy + 78. + (k / 7) as f32 * 40.,
                    40.,
                    40.,
                );
                let selected = mode + n == v;
                if selected {
                    s.fill(b, unit(20.), primary)
                } else if mode + n == today {
                    s.fill(b, unit(20.), primary);
                    s.fill(
                        rect(b.x + scale, b.y + scale, b.w - 2. * scale, b.h - 2. * scale),
                        unit(19.),
                        surface,
                    );
                }
                let enabled = mode + n >= first;
                s.label(
                    b,
                    unit(14.),
                    if selected {
                        on
                    } else if enabled {
                        ink
                    } else {
                        0x999999
                    },
                    &(n + 1).to_string(),
                );
                if enabled {
                    s.node(310 + n as i32, b, &format!("{}日", n + 1), selected)
                }
            }
        } else {
            if p.class() == "PinPeriodic" {
                s.label(
                    area(8., top + 6., left * 2. - 16., 20.),
                    unit(12.),
                    ink,
                    "未设置间隔时设置00:00为间隔24小时",
                );
                s.label(
                    area(8., top + 26., left * 2. - 16., 20.),
                    unit(12.),
                    ink,
                    "有间隔时设置00:00为移除间隔",
                );
            } else {
                s.label(area(24., top + 10., 64., 32.), unit(14.), ink, "选择时间")
            }
            for (n, i) in [v / 60, v % 60].into_iter().enumerate() {
                let selected = mode == n as i64;
                let b = area(left - 86. + n as f32 * 96., top + 52., 76., 72.);
                s.fill(b, unit(12.), if selected { primary } else { tonal });
                s.label(
                    b,
                    unit(40.),
                    if selected { on } else { ink },
                    &format!("{i:02}"),
                );
                s.node(
                    304 + n as i32,
                    b,
                    if n == 0 { "小时" } else { "分钟" },
                    selected,
                );
            }
            s.label(area(left - 10., top + 52., 20., 72.), unit(34.), ink, "∶");
            let (cx, cy) = (ox + 172., oy + 158.);
            s.fill(area(cx - 136., cy - 136., 272., 272.), unit(136.), tonal);
            let ticks = if mode == 0 { 24 } else { 60 };
            let selected = if mode == 0 { v / 60 } else { v % 60 };
            for n in 0..ticks {
                let t = n as f32 * std::f32::consts::TAU / if mode == 0 { 12. } else { 60. };
                let radius = if mode == 0 && !(1..=12).contains(&n) {
                    72.
                } else {
                    112.
                };
                let (dx, dy) = (t.sin() * radius, -t.cos() * radius);
                let b = area(cx + dx - 20., cy + dy - 20., 40., 40.);
                let active = n == selected;
                if active {
                    for i in 0..56 {
                        let k = i as f32 / 56.;
                        s.fill(
                            area(cx + dx * k - 1.3, cy + dy * k - 1.3, 2.6, 2.6),
                            unit(1.3),
                            primary,
                        );
                    }
                    s.fill(b, unit(20.), primary);
                }
                let text = if mode == 1 || n == 0 {
                    format!("{n:02}")
                } else {
                    n.to_string()
                };
                if mode == 0 || n % 5 == 0 {
                    s.label(b, unit(15.), if active { on } else { ink }, &text)
                } else if active {
                    s.fill(area(cx + dx - 2., cy + dy - 2., 4., 4.), unit(2.), on)
                }
                let hit = if mode == 0 {
                    b
                } else {
                    area(cx + dx - 6., cy + dy - 6., 12., 12.)
                };
                s.node(
                    if mode == 0 { 350 } else { 380 } + n as i32,
                    hit,
                    &text,
                    active,
                );
            }
            s.fill(area(cx - 4., cy - 4., 8., 8.), unit(4.), primary);
        }
        for (id, text, dx) in [(301, "取消", 152.), (300, "确定", 80.)] {
            let b = area(w - dx, h - 52., 68., 44.);
            s.label(b, unit(14.), primary, text);
            s.node(id, b, text, false);
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn month_edges_and_periodic_midnight() {
        assert_eq!(date(0), (1970, 1, 1));
        assert_eq!(date(19782), (2024, 2, 29));
        assert_eq!(date(month_start(19782) + 29), (2024, 3, 1));
        assert_eq!(duration(0, 0), DAY);
        assert_eq!(duration(0, DAY), 0);
        assert_eq!(duration(0, MIN), 0);
    }
    #[test]
    fn clock_draft_confirm_and_undo() {
        let mut g = Graph::default();
        g.add(Action::from_def(index("TIME_START")));
        let m = g.cards[&0].model.as_ref().unwrap();
        let key_for = |class: &str| {
            key(
                0,
                field(
                    m.pins.iter().find(|p| p.class() == class).unwrap().uid,
                    VALUE,
                ),
            )
        };
        let periodic = key_for("PinPeriodic");
        let date = key_for("PinDate");
        let time = key_for("PinTime");
        for k in [date, time, periodic] {
            assert_eq!(g.edit_pin(k), 1);
            let before = number(g.temporal_pin(k).unwrap());
            for (w, h) in [(412., 850.), (850., 412.)] {
                let mut scene = Scene {
                    graph: rect(0., 0., w, h),
                    ..Default::default()
                };
                assert!(g.draw_temporal(&mut scene, [0; 5]));
                for n in scene.nodes {
                    assert!(
                        n.bounds.x >= 0.
                            && n.bounds.y >= 0.
                            && n.bounds.x + n.bounds.w <= w
                            && n.bounds.y + n.bounds.h <= h
                    );
                }
            }
            g.temporal_action(if k == date { 303 } else { 373 });
            g.temporal_action(301);
            assert_eq!(before, number(g.temporal_pin(k).unwrap()));
        }
        g.edit_pin(periodic);
        g.temporal_action(373);
        g.temporal_action(439);
        g.temporal_action(300);
        assert_eq!(caption(g.temporal_pin(periodic).unwrap()), "23小时59分钟");
        g.history(false);
        assert_eq!(number(g.temporal_pin(periodic).unwrap()), 0);
    }
}
