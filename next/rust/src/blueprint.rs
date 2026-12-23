//! P0 静态样例。按基线的 dp 尺寸绘制，不读取旧图，也不把压力测试网格当作任务。
use super::{
    scene::{rect, Scene},
    START,
};
#[derive(Default)]
pub struct Demo {
    pub compact: bool,
    pub menu: bool,
    pub dynamic: bool,
    collapsed: [bool; 2],
    locked: [bool; 2],
    flags: [bool; 3],
    long: bool,
}

// 卡片内的相对坐标只在一次变换中应用相机倍率。
struct Card<'a> {
    s: &'a mut Scene,
    x: f32,
    y: f32,
    z: f32,
    bg: u32,
    fg: u32,
    text: u32,
    border: u32,
}
impl Card<'_> {
    fn area(&self, x: f32, y: f32, w: f32, h: f32) -> super::scene::Rect {
        rect(
            self.x + x * self.z,
            self.y + y * self.z,
            w * self.z,
            h * self.z,
        )
    }
    fn box_at(&mut self, x: f32, y: f32, w: f32, h: f32, r: f32, color: u32) {
        self.s.fill(self.area(x, y, w, h), r * self.z, color);
    }
    #[allow(clippy::too_many_arguments)]
    fn title(&mut self, x: f32, y: f32, w: f32, h: f32, size: f32, c: u32, text: &str) {
        self.s.label(self.area(x, y, w, h), size * self.z, c, text);
    }
    #[allow(clippy::too_many_arguments)]
    fn hit(&mut self, id: i32, x: f32, y: f32, w: f32, h: f32, name: &str, on: bool) {
        self.s.node(id, self.area(x, y, w, h), name, on);
    }
    fn outline(&mut self, x: f32, y: f32, w: f32, h: f32, r: f32, c: u32) {
        self.box_at(x, y, w, h, r, c);
        self.box_at(x + 1., y + 1., w - 2., h - 2., (r - 1.).max(0.), self.bg);
    }
    fn copy(&mut self, x: f32, y: f32) {
        self.box_at(x, y + 3., 2., 19., 1., self.fg);
        self.box_at(x, y + 20., 15., 2., 1., self.fg);
        self.outline(x + 4., y, 15., 18., 2., self.fg);
    }
    fn header(&mut self, w: f32, h: f32, i: usize, locked: bool, collapsed: bool) {
        self.box_at(0., 2., w, h, 16., self.border);
        self.outline(0., 0., w, h, 16., self.border);
        let t = if i == 0 { 0. } else { 36. };
        self.title(
            8.,
            t,
            66.,
            36.,
            16.,
            self.fg,
            if i == 0 {
                "手动执行"
            } else {
                "弹出提示"
            },
        );
        self.title(w - 36., t, 36., 36., 22., self.text, "✎");
        let y = t + 54.;
        self.box_at(5., y - 9., 26., 18., 9., self.fg);
        self.box_at(12., y - 6., 12., 12., 6., self.bg);
        self.box_at(15., y - 3., 6., 6., 3., self.fg);
        if collapsed {
            self.title(1., y - 17., 34., 34., 28., self.text, "╱")
        }
        self.hit(
            30 + i as i32,
            0.,
            y - 18.,
            36.,
            36.,
            "展开或收起",
            !collapsed,
        );
        let x = w - 90.;
        self.outline(x - 6., y - 12., 12., 16., 6., self.fg);
        if !locked {
            self.box_at(x - 7., y - 8., 4., 5., 0., self.bg)
        }
        self.box_at(x - 9., y - 4., 18., 15., 3., self.fg);
        self.box_at(x - 2., y + 1., 4., 4., 2., self.bg);
        self.hit(32 + i as i32, x - 17., y - 18., 34., 36., "锁定", locked);
        self.copy(w - 64., y - 11.);
        self.box_at(w - 26., y - 7., 16., 18., 2., 0xbb3638);
        self.box_at(w - 28., y - 10., 20., 3., 1., 0xbb3638);
        self.box_at(w - 22., y - 12., 8., 3., 1., 0xbb3638);
        for dx in [16., 22.] {
            self.box_at(w - dx, y - 4., 2., 12., 1., self.bg)
        }
        self.title(
            w - 42.,
            h - 56.,
            36.,
            20.,
            11.,
            self.text,
            if i == 0 { "0,0" } else { "0,48" },
        );
    }
    fn pin(&mut self, y: f32, label: &str, c: u32) {
        self.outline(
            0.,
            y - 9.,
            18.,
            18.,
            if label == "应用或界面" { 3. } else { 9. },
            c,
        );
        self.title(
            25.,
            y - 13.,
            label.chars().count() as f32 * 12.5,
            26.,
            12.,
            self.text,
            label,
        );
    }
    fn switch(&mut self, id: i32, x: f32, y: f32, on: bool, name: &str) {
        let color = if on { self.fg } else { self.text };
        self.outline(x, y - 12., 39., 24., 12., color);
        if on {
            self.box_at(x, y - 12., 39., 24., 12., color)
        }
        let r = if on { 9. } else { 6. };
        self.box_at(
            x + if on { 18. } else { 6. },
            y - r,
            r * 2.,
            r * 2.,
            r,
            if on { self.bg } else { color },
        );
        self.copy(x + 52., y - 11.);
        self.hit(id, x - 3., y - 16., 45., 32., name, on);
    }
    fn select(&mut self, x: f32, y: f32, w: f32, name: &str) {
        self.outline(x, y - 14., w, 28., 14., self.text);
        self.title(x + 3., y - 13., w - 22., 26., 13., self.fg, name);
        self.title(x + w - 22., y - 14., 18., 24., 17., self.fg, "⌄");
        self.copy(x + w + 12., y - 11.);
    }
    fn exec(&mut self, y: f32, input: bool) {
        self.title(
            14.,
            if input { y + 9. } else { y - 28. },
            36.,
            19.,
            11.,
            self.text,
            "执行",
        );
        self.box_at(23., y - 8., 18., 11., 2., self.fg);
        for j in 0..8 {
            self.box_at(
                23. + j as f32,
                y + 2. + j as f32,
                18. - j as f32 * 2.,
                1.2,
                0.,
                self.fg,
            )
        }
    }
}
impl Demo {
    pub fn toggle(&mut self, id: i32, enabled: &mut bool) {
        let flip = |b: &mut bool| *b = !*b;
        match id {
            30 | 31 => flip(&mut self.collapsed[(id - 30) as usize]),
            32 | 33 => flip(&mut self.locked[(id - 32) as usize]),
            34 => flip(enabled),
            35..=37 => flip(&mut self.flags[(id - 35) as usize]),
            38 => flip(&mut self.long),
            _ => {}
        }
    }

