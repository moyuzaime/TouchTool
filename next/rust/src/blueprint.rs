//! 原版普通卡布局。绘制、读屏与命中共用同一组内容坐标。
#[path = "special.rs"]
mod special;
use super::{
    catalog::*,
    graph::*,
    scene::{rect, Rect, Scene},
    START,
};
#[derive(Default)]
pub struct Editor {
    overview: crate::overview::Cache,
    pub dynamic: bool,
    pub readonly: bool,
    pub menu: bool,
    pub graph: Graph,
    pub clip: Option<Clip>,
}
fn icon(s: &mut Scene, b: Rect, c: u32, name: &str) {
    s.label(b, -24., c, name)
}
struct Card<'a> {
    s: &'a mut Scene,
    b: Rect,
    z: f32,
    fg: u32,
    bg: u32,
    text: u32,
    id: i32,
    clip: Option<&'a Clip>,
}
impl Card<'_> {
    fn area(&self, x: f32, y: f32, w: f32, h: f32) -> Rect {
        rect(
            self.b.x + x * self.z,
            self.b.y + y * self.z,
            w * self.z,
            h * self.z,
        )
    }
    fn fill(&mut self, b: Rect, r: f32, c: u32) {
        self.s.fill(b, r * self.z, c)
    }
    fn outline(&mut self, b: Rect, r: f32, c: u32, inside: u32) {
        self.fill(b, r, c);
        let d = self.z;
        self.fill(
            rect(b.x + d, b.y + d, b.w - 2. * d, b.h - 2. * d),
            (r - 1.).max(0.),
            inside,
        )
    }
    fn label(&mut self, b: Rect, size: f32, c: u32, v: &str) {
        self.s.label(b, size * self.z, c, v)
    }
    fn hit(&mut self, f: i32, b: Rect, title: &str, checked: bool) {
        self.s.node(key(self.id, f), b, title, checked)
    }
    fn button(&mut self, f: i32, x: f32, y: f32, name: &str, title: &str, checked: bool) {
        let c = if f == DELETE { 0xba2924 } else { self.fg };
        if f == DELETE && checked {
            self.fill(self.area(x + 2., y + 2., 32., 32.), 16., c)
        }
        icon(
            self.s,
            self.area(x + 3., y + 3., 30., 30.),
            if f == DELETE && checked { 0xffffff } else { c },
            name,
        );
        self.hit(f, self.area(x, y, 36., 36.), title, checked)
    }
    fn slot(&mut self, y: f32, input: bool, linked: bool) {
        let c = if linked { self.fg } else { self.text };
        let b = self.area(23., y - 9., 18., 12.);
        self.fill(b, 3., c);
        for i in 0..8 {
            let d = i as f32;
            self.fill(self.area(23. + d, y + 2. + d, 18. - d * 2., 1.3), 0., c)
        }
        if !linked {
            self.fill(self.area(24., y - 8., 16., 11.), 2., self.bg);
            for i in 0..7 {
                let d = i as f32;
                self.fill(
                    self.area(24. + d, y + 2. + d, 16. - d * 2., 1.2),
                    0.,
                    self.bg,
                )
            }
        }
        self.label(
            self.area(14., if input { y + 9. } else { y - 28. }, 36., 19.),
            11.,
            self.text,
            "执行",
        );
        self.hit(
            if input { INPUT } else { OUTPUT },
            self.area(14., if input { y - 9. } else { y - 23. }, 36., 32.),
            if input {
                "执行输入"
            } else {
                "执行输出"
            },
            linked,
        )
    }
    fn row(&mut self, a: &Action, y: f32, f: i32, name: &str) {
        let color = match f {
            CONTENT => 0xbb15b3,
            LENGTH => 0x1662af,
            INTERRUPT | EXPAND | FIXED => 0xc33837,
            _ => self.text,
        };
        self.outline(
            self.area(0., y - 9., 18., 18.),
            if f == 19 { 3. } else { 9. },
            color,
            self.bg,
        );
        let len = name.chars().count() as f32 * 12.5;
        self.label(self.area(25., y - 13., len, 26.), 12., self.text, name);
        let x = 38. + len;
        let end = match f {
            ENABLE | SHOW | INTERRUPT | EXPAND | FIXED => {
                let on = a.values[f as usize] != 0;
                let x = x + 2.;
                let c = if on { self.fg } else { self.text };
                self.outline(
                    self.area(x, y - 12., 39., 24.),
                    12.,
                    c,
                    if on { c } else { self.bg },
                );
                let r = if on { 9. } else { 6. };
                self.fill(
                    self.area(x + if on { 18. } else { 6. }, y - r, 2. * r, 2. * r),
                    r,
                    if on { self.bg } else { c },
                );
                self.hit(f, self.area(x - 3., y - 16., 45., 32.), name, on);
                x + 39.
            }
            RESTART | DISPLAY | LENGTH | ANCHOR | GRAVITY => {
                let v = a.options(f)[a.values[f as usize]];
                let w = 36. + v.chars().count() as f32 * 12.;
                let b = self.area(x, y - 14., w, 28.);
                self.outline(b, 14., self.text, self.bg);
                self.label(self.area(x + 3., y - 13., w - 24., 26.), 12., self.fg, v);
                icon(
                    self.s,
                    self.area(x + w - 23., y - 12., 24., 24.),
                    self.fg,
                    "keyboard_arrow_down",
                );
                self.hit(f, b, &format!("{name}，{v}"), false);
                x + w
            }
            CONTENT => {
                let w = self.b.w / self.z - 113.;
                let b = self.area(x - 4., y - 15., w, 30.);
                self.outline(b, 15., self.text, self.bg);
                self.label(self.area(x, y - 14., w - 8., 28.), 12., self.fg, &a.content);
                self.hit(f, b, name, false);
                x + w - 4.
            }
            19 => {
                let mut p = CAT.cards[index("MANUAL_START")].pins[5].clone();
                p.uid = 5;
                p.value = a.content.clone();
                let w = 60. + crate::apps::growth(&p);
                let b = self.area(x - 4., y - 18., w, 36.);
                crate::apps::draw_value(
                    self.s,
                    self.id,
                    &p,
                    b,
                    self.z,
                    [self.fg, self.bg, self.text],
                );
                x + w - 4.
            }
            _ => {
                self.composite_control(&a.point, rect(x, y - 18., 148., 36.));
                x + 148.
            }
        };
        let paste = self.clip.is_some_and(|v| v.compatible(f));
        icon(
            self.s,
            self.area(end + 9., y - 14., 28., 28.),
            self.fg,
            if paste { "content_paste" } else { "copy" },
        );
        if f <= GRAVITY {
            self.hit(
                CLIP + f,
                self.area(end + 5., y - 18., 36., 36.),
                if paste {
                    "粘贴针脚值"
                } else {
                    "复制针脚值"
                },
                false,
            )
        }
    }
    fn draw(&mut self, a: &Action, g: &Graph) {
        let w = self.b.w / self.z;
        let h = self.b.h / self.z;
        let incoming = a.model.is_none() && !a.manual && g.incoming(self.id).is_some();
        let top = !a.manual && (a.level != 0 || incoming);
        let linked = a.next.is_some() || a.wires.iter().any(|(field, _)| *field == OUTPUT);
        let bottom = a.level != 0 || linked;
        let layout = a
            .model
            .as_ref()
            .map(|m| m.layout(a.level, a.note_height(), &a.linked));
        let t = layout
            .as_ref()
            .map_or(if top { 36. } else { 0. }, |l| l.top);
        let title = a.title();
        let kind = a.definition().layout.as_str();
        let sel = g.selected.contains(&self.id);
        self.hit(BODY, self.b, title, sel);
        if kind == "ShowTextActionCard" {
            self.show_text(a, g);
            return;
        }
        let line = if self.s.dark { 0x454545 } else { 0xcfcfcf };
        self.outline(self.b, 16., if sel { self.fg } else { line }, self.bg);
        if sel {
            self.outline(self.area(1., 1., w - 2., h - 2.), 15., self.fg, self.bg)
        }
        icon(
            self.s,
            self.area(w / 2. - 32., 4., 64., 64.),
            if self.s.dark { 0x37353c } else { 0xe6e6e6 },
            &a.definition().icon,
        );
        self.label(
            self.area(
                8.,
                t,
                (title.chars().count() as f32 * 16. + 3.).min(w - 46.),
                36.,
            ),
            16.,
            self.fg,
            title,
        );
        self.button(NOTE, w - 36., t, "edit", "编辑卡片说明", false);
        let y = t + 36. + a.note_height() + self.extra_header(a, t + 36.);
        if kind != "CustomActionCard" {
            self.button(
                EYE,
                0.,
                y,
                ["visibility_off", "symptoms", "visibility"][a.level as usize],
                [
                    "已收起，切换卡片展开状态",
                    "已部分展开，切换卡片展开状态",
                    "已全部展开，切换卡片展开状态",
                ][a.level as usize],
                a.level != 0,
            );
        }
        self.card_buttons(a, g, y);
        let row = y + 54.;
        if !a.note.is_empty() {
            self.label(
                self.area(8., y - 24., w - 16., 24.),
                12.,
                self.text,
                &a.note,
            )
        }
        if let (Some(l), Some(m)) = (&layout, &a.model) {
            self.catalog_rows(m, l, g);
        } else {
            if top {
                self.slot(9., true, incoming)
            }
            if bottom {
                self.slot(h - 9., false, linked)
            }
            let rows: &[(i32, &str)] = if a.manual {
                if a.level > 0 {
                    self.label(
                        self.area(w - 78., row - 14., 54., 28.),
                        12.,
                        self.text,
                        "触发界面",
                    );
                    self.outline(
                        self.area(w - 18., row - 9., 18., 18.),
                        9.,
                        self.text,
                        self.bg,
                    )
                }
                if a.level == 1 {
                    &[
                        (ENABLE, "启用"),
                        (RESTART, "重入策略"),
                        (INTERRUPT, "中断条件"),
                        (19, "应用或界面"),
                    ]
                } else if a.single() {
                    &[
                        (ENABLE, "启用"),
                        (RESTART, "重入策略"),
                        (INTERRUPT, "中断条件"),
                        (SHOW, "执行时显示"),
                        (19, "应用或界面"),
                        (DISPLAY, "显示模式"),
                        (20, "窗相对屏位置"),
                        (ANCHOR, "悬浮窗锚点"),
                        (GRAVITY, "屏幕锚点"),
                        (FIXED, "锁定位置"),
                    ]
                } else {
                    &[
                        (ENABLE, "启用"),
                        (RESTART, "重入策略"),
                        (INTERRUPT, "中断条件"),
                        (SHOW, "执行时显示"),
                        (19, "应用或界面"),
                        (DISPLAY, "显示模式"),
                        (EXPAND, "自动展开"),
                    ]
                }
            } else {
                &[(CONTENT, "内容"), (LENGTH, "时长")]
            };
            for (j, &(f, n)) in rows.iter().take(a.rows()).enumerate() {
                self.row(a, row + 36. * j as f32, f, n)
            }
            for n in 0..5 {
                let f = field(n, SLOT);
                if a.port(f).is_none() {
                    continue;
                }
                if let Some([x, y]) = catalog_view::slot_center(a, f, self.b, self.z) {
                    let d = 12. * self.z;
                    if a.level > 0 || a.linked.contains(&n) {
                        self.hit(
                            f,
                            rect(x - d, y - d, 2. * d, 2. * d),
                            &a.port(f).unwrap().title,
                            a.linked.contains(&n),
                        )
                    }
                }
            }
        }
        let pos = format!("{},{}", a.pos[0], a.pos[1]);
        let width = pos.len() as f32 * 6.5 + 4.;
        self.label(
            self.area(
                w - width - 10.,
                h - layout
                    .as_ref()
                    .map_or(if bottom { 56. } else { 20. }, |l| l.bottom + 20.),
                width,
                20.,
            ),
            11.,
            self.text,
            &pos,
        );
    }
}

