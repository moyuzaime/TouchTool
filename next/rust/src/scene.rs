use super::*;

#[derive(Default, Clone, Copy)]
pub struct Rect {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}
pub(crate) fn rect(x: f32, y: f32, w: f32, h: f32) -> Rect {
    Rect { x, y, w, h }
}
impl Rect {
    pub fn contains(self, x: f32, y: f32) -> bool {
        x >= self.x && y >= self.y && x < self.x + self.w && y < self.y + self.h
    }
    pub fn clip(self, r: Rect) -> Option<Rect> {
        let x = self.x.max(r.x);
        let y = self.y.max(r.y);
        let w = (self.x + self.w).min(r.x + r.w) - x;
        let h = (self.y + self.h).min(r.y + r.h) - y;
        (w > 0. && h > 0.).then_some(rect(x, y, w, h))
    }
}
#[derive(Clone)]
pub struct Item {
    pub bounds: Rect,
    pub radius: f32,
    pub color: u32,
    pub text: String,
    pub size: f32,
}
pub struct Node {
    pub id: i32,
    pub bounds: Rect,
    pub title: String,
    pub selected: bool,
}
#[derive(Default)]
pub struct Scene {
    pub items: Vec<Item>,
    pub nodes: Vec<Node>,
    pub dark: bool,
    pub graph: Rect,
}
impl Scene {
    pub(crate) fn fill(&mut self, bounds: Rect, radius: f32, color: u32) {
        self.items.push(Item {
            bounds,
            radius,
            color,
            text: String::new(),
            size: 0.,
        })
    }
    pub(crate) fn label(&mut self, bounds: Rect, size: f32, color: u32, text: &str) {
        if !text.is_empty() {
            self.items.push(Item {
                bounds,
                radius: 0.,
                color,
                text: text.to_owned(),
                size,
            })
        }
    }
    pub(crate) fn node(&mut self, id: i32, bounds: Rect, title: &str, selected: bool) {
        self.nodes.push(Node {
            id,
            bounds,
            title: title.replace(['\n', '\r', '\t'], " "),
            selected,
        })
    }
    pub fn hit(&self, x: f32, y: f32) -> i32 {
        self.nodes
            .iter()
            .rev()
            .find(|n| n.bounds.contains(x, y))
            .map_or(0, |n| n.id)
    }
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn button(
        &mut self,
        id: i32,
        b: Rect,
        title: &str,
        bg: u32,
        fg: u32,
        font: f32,
        selected: bool,
    ) {
        self.fill(b, 24., bg);
        self.label(
            b,
            font.min((b.w - 8.) / title.chars().count() as f32),
            fg,
            title,
        );
        self.node(id, b, title, selected);
    }
}
impl Runtime {
    // 布局与命中使用相同的 dp 坐标，窗口缩小时优先保证输入与操作区可用。
    pub fn layout(
        &mut self,
        id: u64,
        w: f32,
        h: f32,
        font: f32,
        night: bool,
        accent: u32,
    ) -> Option<&Scene> {
        if w < 1. || h < 1. {
            return None;
        }
        let window = self.windows.get_mut(&id)?;
        let dark = self.dark.unwrap_or(night);
        let mut s = Scene {
            dark,
            ..Scene::default()
        };
        let (bg, ink, sub, surface, tonal, mut primary, on, grid, green) = if dark {
            (
                0x121318, 0xf1effa, 0xc3bfd3, 0x272831, 0x39354e, 0xc9baff, 0x302360, 0x41404c,
                0x81dbbf,
            )
        } else {
            (
                0xf7f6fd, 0x1d1b29, 0x59586c, 0xffffff, 0xe8e3fc, 0x5946ac, 0xffffff, 0xdedbec,
                0x006b52,
            )
        };
        if self.demo.dynamic && accent != 0 {
            primary = if dark {
                ((accent & 0xfefefe) >> 1) + 0x808080
            } else {
                accent & 0xffffff
            };
        }
        let f = font.clamp(0.85, 1.5);
        let elapsed = self.started.map(|t| t.elapsed().as_secs());
        let status = elapsed.map_or_else(
            || "尚未运行".to_string(),
            |n| format!("运行中   {:02}:{:02}", n / 60, n % 60),
        );
        if window.role != 0 {
            let first = window.role == 1;
            let title = if first { status } else { "收起浮窗".into() };
            let b = rect(0., 0., w, h);
            s.fill(b, 24., if first { primary } else { tonal });
            s.label(b, 14. * f, if first { on } else { ink }, &title);
            s.node(
                if first { START } else { FLOAT },
                b,
                if first {
                    "停止计时"
                } else {
                    "收起浮窗"
                },
                false,
            );
        } else if self.page == 7 {
            self.models.draw(
                &mut s,
                [w, h, f],
                [bg, ink, sub, surface, tonal, primary, on, grid],
            );
        } else {
            s.fill(rect(0., 0., w, h), 0., bg);
            let g = if self.page == 3 {
                let wide = w >= 590.;
                let side = if wide { (w * 0.40).min(368.) } else { w };
                let pad = 16.;
                let inner = side - 2. * pad;
                let compact = h < 440.;
                let y = if compact { 48. } else { 82. };
                if !compact {
                    s.label(
                        rect(48., 10., 124., 22.),
                        12.,
                        primary,
                        "TOUCHTOOL   /   P0",
                    )
                }
                s.label(
                    rect(50., y - 45., 132., 40.),
                    22. * f.min(1.15),
                    ink,
                    "绘制验证",
                );
                s.button(
                    THEME,
                    rect(side - pad - 88., y - 48., 88., 48.),
                    if dark { "浅色" } else { "深色" },
                    tonal,
                    primary,
                    14. * f,
                    dark,
                );
                let input = rect(pad, y + 8., inner, 56.);
                s.fill(input, 17., surface);
                s.fill(rect(pad + 12., input.y + 14., 4., 28.), 2., primary);
                let value = if self.text.is_empty() {
                    "输入任务名称"
                } else {
                    self.text.as_str()
                };
                s.label(
                    rect(pad + 20., input.y, inner - 32., input.h),
                    16. * f,
                    if self.text.is_empty() { sub } else { ink },
                    value,
                );
                s.node(EDIT, input, "任务名称", false);
                let bw = (inner - 10.) / 2.;
                s.button(
                    START,
                    rect(pad, y + 76., bw, 52.),
                    if elapsed.is_some() {
                        "停止计时"
                    } else {
                        "开始计时"
                    },
                    primary,
                    on,
                    15. * f,
                    elapsed.is_some(),
                );
                s.button(
                    FLOAT,
                    rect(pad + bw + 10., y + 76., bw, 52.),
                    if self.overlays {
                        "收起浮窗"
                    } else {
                        "双悬浮窗"
                    },
                    tonal,
                    primary,
                    15. * f,
                    self.overlays,
                );
                s.label(rect(pad, y + 134., inner, 34.), 14. * f, green, &status);
                let x = if wide { side } else { 0. };
                let gy = if wide { 8. } else { y + 168. };
                let gw = w - x - 2. * pad;
                if h >= gy + 52. {
                    s.label(
                        rect(x + pad, gy, gw - 156., 48.),
                        14. * f.min(1.15),
                        ink,
                        "蓝图 · 1,000 卡",
                    );
                    s.button(
                        MODE,
                        rect(w - pad - 148., gy, 78., 48.),
                        if self.software { "软件" } else { "GPU" },
                        tonal,
                        primary,
                        13. * f,
                        self.software,
                    );
                    s.button(
                        RESET,
                        rect(w - pad - 64., gy, 64., 48.),
                        "复位",
                        tonal,
                        primary,
                        13. * f,
                        false,
                    );
                }
                let g = rect(x + pad, gy + 58., gw, (h - gy - 74.).max(0.));

                s.button(24, rect(0., 0., 48., 48.), "←", bg, primary, 22., false);
                g
            } else if self.page == 4 {
                self.demo.draw(
                    &mut s,
                    w,
                    h,
                    self.zoom,
                    self.pan,
                    &self.tasks[self.current],
                    &self.text,
                    self.execution.elapsed(self.demo.graph.task_id),
                    primary,
                    tonal,
                    on,
                    ink,
                    sub,
                    grid,
                );
                window.scene = s;
                return Some(&window.scene);
            } else {
                let nav = h - 76.;
                if self.page == 5 && h < 244. {
                    // 横屏键盘可能只留下不到 100dp，确保输入行与确认操作同时可见。
                    let button = (w * 0.18).clamp(54., 88.);
                    let row = h.min(56.);
                    let top = (h - row) / 2.;
                    let input = rect(8., top, (w - button * 2. - 32.).max(1.), row);
                    s.fill(input, 16., surface);
                    s.label(
                        input,
                        16. * f,
                        ink,
                        if self.text.is_empty() {
                            "任务名称"
                        } else {
                            &self.text
                        },
                    );
                    s.node(EDIT, input, "任务名称", false);
                    s.button(
                        24,
                        rect(w - 2. * button - 16., top, button, row),
                        "取消",
                        tonal,
                        primary,
                        15.,
                        false,
                    );
                    s.button(
                        29,
                        rect(w - button - 8., top, button, row),
                        "确定",
                        primary,
                        on,
                        15.,
                        false,
                    );
                } else if self.page == 5 {
                    let top = ((h - 244.) / 2.).max(0.);
                    s.fill(rect(12., top, w - 24., 242.), 28., surface);
                    s.label(
                        rect(24., top + 8., w - 48., 54.),
                        20. * f,
                        ink,
                        if self.editing.is_some() {
                            "编辑任务"
                        } else {
                            "新增任务"
                        },
                    );
                    let b = rect(30., top + 66., w - 60., 60.);
                    s.fill(b, 14., tonal);
                    s.label(
                        b,
                        16. * f,
                        ink,
                        if self.text.is_empty() {
                            "任务名称"
                        } else {
                            &self.text
                        },
                    );
                    s.node(EDIT, b, "任务名称", false);
                    s.label(
                        rect(24., top + 128., w - 48., 40.),
                        12. * f,
                        sub,
                        "P0 临时样例，退出进程后清空",
                    );
                    s.button(
                        24,
                        rect(w - 212., top + 174., 86., 48.),
                        "取消",
                        tonal,
                        primary,
                        15.,
                        false,
                    );
                    s.button(
                        29,
                        rect(w - 116., top + 174., 86., 48.),
                        "确定",
                        primary,
                        on,
                        15.,
                        false,
                    );
                } else {
                    let tab = w / 3.;
                    for (i, title) in ["任务", "工具", "设置"].iter().enumerate() {
                        let x = i as f32 * tab;
                        let active = i as i32 == self.page;
                        let center = x + tab / 2.;
                        let color = if active { primary } else { sub };
                        if active {
                            s.fill(rect(center - 32., nav + 3., 64., 32.), 16., tonal)
                        }
                        match i {
                            0 => {
                                s.fill(rect(center - 8., nav + 10., 16., 18.), 3., color);
                                for j in 0..3 {
                                    s.fill(
                                        rect(center - 5., nav + 14. + j as f32 * 4., 10., 1.5),
                                        1.,
                                        bg,
                                    )
                                }
                            }
                            1 => {
                                for j in 0..4 {
                                    s.fill(
                                        rect(
                                            center - 9. + (j % 2) as f32 * 10.,
                                            nav + 10. + (j / 2) as f32 * 10.,
                                            8.,
                                            8.,
                                        ),
                                        if j == 1 { 4. } else { 2. },
                                        color,
                                    )
                                }
                            }
                            _ => s.label(rect(center - 18., nav, 36., 36.), 23., color, "⚙"),
                        }
                        s.label(rect(x, nav + 35., tab, 32.), 13. * f, color, title);
                        s.node(20 + i as i32, rect(x, nav, tab, 76.), title, active);
                    }
                    if self.page == 1 || self.page == 2 {
                        let tools = self.page == 1;
                        s.label(
                            rect(16., 8., w - 32., 56.),
                            22. * f,
                            ink,
                            if tools { "工具" } else { "设置" },
                        );
                        let wide = w > h && w >= 504.;
                        let cell = (w - 8.) / if wide { 4. } else { 2. };
                        let tool_y = 64.;
                        let settings_width = if wide { (w - 48.) / 2. } else { w - 32. };
                        s.button(
                            if tools { 23 } else { THEME },
                            if tools {
                                rect(8., tool_y, cell - 8., 72.)
                            } else {
                                rect(16., 80., settings_width, 60.)
                            },
                            if tools {
                                "P0  绘制与窗口验证"
                            } else if dark {
                                "切换浅色主题"
                            } else {
                                "切换深色主题"
                            },
                            tonal,
                            primary,
                            16. * f,
                            false,
                        );
                        if !tools {
                            s.button(
                                43,
                                rect(16., 152., settings_width, 56.),
                                if self.demo.dynamic {
                                    "关闭动态颜色"
                                } else {
                                    "开启动态颜色"
                                },
                                tonal,
                                primary,
                                16. * f,
                                self.demo.dynamic,
                            );
                            // 任务设置中的运行反馈组，展开状态不写入偏好。
                            let x = if wide { 32. + settings_width } else { 16. };
                            let y = if wide { 56. } else { 220. };
                            let width = settings_width;
                            let title = 15. * f;
                            let muted = 12. * f;
                            let subline = if self.feedback_open {
                                if self.gesture_trace {
                                    "已开启 1/1"
                                } else {
                                    "已开启 0/1"
                                }
                            } else if self.gesture_trace {
                                "手势轨迹"
                            } else {
                                "已关闭"
                            };
                            let header = rect(x, y + 32., width, 68.);
                            s.label(
                                rect(x + 48., y, 4. * title + 4., 32.),
                                title,
                                primary,
                                "任务设置",
                            );
                            s.fill(header, 16., if dark { 0x35333c } else { 0xe8e6ed });
                            s.label(
                                rect(x + 16., header.y + 22., 24., 24.),
                                -24.,
                                ink,
                                "icon_visibility",
                            );
                            s.label(
                                rect(x + 52., header.y + 10., 4. * title + 4., 24.),
                                title,
                                ink,
                                "运行反馈",
                            );
                            s.label(
                                rect(
                                    x + 52.,
                                    header.y + 36.,
                                    muted * subline.chars().count() as f32 + 4.,
                                    20.,
                                ),
                                muted,
                                sub,
                                subline,
                            );
                            s.label(
                                rect(x + width - 40., header.y + 22., 24., 24.),
                                -24.,
                                sub,
                                if self.feedback_open {
                                    "icon_keyboard_arrow_up"
                                } else {
                                    "keyboard_arrow_down"
                                },
                            );
                            s.node(97, header, "运行反馈", self.feedback_open);
                            if self.feedback_open {
                                let row = rect(x, header.y + 70., width, 84.);
                                s.fill(row, 14., surface);
                                s.label(
                                    rect(x + 16., row.y + 30., 24., 24.),
                                    -24.,
                                    ink,
                                    "icon_gesture",
                                );
                                s.label(
                                    rect(x + 52., row.y + 10., 4. * title + 4., 24.),
                                    title,
                                    ink,
                                    "手势轨迹",
                                );
                                for (i, line) in ["执行点击或手势时，", "在界面上显示轨迹"]
                                    .iter()
                                    .enumerate()
                                {
                                    s.label(
                                        rect(
                                            x + 52.,
                                            row.y + 34. + 18. * i as f32,
                                            (muted * line.chars().count() as f32 + 4.)
                                                .min(width - 124.),
                                            18.,
                                        ),
                                        muted,
                                        sub,
                                        line,
                                    );
                                }
                                let active = self.gesture_trace;
                                let xx = x + width - 66.;
                                s.fill(
                                    rect(xx, row.y + 26., 52., 32.),
                                    16.,
                                    if active { primary } else { sub },
                                );
                                if !active {
                                    s.fill(rect(xx + 2., row.y + 28., 48., 28.), 14., surface);
                                }
                                let diameter = if active { 24. } else { 16. };
                                s.fill(
                                    rect(
                                        xx + if active { 24. } else { 8. },
                                        row.y + 42. - diameter / 2.,
                                        diameter,
                                        diameter,
                                    ),
                                    diameter / 2.,
                                    if active { on } else { sub },
                                );
                                s.node(98, row, "手势轨迹", active);
                            }
                            let top = header.y + if self.feedback_open { 158. } else { 70. };
                            let item = rect(x, top, width, 68.);
                            s.fill(item, 16., if dark { 0x35333c } else { 0xe8e6ed });
                            s.label(
                                rect(x + 16., top + 22., 24., 24.),
                                -24.,
                                ink,
                                "icon_live_help",
                            );
                            s.label(
                                rect(x + 52., top + 10., width - 64., 24.),
                                title,
                                ink,
                                "云端 LLM",
                            );
                            s.label(
                                rect(x + 52., top + 36., width - 64., 20.),
                                muted,
                                sub,
                                &self.llm_summary,
                            );
                            s.node(99, item, "云端 LLM", false);
                        }
                        if tools {
                            // 原版第二个工具卡片，末尾链接按钮与卡片主体分开命中。
                            let b = rect(8. + cell, tool_y, cell - 8., 72.);
                            s.fill(b, 16., if dark { 0x343338 } else { 0xe6e6e6 });
                            s.label(
                                rect(b.x + 16., b.y + 26., 20., 20.),
                                -24.,
                                primary,
                                "icon_detection_and_zone",
                            );
                            let content = rect(b.x + 40., b.y, b.w - 88., b.h);
                            if content.w >= 64. * f {
                                s.label(content, 16. * f, ink, "模型管理");
                            } else {
                                for (j, text) in ["模型", "管理"].iter().enumerate() {
                                    s.label(
                                        rect(content.x, b.y + 12. + 24. * j as f32, content.w, 24.),
                                        (16. * f).min(content.w / 2.),
                                        ink,
                                        text,
                                    );
                                }
                            }
                            s.node(95, b, "模型管理", false);
                            let link = rect(b.x + b.w - 48., b.y + 12., 48., 48.);
                            s.label(
                                rect(link.x + 12., link.y + 12., 24., 24.),
                                -24.,
                                primary,
                                "icon_link",
                            );
                            s.node(96, link, "复制「模型管理」的工具链接", false);
                            s.button(
                                FLOAT,
                                if wide {
                                    rect(8. + cell * 2., tool_y, cell - 8., 72.)
                                } else {
                                    rect(8., tool_y + 80., cell - 8., 72.)
                                },
                                if self.overlays {
                                    "收起悬浮窗"
                                } else {
                                    "手动执行悬浮窗"
                                },
                                primary,
                                on,
                                16. * f,
                                self.overlays,
                            );
                        }
                    } else {
                        let searching = self.page == 6;
                        s.button(
                            if searching { 24 } else { 30 },
                            rect(0., 8., 52., 52.),
                            if searching { "←" } else { "#" },
                            bg,
                            sub,
                            22.,
                            false,
                        );
                        let bar = rect(54., 8., w - 108., 52.);
                        s.button(
                            if searching { EDIT } else { 28 },
                            bar,
                            if searching && !self.text.is_empty() {
                                &self.text
                            } else {
                                "搜索任务"
                            },
                            surface,
                            sub,
                            16. * f,
                            false,
                        );
                        s.label(rect(w - 52., 8., 52., 52.), 25., sub, "⋮");
                        if !searching {
                            for (i, name) in ["P0 示例", "未分类"].iter().enumerate() {
                                let x = i as f32 * 92. + 6.;
                                s.button(
                                    25 + i as i32,
                                    rect(x, 64., 92., 48.),
                                    name,
                                    bg,
                                    if self.group == i { primary } else { sub },
                                    15. * f,
                                    self.group == i,
                                );
                                if self.group == i {
                                    s.fill(rect(x + 14., 108., 64., 3.), 2., primary)
                                }
                            }
                        }
                        let cols = (w / 174.).floor().max(1.);
                        let cw = (w - 8.) / cols - 8.;
                        let mut pos = 0;
                        for (i, (title, onoff)) in self.tasks.iter().enumerate() {
                            if searching && !title.contains(&self.text)
                                || !searching && (i > 0) as usize != self.group
                            {
                                continue;
                            }
                            let x = 8. + (pos as f32 % cols) * (cw + 8.);
                            let y = if searching { 72. } else { 120. }
                                + (pos as f32 / cols).floor() * 134.;
                            if y + 126. > nav {
                                break;
                            }
                            pos += 1;
                            let b = rect(x, y, cw, 126.);
                            s.fill(b, 18., surface);
                            s.node(2000 + i as i32, b, title, false);
                            s.label(rect(x + 4., y + 4., cw - 48., 44.), 16. * f, ink, title);
                            s.button(
                                3000 + i as i32,
                                rect(x + cw - 48., y, 48., 48.),
                                "✎",
                                surface,
                                sub,
                                21.,
                                false,
                            );
                            s.nodes.last_mut().unwrap().title = format!("编辑{title}");
                            s.label(
                                rect(x + 6., y + 48., cw - 12., 24.),
                                12. * f,
                                sub,
                                "P0 · 临时测试任务",
                            );
                            s.label(
                                rect(x + 4., y + 76., cw - 62., 40.),
                                13. * f,
                                ink,
                                "手动执行",
                            );
                            s.fill(
                                rect(x + cw - 50., y + 85., 40., 23.),
                                12.,
                                if *onoff { primary } else { grid },
                            );
                            s.fill(
                                rect(x + cw - if *onoff { 30. } else { 47. }, y + 88., 17., 17.),
                                9.,
                                if *onoff { on } else { sub },
                            );
                            s.node(
                                4000 + i as i32,
                                rect(x + cw - 56., y + 74., 56., 48.),
                                "手动执行开关",
                                *onoff,
                            );
                        }
                        if !searching {
                            s.button(
                                27,
                                rect(w - 84., nav - 84., 60., 60.),
                                "＋",
                                primary,
                                on,
                                30.,
                                false,
                            );
                            s.nodes.last_mut().unwrap().title = "新增任务".into();
                        }
                    }
                }
                Rect::default()
            };
            s.graph = g;
            if g.h > 0. {
                s.fill(g, 22., if dark { 0x1e1e28 } else { 0xeeecf8 });
                let z = self.zoom;
                let step = if z < 0.55 { 80. * z } else { 24. * z };
                for axis in 0..2 {
                    let mut v = self.pan[axis].rem_euclid(step);
                    while v < [g.w, g.h][axis] {
                        s.fill(
                            if axis == 0 {
                                rect(g.x + v, g.y, 0.55, g.h)
                            } else {
                                rect(g.x, g.y + v, g.w, 0.55)
                            },
                            0.,
                            grid,
                        );
                        v += step;
                    }
                }
                let names = ["手动执行", "数值相加", "转换文本", "弹出提示"];
                for i in 0..1000 {
                    let x = g.x + self.pan[0] + (14. + (i % 25) as f32 * 164.) * z;
                    let y = g.y + self.pan[1] + (18. + (i / 25) as f32 * 112.) * z;
                    let b = rect(x, y, 134. * z, 82. * z);
                    if i % 25 != 24 {
                        if let Some(line) = rect(x + 131. * z, y + 40. * z, 36. * z, 2. * z).clip(g)
                        {
                            s.fill(line, 0., primary);
                        }
                    }
                    let Some(c) = b.clip(g) else { continue };
                    let selected = self.selected == i;
                    let a = if i % 2 == 0 { primary } else { green };
                    s.fill(c, 14. * z, if selected { primary } else { surface });
                    if c.w >= b.w * 0.6 && c.h >= b.h * 0.6 {
                        let fg = if selected { on } else { ink };
                        s.label(
                            rect(c.x, c.y + c.h * 0.09, c.w, c.h * 0.4),
                            15. * z * f.min(1.4),
                            fg,
                            names[i % 4],
                        );
                        s.label(
                            rect(c.x, c.y + c.h * 0.5, c.w, c.h * 0.45),
                            13. * z,
                            if selected { on } else { a },
                            ["开始", "2  +  3", "文本", "提示 5"][i % 4],
                        );
                        s.fill(
                            rect(c.x + 6. * z, c.y + c.h / 2. - 4. * z, 8. * z, 8. * z),
                            4. * z,
                            if selected { on } else { a },
                        );
                    }
                    s.node(
                        100 + i as i32,
                        c,
                        &format!("{}，第 {} 张", names[i % 4], i + 1),
                        selected,
                    );
                }
            }
        }
        window.scene = s;
        Some(&window.scene)
    }
}