    // 背景、纵向执行线和卡片同用内容坐标，工具栏最后覆盖并优先命中。
    #[allow(clippy::too_many_arguments)]
    pub fn draw(
        &self,
        s: &mut Scene,
        w: f32,
        h: f32,
        zoom: f32,
        pan: [f32; 2],
        task: &(String, bool),
        sample: bool,
        elapsed: Option<u64>,
        primary: u32,
        tonal: u32,
        on: u32,
        ink: u32,
        sub: u32,
        grid: u32,
    ) {
        let z = zoom * 0.75;
        let x = (w - 312. * 0.75) / 2. + pan[0];
        let y = 62. + pan[1];
        let bg = if s.dark { 0x15131b } else { 0xfcf9ff };
        s.graph = rect(0., 0., w, h);
        s.fill(s.graph, 0., bg);
        let step = if z < 0.5 { 60. * z } else { 12. * z };
        for i in 0..2 {
            let origin = [x, y][i];
            let mut a = origin.rem_euclid(step);
            while a < [w, h][i] {
                let k = ((a - origin) / step).round() as i32;
                let thickness = if k == 0 {
                    1.4
                } else if k % 10 == 0 {
                    0.7
                } else {
                    0.32
                };
                s.fill(
                    if i == 0 {
                        rect(a, 0., thickness, h)
                    } else {
                        rect(0., a, w, thickness)
                    },
                    0.,
                    grid,
                );
                a += step;
            }
        }
        if sample {
            let first = self.compact || self.collapsed[0];
            let last = self.compact || self.collapsed[1];
            let h1 = if first { 144. } else { 378. };
            let h2 = if last { 180. } else { 234. };
            let dark = s.dark;
            let mut card = Card {
                s,
                x,
                y,
                z,
                bg: tonal,
                fg: primary,
                text: ink,
                border: if dark { 0x796e92 } else { 0xb3a6d3 },
            };
            card.box_at(30., h1 - 5., 4., 64., 2., primary);
            card.header(312., h1, 0, self.locked[0], first);
            if !first {
                for (i, title) in [
                    "启用",
                    "重入策略",
                    "中断条件",
                    "执行时显示",
                    "应用或界面",
                    "显示模式",
                    "自动展开",
                ]
                .iter()
                .enumerate()
                {
                    card.pin(
                        90. + i as f32 * 36.,
                        title,
                        if i == 2 || i == 6 { 0xc23943 } else { sub },
                    );
                }
                card.title(230., 76., 58., 28., 12., ink, "触发界面");
                card.outline(294., 81., 18., 18., 9., sub);
                card.switch(34, 66., 90., task.1, "启用");
                card.select(88., 126., 84., "重新执行");
                card.switch(35, 90., 162., self.flags[0], "中断条件");
                card.switch(36, 102., 198., self.flags[1], "执行时显示");
                card.title(94., 216., 52., 36., 23., ink, "▣ ⠿");
                card.copy(163., 223.);
                card.select(88., 270., 84., "集合显示");
                card.switch(37, 90., 306., self.flags[2], "自动展开");
            }
            card.exec(h1 - 9., false);
            card.y += (h1 + 54.) * z;
            card.header(190., h2, 1, self.locked[1], last);
            card.exec(9., true);
            if !last {
                card.pin(126., "内容", 0xc047b2);
                card.outline(60., 111., 85., 30., 15., sub);
                card.title(60., 111., 85., 30., 13., primary, "运行成功");
                card.copy(156., 115.);
                card.pin(162., "时长", 0x2364b5);
                card.select(60., 162., 52., if self.long { "长" } else { "短" });
                card.hit(38, 60., 147., 52., 30., "时长", self.long);
            }
            card.exec(h2 - 9., false);
        } else {
            s.label(
                rect(0., h / 2. - 22., w, 44.),
                14.,
                sub,
                "空白蓝图 · P0 仅展示示例",
            );
        }
        let unit = if w >= 400. { 36. } else { 32. };
        let left = (w - unit * 6. - 24.).clamp(48., 140.);
        s.fill(rect(8., 8., left, 36.), 18., tonal);
        s.label(rect(8., 8., 36., 36.), 21., primary, "←");
        s.label(rect(42., 8., left - 38., 36.), 16., primary, &task.0);
        s.node(24, rect(8., 8., left, 36.), "返回", false);
        let x = w - unit * 6. - 8.;
        s.fill(rect(x, 8., unit * 6., 36.), 18., tonal);
        for (i, icon) in [
            "↶",
            "↷",
            "⚲",
            if elapsed.is_some() { "■" } else { "▶" },
            "▣",
            "•••",
        ]
        .iter()
        .enumerate()
        {
            let b = rect(x + i as f32 * unit, 8., unit, 36.);
            let active = i == 5 || i == 3 && sample;
            s.label(
                b,
                if i == 5 { 13. } else { 19. },
                if active { primary } else { sub },
                icon,
            );
            if i == 3 && sample {
                s.node(
                    START,
                    b,
                    if elapsed.is_some() {
                        "停止"
                    } else {
                        "运行"
                    },
                    elapsed.is_some(),
                )
            }
            if i == 5 {
                s.node(41, b, "更多", self.menu)
            }
        }
        if self.menu {
            s.button(
                42,
                rect(w - 166., 50., 158., 48.),
                "适应整图",
                tonal,
                primary,
                15.,
                false,
            );
        }
        s.fill(rect(w / 2. - 64., h - 56., 128., 44.), 22., tonal);
        s.button(
            40,
            rect(w / 2. - 62., h - 55., 40., 42.),
            "◉",
            tonal,
            primary,
            21.,
            self.compact,
        );
        s.nodes.last_mut().unwrap().title = "展开或收起样例".into();
        s.fill(rect(w / 2. - 17., h - 51., 34., 34.), 17., primary);
        s.label(rect(w / 2. - 17., h - 51., 34., 34.), 22., on, "＋");
        s.button(
            42,
            rect(w / 2. + 22., h - 55., 40., 42.),
            "↻",
            tonal,
            primary,
            21.,
            false,
        );
        s.nodes.last_mut().unwrap().title = "复位视图".into();
        if let Some(n) = elapsed {
            s.label(
                rect(8., h - 50., 74., 32.),
                13.,
                primary,
                &format!("{:02}:{:02}", n / 60, n % 60),
            )
        }
    }
}