// 连线和拖动中的临时线共享卡片槽位坐标，先于卡片绘制。
pub(crate) fn wire(s: &mut Scene, [x, y]: [f32; 2], [u, v]: [f32; 2], z: f32, c: u32) {
    let d = 3. * z;
    let mut segment = |a: f32, b: f32, p: f32, q: f32| {
        s.fill(
            rect(
                a.min(p) - d / 2.,
                b.min(q) - d / 2.,
                (a - p).abs() + d,
                (b - q).abs() + d,
            ),
            d / 2.,
            c,
        )
    };
    if v >= y + 24. * z {
        let mid = (y + v) * 0.5;
        segment(x, y, x, mid);
        segment(x, mid, u, mid);
        segment(u, mid, u, v)
    } else {
        let r = y + 24. * z;
        let t = v - 24. * z;
        let m = if (x - u).abs() < 48. * z {
            x.min(u) - 48. * z
        } else {
            (x + u) / 2.
        };
        segment(x, y, x, r);
        segment(x, r, m, r);
        segment(m, r, m, t);
        segment(m, t, u, t);
        segment(u, t, u, v)
    }
}
// 卡片印章使用编辑态的真实几何和控件，调用者只缓存绘制命令，不保留命中。
pub(crate) fn stamp(s: &mut Scene, g: &Graph, id: i32, b: Rect, [bg, _, fg, text, _]: [u32; 5]) {
    Card {
        s,
        b,
        z: 1.,
        fg,
        bg,
        text,
        id,
        clip: None,
    }
    .draw(&g.cards[&id], g);
}
pub(crate) fn draw_line(
    g: &Graph,
    z: f32,
    fg: u32,
    s: &mut Scene,
    k: i32,
    from: [f32; 2],
    to: [f32; 2],
) {
    let Some(pin) = g.port(k) else { return };
    if pin.vertical {
        wire(s, from, to, z, fg)
    } else {
        let d = 3. * z;
        let mid = (from[0] + to[0]) / 2.;
        for (u, v) in [
            (from, [mid, from[1]]),
            ([mid, from[1]], [mid, to[1]]),
            ([mid, to[1]], to),
        ] {
            s.fill(
                rect(
                    u[0].min(v[0]) - d / 2.,
                    u[1].min(v[1]) - d / 2.,
                    (v[0] - u[0]).abs() + d,
                    (v[1] - u[1]).abs() + d,
                ),
                d / 2.,
                pin.color,
            )
        }
    }
}
pub(crate) fn stamp_endpoint(g: &Graph, key: i32) -> Option<[f32; 2]> {
    endpoint(g, key, [0., 0.], 1.)
}
impl Editor {
    #[allow(clippy::too_many_arguments)]
    pub fn draw(
        &self,
        s: &mut Scene,
        w: f32,
        h: f32,
        zoom: f32,
        pan: [f32; 2],
        task: &(String, bool),
        input: &str,
        elapsed: Option<u64>,
        primary: u32,
        tonal: u32,
        on: u32,
        ink: u32,
        sub: u32,
        grid: u32,
    ) {
        let g = &self.graph;
        let z = zoom * 0.75;
        let origin = [(w - 234.) / 2. + pan[0], 62. + pan[1]];
        // test 的主题色来自 values 和 values-night，工具栏使用 surfaceContainerHigh。
        let (primary, tonal, on, ink, sub, grid) = if self.dynamic {
            (primary, tonal, on, ink, sub, grid)
        } else if s.dark {
            (0xf2f2f2, 0x262626, 0x0a0a0a, 0xf2f2f2, 0xc7c7c7, 0x353535)
        } else {
            (0, 0xececec, 0xffffff, 0x1a1a1a, 0x5a5a5a, 0xdbdbdb)
        };
        let bg = if s.dark { 0x121212 } else { 0xfafafa };
        let surface = if s.dark { 0x1a1a1a } else { 0xf7f7f7 };
        let fg = if self.dynamic {
            primary
        } else if s.dark {
            0xf2f2f2
        } else {
            0x000000
        };
        s.graph = rect(0., 0., w, h);
        s.fill(s.graph, 0., bg);
        crate::overview::grid(s, origin, z, bg, grid);
        let colors = [
            surface,
            if s.dark { 0x454545 } else { 0xcfcfcf },
            fg,
            sub,
            tonal,
        ];
        if !self.overview.draw(g, s, origin, z, colors) {
            let draw_line = |s: &mut Scene, k, from, to| draw_line(g, z, fg, s, k, from, to);
            for (k, target) in g.pairs() {
                let (Some(mut a), Some(mut b)) =
                    (endpoint(g, k, origin, z), endpoint(g, target, origin, z))
                else {
                    continue;
                };
                if let Some((start, p)) = g.wire.filter(|_| g.moving) {
                    if start == k {
                        a = p
                    }
                    if start == target {
                        b = p
                    }
                }
                draw_line(s, k, a, b);
            }
            if let Some((k, p)) = g.wire.filter(|_| !g.moving) {
                if let Some(a) = endpoint(g, k, origin, z) {
                    if g.port(k).is_some_and(|p| p.out) {
                        draw_line(s, k, a, p)
                    } else {
                        draw_line(s, k, p, a)
                    }
                }
            }
            for (&i, a) in g
                .cards
                .iter()
                .filter(|(i, _)| Some(**i) != g.front)
                .chain(g.front.and_then(|i| g.cards.get_key_value(&i)))
            {
                let mut b = g.bounds(i, origin, z);
                if let Some((_, dx, dy)) = g.resizing.filter(|v| v.0 == i) {
                    let [width, height] = special::memo_size(a, dx, dy);
                    b.w = width * z;
                    b.h = height * z;
                }
                if b.clip(s.graph).is_none() {
                    continue;
                }
                let start = s.nodes.len();
                let dark = s.dark;
                Card {
                    s,
                    b,
                    z,
                    fg,
                    bg: if g.selected.contains(&i) {
                        if self.dynamic {
                            tonal
                        } else if dark {
                            0x4a4a4a
                        } else {
                            0xd9d9d9
                        }
                    } else {
                        surface
                    },
                    text: sub,
                    id: i,
                    clip: self.clip.as_ref(),
                }
                .draw(a, g);
                if self.readonly || crate::overview::active(zoom) {
                    s.nodes.truncate(start)
                }
            }
        }
        if let Some(r) = g.area {
            for side in [0., 1.] {
                let mut u = 0.;
                while u < r.w {
                    s.fill(rect(r.x + u, r.y + side * r.h, 6., 1.5), 0., primary);
                    u += 10.
                }
                let mut v = 0.;
                while v < r.h {
                    s.fill(rect(r.x + side * r.w, r.y + v, 1.5, 6.), 0., primary);
                    v += 10.
                }
            }
        }
        let unit = if w >= 400. { 36. } else { 32. };
        let count = if w < 360. { 4. } else { 6. };
        let jump = if g.jump.is_some() { unit } else { 0. };
        let left = (w - unit * count - 24. - jump).clamp(36., 140.);
        s.fill(rect(8., 8., left, 36.), 18., tonal);
        icon(s, rect(14., 14., 24., 24.), primary, "arrow_back");
        if left >= 54. {
            s.label(rect(42., 8., left - 38., 36.), 16., primary, &task.0)
        }
        s.node(24, rect(8., 8., left, 36.), "返回上一级", false);
        let x = w - unit * count - 8.;
        s.fill(rect(x - jump, 8., unit * count + jump, 36.), 18., tonal);
        if jump > 0. {
            let b = rect(x - unit, 8., unit, 36.);
            s.fill(b, 18., primary);
            s.label(b, 11., on, "跳回");
            s.node(73, b, "跳回跳转前的卡片位置", false)
        }
        if count < 6. {
            s.fill(rect(w - unit * 2. - 8., 48., unit * 2., 36.), 18., tonal)
        }
        for (i, (id, name, title, active)) in [
            (46, "undo", "撤销", !self.readonly && g.available(false)),
            (47, "redo", "重做", !self.readonly && g.available(true)),
            (48, "search", "搜索卡片", false),
            (
                START,
                if elapsed.is_some() {
                    "stop"
                } else {
                    "play_arrow"
                },
                if elapsed.is_some() {
                    "停止"
                } else {
                    "运行"
                },
                true,
            ),
            (49, "save", "保存任务", true),
            (41, "more_horiz", "更多任务操作", true),
        ]
        .into_iter()
        .enumerate()
        {
            let mut b = rect(w - unit * (6 - i) as f32 - 8., 8., unit, 36.);
            if count < 6. && i < 2 {
                b.x += 4. * unit;
                b.y = 48.
            }
            icon(
                s,
                rect(b.x + unit / 2. - 12., b.y + 6., 24., 24.),
                if active { primary } else { sub },
                name,
            );
            if active {
                s.node(id, b, title, id == START && elapsed.is_some())
            }
        }
        if !g.selected.is_empty() && !self.readonly {
            let locked = g.selected.iter().any(|id| g.cards[id].locked);
            s.fill(rect(w / 2. - 114., h - 60., 228., 48.), 24., tonal);
            for (j, (id, name, title)) in [
                (0, "radio_button_unchecked", "暂存"),
                (0, "swap_horiz", "转为自定义任务"),
                (
                    70,
                    if locked { "lock" } else { "lock_open" },
                    "锁定所选卡片",
                ),
                (71, "content_copy", "复制所选卡片"),
                (
                    72,
                    "delete",
                    if g.armed(-1) {
                        "确认删除"
                    } else {
                        "删除所选卡片"
                    },
                ),
            ]
            .into_iter()
            .enumerate()
            {
                let x = w / 2. + (j as f32 - 2.) * 44.;
                let b = rect(x - 20., h - 56., 40., 40.);
                let confirm = id == 72 && g.armed(-1);
                if confirm {
                    s.fill(b, 20., 0xba2924)
                }
                icon(
                    s,
                    rect(x - 12., h - 48., 24., 24.),
                    if confirm {
                        0xffffff
                    } else if id == 72 {
                        0xba2924
                    } else {
                        primary
                    },
                    name,
                );
                if id != 0 {
                    s.node(id, b, title, if id == 70 { locked } else { confirm })
                }
            }
        } else {
            s.fill(rect(w / 2. - 68., h - 60., 136., 48.), 24., tonal);
            for (i, (id, name, title)) in [
                (
                    40,
                    if self.readonly {
                        "visibility_off"
                    } else {
                        "visibility"
                    },
                    "锁定蓝图编辑",
                ),
                (45, "add", "添加卡片"),
                (44, "refresh", "整理卡片"),
            ]
            .into_iter()
            .enumerate()
            {
                let x = w / 2. + (i as f32 - 1.) * 44.;
                let b = rect(x - 20., h - 56., 40., 40.);
                if i == 1 {
                    s.fill(b, 20., primary)
                }
                icon(
                    s,
                    rect(x - 12., h - 48., 24., 24.),
                    if i == 1 { on } else { primary },
                    name,
                );
                if i == 0 || !self.readonly {
                    s.node(id, b, title, i == 0 && self.readonly)
                }
            }
        }
        if self.menu {
            g.task_menu
                .draw(g, s, [w, h], [primary, tonal, on, ink, sub, grid, surface]);
            if g.apps.is_some() {
                s.nodes.clear();
                s.node(50, s.graph, "取消", false);
                g.draw_apps(s, input, [surface, tonal, primary, on, ink]);
            }
            return;
        }
        if g.popup == 0 {
            return;
        }
        let anchor = s
            .nodes
            .iter()
            .find(|n| n.id == g.popup)
            .map(|n| n.bounds)
            .unwrap_or_default();
        s.nodes.clear();
        s.node(50, s.graph, "取消", false);
        if g.popup == 74 {
            let width = (w - 36.).min(400.);
            let x = (w - width) / 2.;
            let row = ((h - 112.) / g.branches.len() as f32).clamp(1., 48.);
            let height = row * g.branches.len() as f32 + 112.;
            let y = (h - height) / 2.;
            s.fill(rect(x, y, width, height), 24., surface);
            s.label(rect(x, y, width, 56.), 18., ink, "选择要跳转的线条");
            for (j, &id) in g.branches.iter().enumerate() {
                let name = g.cards[&id].title();
                s.button(
                    100 + j as i32,
                    rect(x, y + 56. + j as f32 * row, width, row),
                    &format!("{}. {name} · 执行", j + 1),
                    surface,
                    ink,
                    14.,
                    false,
                )
            }
            s.button(
                55,
                rect(x + width - 88., y + height - 52., 72., 42.),
                "取消",
                surface,
                primary,
                14.,
                false,
            );
            return;
        }
        if g.popup == 45 {
            super::picker::draw(g, s, w, h, input, bg, surface, tonal, primary, ink, sub);
            return;
        }
        let (i, f) = decode(g.popup);
        if let Some(d) = &g.expanded {
            d.draw(s, input, [surface, tonal, primary, ink, sub]);
            return;
        }
        if let Some(p) = &g.icons {
            p.draw(s, [surface, tonal, primary, on, ink]);
            return;
        }
        if let Some(d) = &g.fields.filter {
            d.draw(s, input, [surface, tonal, primary, ink, sub]);
            return;
        }
        if g.fields.system != 0 && !g.fields.script {
            return;
        }
        if g.fields.script {
            g.fields
                .draw_script(s, input, [surface, tonal, primary, ink, sub]);
            return;
        }
        if g.draw_apps(s, input, [surface, tonal, primary, on, ink]) || g.screen_request_active() {
            return;
        }
        if g.draw_multi(s, anchor, [surface, tonal, primary, ink, sub]) {
            return;
        }
        if g.draw_temporal(s, [surface, tonal, primary, on, ink]) {
            return;
        }
        if g.inline_target() {
            s.nodes.clear();
            s.node(56, s.graph, "完成编辑", false);
            s.fill(anchor, if f == NOTE { 0. } else { 15. * z }, primary);
            if f != NOTE && anchor.w > 4. * z && anchor.h > 4. * z {
                s.fill(
                    rect(
                        anchor.x + 2. * z,
                        anchor.y + 2. * z,
                        anchor.w - 4. * z,
                        anchor.h - 4. * z,
                    ),
                    13. * z,
                    surface,
                );
            }
            s.label(
                anchor,
                if f == NOTE { 16. * z } else { 12. * z },
                if f == NOTE { on } else { ink },
                input,
            );
            s.node(3, anchor, "编辑文本", false);
            return;
        }
        if g.draw_special_dialog(s, anchor, [surface, tonal, primary, on, ink]) {
            return;
        }
        let pin = if f >= FIELD {
            g.cards
                .get(&i)
                .and_then(|c| c.model.as_ref())
                .and_then(|m| m.pin(f))
        } else {
            None
        };
        if f >= FIELD && pin.is_none() {
            return;
        }
        if f == NOTE || f == CONTENT || pin.is_some_and(|p| p.options.is_empty()) {
            let width = (w - 40.).min(440.);
            let x = (w - width) * 0.5;
            let y = ((h - 196.) * 0.5).max(0.);
            let compact = h < 196.;
            let b = if compact {
                rect(12., (h - 48.) * 0.5, w - 176., 48.)
            } else {
                rect(x + 16., y + 60., width - 32., 56.)
            };
            if !compact {
                s.fill(rect(x, y, width, 196.), 28., surface);
                s.label(
                    rect(x, y + 10., width, 42.),
                    18.,
                    ink,
                    if f == NOTE {
                        "修改备注"
                    } else {
                        pin.map_or("内容", |p| p.title.as_str())
                    },
                )
            }
            s.fill(b, 14., tonal);
            s.label(b, 16., ink, input);
            s.node(3, b, "编辑文本", false);
            let x = if compact { w - 156. } else { x + width - 160. };
            let y = if compact { b.y } else { y + 132. };
            s.button(
                55,
                rect(x, y, 70., 48.),
                "取消",
                surface,
                primary,
                14.,
                false,
            );
            s.button(
                56,
                rect(x + 74., y, 70., 48.),
                "确定",
                primary,
                on,
                14.,
                false,
            )
        } else {
            let list: Vec<&str> = if let Some(p) = pin {
                p.options.iter().map(String::as_str).collect()
            } else {
                g.cards[&i].options(f).to_vec()
            };
            let rh = 44.;
            let height = rh * list.len() as f32;
            let x = anchor.x.min(w - 136.).max(0.);
            let y = (anchor.y + anchor.h).min(h - height).max(0.)
                - g.options_offset.min((height - h).max(0.));
            s.fill(rect(x, y, 136., height), 12., surface);
            for (idx, name) in list.iter().enumerate() {
                if y + (idx + 1) as f32 * rh < 0. || y + idx as f32 * rh > h {
                    continue;
                }
                let selected = if let Some(p) = pin {
                    if p.multi() {
                        p.value.lines().any(|t| t == *name)
                    } else {
                        p.choice() == idx
                    }
                } else {
                    g.cards[&i].values[f as usize] == idx
                };
                s.button(
                    if pin.is_some() {
                        600 + idx as i32
                    } else {
                        60 + idx as i32
                    },
                    rect(x, y + idx as f32 * rh, 136., rh),
                    if name.is_empty() { " " } else { name },
                    if selected { tonal } else { surface },
                    ink,
                    14.,
                    selected,
                )
            }
        }
    }
}

#[path = "catalog_view.rs"]
mod catalog_view;
use catalog_view::endpoint;
