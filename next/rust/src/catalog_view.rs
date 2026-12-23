use super::*;
// 基准矩形相对所在行换算，滚动、增删与拖动共用同一套槽位计算。
fn local(p: &Pin, b: Rect, part: &[f32]) -> Option<Rect> {
    if p.frame.len() != 4 || part.len() != 4 {
        return None;
    }
    Some(rect(
        b.x + (part[0] - p.frame[0]) * 0.5,
        b.y + (part[1] - p.frame[1]) * 0.5,
        part[2] * 0.5,
        part[3] * 0.5,
    ))
}
fn anchor(p: &Pin, b: Rect) -> [f32; 2] {
    if let Some(v) = local(p, b, &p.slot) {
        return [v.x + v.w / 2., v.y + v.h / 2.];
    }
    if p.vertical {
        [b.x + b.w / 2., b.y + if p.out { b.h - 9. } else { 9. }]
    } else {
        [b.x + if p.out { b.w - 9. } else { 9. }, b.y + b.h / 2.]
    }
}
// 绘制和连线共用瞬时坐标。只沿列表轴平移，同一组内的针脚让位量保持一致。
fn drag_rows(m: &Model, l: &mut Layout, g: &Graph, id: i32, z: f32) {
    let Some((from, to, dx, dy)) = g.drag_pin else {
        return;
    };
    let (card, f) = decode(from);
    if card != id {
        return;
    }
    let Some(src) = m.pin(f).filter(|p| p.dynamic) else {
        return;
    };
    let axis = |r: Rect| if src.vertical { (r.x, r.w) } else { (r.y, r.h) };
    let delta = if src.vertical { dx / z } else { dy / z };
    let bounds = |group: i32| {
        let mut lo = f32::INFINITY;
        let mut hi = f32::NEG_INFINITY;
        for &(j, r) in &l.rows {
            if m.pins[j].bundle == group {
                let (x, size) = axis(r);
                lo = lo.min(x);
                hi = hi.max(x + size);
            }
        }
        (lo, hi)
    };
    let (start, end) = bounds(src.bundle);
    if end <= start {
        return;
    }
    let dst = m.pin(decode(to).1).filter(|p| p.dynamic).unwrap_or(src);
    let (target_start, target_end) = bounds(dst.bundle);
    let direction = delta.signum();
    let extent = end - start;
    let mut offset = 0.;
    let mut prev = 0;
    let mut boundary = false;
    // 逆向拖动从末尾遍历，避免对每个针脚重复查找前后组。
    let mut found = false;
    for n in 0..l.rows.len() {
        let i = if delta < 0. { l.rows.len() - 1 - n } else { n };
        let (j, r) = &mut l.rows[i];
        let p = &m.pins[*j];
        if (p.out, p.vertical) != (src.out, src.vertical) {
            continue;
        }
        if p.bundle == src.bundle {
            found = true;
            offset = delta;
        } else if !found || !p.dynamic {
            if found {
                break;
            }
            continue;
        } else if p.bundle != prev {
            let (x, size) = axis(*r);
            let distance = if delta < 0. {
                start - x - size
            } else {
                x - end
            };
            let committed = if delta < 0. {
                x + size > target_start
            } else {
                x < target_end
            };
            let progress = if committed {
                1.
            } else {
                ((delta.abs() - distance) / extent).clamp(0., 0.9)
            };
            offset = -direction * extent * progress;
            boundary = progress == 0.;
        }
        if boundary {
            break;
        }
        if p.vertical {
            r.x += offset
        } else {
            r.y += offset
        }
        prev = p.bundle;
    }
    // 抓住的行最后画，防止被相邻行覆盖。
    l.rows.sort_by_key(|(j, _)| m.pins[*j].bundle == src.bundle);
}
// 手动执行、Toast 用实际绘制边界求触摸中心，避免拖卡余量重复累加。
pub(super) fn slot_center(a: &Action, f: i32, b: Rect, z: f32) -> Option<[f32; 2]> {
    let [x, y] = match f {
        OUTPUT => [32., b.h / z - 9.],
        INPUT => [32., 9.],
        _ => {
            let y = match uid(f) {
                0 => 126.,
                1 | 2 => 162.,
                3 => 90.,
                4 => 306.,
                _ => return None,
            };
            [
                if uid(f) == 3 { b.w / z - 9. } else { 9. },
                y + a.note_height(),
            ]
        }
    };
    Some([b.x + x * z, b.y + y * z])
}
// PinSlotGeometry：执行线接上/下边缘，数据线接左/右边缘。
// 只移动连线端点。触摸热区、图标、拖动目标均保留在槽位中心。
pub(super) fn endpoint(g: &Graph, k: i32, origin: [f32; 2], z: f32) -> Option<[f32; 2]> {
    let (i, f) = decode(k);
    let a = g.cards.get(&i)?;
    let b = g.bounds(i, origin, z);
    let (pin, mut center) = if let Some(m) = &a.model {
        let mut l = m.layout(a.level, a.note_height(), &a.linked);
        drag_rows(m, &mut l, g, i, z);
        let (j, row) = l.rows.iter().find(|(j, _)| m.pins[*j].uid == uid(f))?;
        let pin = &m.pins[*j];
        let [x, y] = anchor(pin, *row);
        (pin, [b.x + x * z, b.y + y * z])
    } else {
        (a.port(f)?, slot_center(a, f, b, z)?)
    };
    let axis = usize::from(pin.vertical);
    // 导出的槽盒单位是 320dpi 像素；普通槽高 18dp，自定义执行槽高 24dp。
    let radius = pin.slot.get(2 + axis).map_or(9., |size| size / 4.);
    center[axis] += if pin.out { radius * z } else { -radius * z };
    Some(center)
}
impl Card<'_> {
    pub(super) fn catalog_rows(&mut self, m: &Model, l: &Layout, g: &Graph) {
        let mut moving;
        let rows = if g.drag_pin.is_some() {
            moving = Layout {
                rows: l.rows.clone(),
                ..Default::default()
            };
            drag_rows(m, &mut moving, g, self.id, self.z);
            &moving.rows
        } else {
            &l.rows
        };
        for &(j, row) in rows {
            let p = &m.pins[j];
            if self.special_pin(m, p, row, g) {
                continue;
            }
            let get = |part| field(p.uid, part);
            let [x, y] = anchor(p, row);
            let linked = g.cards[&self.id].linked.contains(&p.uid);
            let c = if p.color == 0 || !p.link || p.vertical {
                self.fg
            } else {
                p.color
            };
            if p.dynamic {
                self.hit(
                    get(DRAG),
                    self.area(row.x, row.y, row.w, row.h),
                    "拖动排序",
                    false,
                )
            }
            let tw = p
                .title
                .chars()
                .map(|c| if c.is_ascii() { 6.5 } else { 12.5 })
                .sum::<f32>();
            let growth = p.growth(m.def);
            let title = local(p, row, &p.label).unwrap_or_else(|| {
                if p.vertical {
                    rect(row.x, if p.out { y - 28. } else { y + 9. }, row.w, 18.)
                } else {
                    rect(if p.out { x - 17. - tw } else { x + 17. }, y - 10., tw, 20.)
                }
            });
            if p.class() != "PinIconExecute" {
                self.label(
                    self.area(title.x, title.y, title.w, title.h),
                    if p.vertical { 11. } else { 12. },
                    self.text,
                    &p.title,
                );
            }
            if p.vertical {
                for n in 0..18 {
                    let cut = (n - 10).max(0) as f32;
                    let yy = y - 9. + n as f32;
                    self.fill(self.area(x - 9. + cut, yy, 18. - cut * 2., 1.1), 0., c);
                    if !linked && n > 0 && n < 17 {
                        self.fill(
                            self.area(x - 8. + cut, yy, 16. - cut * 2., 1.1),
                            0.,
                            self.bg,
                        )
                    }
                }
            } else {
                let r = if matches!(
                    p.class(),
                    "PinMap"
                        | "PinList"
                        | "PinApplications"
                        | "PinMultiSelect"
                        | "PinMultiSelectDropdown"
                ) {
                    3.
                } else {
                    9.
                };
                self.outline(
                    self.area(x - 9., y - 9., 18., 18.),
                    r,
                    if p.link { c } else { self.text },
                    if linked {
                        c
                    } else if self.s.dark {
                        0x383838
                    } else {
                        0xe6e6e6
                    },
                )
            }
            if p.class() == "PinMap" {
                self.fill(self.area(x - 3., y - 9., 2., 18.), 0., c);
            }
            if p.link && p.add.is_empty() {
                self.hit(
                    get(SLOT),
                    self.area(x - 13., y - 13., 26., 26.),
                    &format!("{}{}", p.title, if p.out { "输出" } else { "输入" }),
                    linked,
                )
            }
            if p.dynamic {
                let rem = local(p, row, &p.remove)
                    .map(|mut r| {
                        r.x += growth;
                        r
                    })
                    .unwrap_or_else(|| {
                        if p.vertical {
                            rect(row.x, row.y, 36., 36.)
                        } else {
                            rect(row.x + row.w - 58., row.y, 32., 32.)
                        }
                    });
                let side = rem.w.min(rem.h).min(34.);
                let b = self.area(rem.x + 1., rem.y + 1., side, side);
                self.outline(
                    b,
                    side / 2.,
                    if self.s.dark { 0x999999 } else { 0x797979 },
                    self.bg,
                );
                icon(
                    self.s,
                    self.area(rem.x + 4., rem.y + 4., 28., 28.),
                    if p.vertical { self.text } else { self.fg },
                    "icon_remove",
                );
                self.hit(get(MINUS), b, "移除针脚", false);
                icon(
                    self.s,
                    self.area(rem.x + 40., rem.y + 4., 28., 28.),
                    self.fg,
                    "icon_drag_pan",
                );
            }
            let mut widget = local(p, row, &p.widget).map(|mut r| {
                r.w += growth;
                r
            });
            if widget.is_none() && p.frame.is_empty() {
                if p.vertical && p.class() == "PinStringExecute" {
                    widget = Some(rect(row.x + 4., row.y + 36., row.w - 8., 28.))
                } else if !p.out {
                    widget = Some(rect(title.x + title.w + 8., row.y, p.widget_width(), 36.))
                }
            }
            if !p.add.is_empty() {
                let wx = widget.map_or(title.x + title.w + 8., |v| v.x);
                self.outline(
                    self.area(wx + 4., y - 14., 28., 28.),
                    14.,
                    if self.s.dark { 0x555555 } else { 0xcfcfcf },
                    self.bg,
                );
                icon(
                    self.s,
                    self.area(wx + 6., y - 12., 24., 24.),
                    self.text,
                    "add",
                );
                self.hit(get(PLUS), self.area(wx, y - 18., 36., 36.), &p.title, false);
                continue;
            }
            if linked && !p.out {
                continue;
            }
            if let Some(r) = widget.filter(|r| r.w > 0.) {
                self.pin_control(p, r, CAT.cards[m.def].id == "SCRIPT" && p.origin == 2);
            }
            if let Some(r) = local(p, row, &p.copy)
                .map(|mut r| {
                    r.x += growth;
                    r
                })
                .or_else(|| {
                    if p.frame.is_empty() && !p.out {
                        widget.map(|v| rect(v.x + v.w, row.y, 36., 36.))
                    } else {
                        None
                    }
                })
            {
                let paste = g.clipboard.as_ref().is_some_and(|v| v.class() == p.class());
                icon(
                    self.s,
                    self.area(r.x + 4., r.y + 4., 28., 28.),
                    self.fg,
                    if paste { "content_paste" } else { "copy" },
                );
                self.hit(
                    get(DUP),
                    self.area(r.x, r.y, r.w, r.h),
                    if paste {
                        "粘贴针脚值"
                    } else {
                        "复制针脚值"
                    },
                    false,
                )
            }
        }
    }

    // 原版描边按钮外框 28dp，触摸范围 36dp。
    fn pin_button(&mut self, x: f32, y: f32, name: &str) {
        self.outline(
            self.area(x + 4., y + 4., 28., 28.),
            14.,
            if self.s.dark { 0x555555 } else { 0xcfcfcf },
            self.bg,
        );
        if name == "今" {
            self.label(self.area(x, y, 36., 36.), 10., self.text, name);
        } else {
            icon(self.s, self.area(x + 6., y + 6., 24., 24.), self.text, name);
        }
    }
    // 复合输入按原顺序各自登记命中，范围锁在两个输入框前景。
    pub(super) fn composite_control(&mut self, p: &Pin, r: Rect) {
        let range = p.class() == "PinValueArea";
        let locked = range && p.range_locked();
        let labels: &[&str] = match p.class() {
            "PinArea" => &["左", "上", "右", "下"],
            "PinPoint" => &["X", "Y"],
            _ => &["最小", "最大"],
        };
        let parts = p.parts();
        let mut x = r.x;
        for (n, label) in labels.iter().enumerate() {
            let w = match p.class() {
                "PinArea" if n < 2 => 36.,
                "PinArea" => (r.w - 108.) / 2.,
                "PinPoint" => (r.w - 36.) / 2.,
                _ => (r.w - 8.) / 2.,
            };
            self.outline(self.area(x, r.y + 3.5, w, 30.), 15., self.text, self.bg);
            let lw = if range { 33. } else { 16. };
            let caption = self.area(x + (w - lw) / 2., r.y - 2., lw, 12.);
            self.fill(caption, 0., self.bg);
            self.label(caption, 11., self.text, label);
            let value = parts.get(n).map_or("", String::as_str);
            self.label(
                self.area(x + 2., r.y + 7., w - 4., 23.),
                12.,
                if locked && n == 1 { self.text } else { self.fg },
                value,
            );
            if !locked || n == 0 {
                self.hit(
                    component(p.uid, n),
                    self.area(x, r.y, w, 36.),
                    &format!("{}，{label}，{value}", p.title),
                    false,
                );
            }
            x += w + if range { 8. } else { 0. };
        }
        if range {
            let x = r.x + r.w / 2. - 18.;
            if locked {
                self.fill(self.area(x + 4., r.y + 4., 28., 28.), 13., self.fg);
                icon(
                    self.s,
                    self.area(x + 6., r.y + 6., 24., 24.),
                    self.bg,
                    "lock",
                );
            } else {
                self.pin_button(x, r.y, "lock_open");
            }
            self.hit(
                component(p.uid, 2),
                self.area(x + 4., r.y + 4., 28., 28.),
                if locked {
                    "解锁范围"
                } else {
                    "锁定范围"
                },
                locked,
            )
        } else {
            self.pin_button(
                x,
                r.y,
                if p.class() == "PinArea" {
                    "icon_area"
                } else {
                    "icon_my_location"
                },
            );
            self.hit(
                field(p.uid, VALUE),
                self.area(x, r.y, 36., 36.),
                &format!("选择{}", p.title),
                false,
            );
        }
    }
    // 采样结果只在预览槽绘制，整张图和轨迹 JSON 不写入无障碍标题。
    fn sample_thumbnail(&mut self, p: &Pin, r: Rect) {
        match p.class() {
            "PinColor" => {
                let b = self.area(r.x, r.y + 6., r.w - 36., 24.);
                let rgb = crate::screen_picker::color(&p.value);
                self.fill(b, 0., rgb);
                let light =
                    ((rgb >> 16) * 299 + ((rgb >> 8) & 255) * 587 + (rgb & 255) * 114) > 128000;
                self.label(
                    b,
                    12.,
                    if light { 0 } else { 0xffffff },
                    if p.value.is_empty() {
                        "(0,0,0)"
                    } else {
                        &p.value
                    },
                );
            }
            "PinImage" => {
                if crate::shortcut::is_icon(&p.value) {
                    icon(
                        self.s,
                        self.area(r.x + 2., r.y + 2., 32., 32.),
                        self.fg,
                        &p.value,
                    );
                    if matches!(
                        p.kind.as_str(),
                        "PinImage/IMAGE/FILE_CONTENT" | "PinImage/IMAGE/WITH_ICON"
                    ) {
                        self.hit(
                            field(p.uid, 6),
                            self.area(r.x, r.y, 36., 36.),
                            "预览图片",
                            false,
                        );
                    }
                    return;
                }
                // 只解析固定长度的缩略图，避免每次绘制解码 PNG。
                if let Some((_, tail)) = p.value.split_once(r#""pixels":["#) {
                    if let Some((pixels, _)) = tail.split_once(']') {
                        for (i, v) in pixels.split(',').take(256).enumerate() {
                            if let Ok(c) = v.parse::<u32>() {
                                self.fill(
                                    self.area(
                                        r.x + 2. + (i % 16) as f32 * 2.,
                                        r.y + 2. + (i / 16) as f32 * 2.,
                                        2.1,
                                        2.1,
                                    ),
                                    0.,
                                    c,
                                );
                            }
                        }
                    }
                }
            }
            _ => {
                if let Ok(v) = serde_json::from_str::<serde_json::Value>(&p.value) {
                    let w = v["width"].as_f64().unwrap_or(1.) as f32;
                    let h = v["height"].as_f64().unwrap_or(1.) as f32;
                    if let Some(points) = v["points"].as_array() {
                        for p in points.iter().step_by(points.len().div_ceil(144).max(1)) {
                            let x = p[2].as_f64().unwrap_or_default() as f32 / w.max(1.);
                            let y = p[3].as_f64().unwrap_or_default() as f32 / h.max(1.);
                            self.fill(
                                self.area(r.x + 2. + 30. * x, r.y + 2. + 30. * y, 2., 2.),
                                1.,
                                self.fg,
                            );
                        }
                    }
                }
            }
        }
    }
    // 控件只占导出的值区域，复制按钮、移除按钮、拖柄仍各有独立位置。
    pub(super) fn pin_control(&mut self, p: &Pin, r: Rect, script: bool) {
        if matches!(p.class(), "PinApplication" | "PinApplications") {
            let b = self.area(r.x, r.y, r.w, r.h);
            crate::apps::draw_value(self.s, self.id, p, b, self.z, [self.fg, self.bg, self.text]);
            return;
        }
        if matches!(p.class(), "PinArea" | "PinPoint" | "PinValueArea") {
            self.composite_control(p, r);
            return;
        }
        let y = r.y + r.h / 2.;
        if matches!(p.class(), "PinDate" | "PinTime" | "PinPeriodic") {
            let date = p.class() == "PinDate";
            let x = r.x + r.w - if date { 72. } else { 36. };
            let b = self.area(r.x, r.y + 3.5, x - r.x, 30.);
            self.outline(b, 15., self.text, self.bg);
            self.label(b, 12., self.fg, &temporal::caption(p));
            self.pin_button(
                x,
                r.y,
                match p.class() {
                    "PinDate" => "icon_calendar_month",
                    "PinTime" => "icon_schedule",
                    _ => "icon_timer",
                },
            );
            self.hit(
                field(p.uid, VALUE),
                self.area(x, r.y, 36., 36.),
                &format!("选择{}", p.title),
                false,
            );
            if date {
                self.pin_button(x + 36., r.y, "今");
                self.hit(
                    component(p.uid, 0),
                    self.area(x + 36., r.y, 36., 36.),
                    "今",
                    false,
                );
            }
            return;
        }
        match p.class() {
            "PinBoolean" => {
                let on = p.value == "true";
                let x = r.x + (r.w - 39.) / 2.;
                let color = if on {
                    self.fg
                } else if self.s.dark {
                    0x999999
                } else {
                    0x797979
                };
                let track = if on {
                    color
                } else if self.s.dark {
                    0x383838
                } else {
                    0xe6e6e6
                };
                self.outline(self.area(x, y - 12., 39., 24.), 12., color, track);
                self.fill(
                    self.area(x + if on { 21. } else { 6. }, y - 6., 12., 12.),
                    6.,
                    if on { self.bg } else { color },
                );
            }
            "PinMultiSelect" | "PinTouchPath" | "PinApplication" | "PinApplications"
            | "PinImage" | "PinColor" | "PinShortcutString" => {
                let name = match p.class() {
                    "PinMultiSelect" => "icon_data_array",
                    "PinTouchPath" => "icon_gesture",
                    "PinImage" => "icon_image",
                    "PinColor" => "icon_palette",
                    "PinShortcutString" => "icon_share",
                    _ => "apps",
                };
                let x = r.x + r.w - 36.;
                self.pin_button(x, r.y, name);
                if matches!(p.class(), "PinColor" | "PinTouchPath" | "PinImage") {
                    self.sample_thumbnail(p, r);
                    self.hit(
                        field(p.uid, VALUE),
                        self.area(x, r.y, 36., 36.),
                        &p.title,
                        false,
                    );
                    return;
                } else if p.class() == "PinMultiSelect" && r.w > 36. {
                    self.label(
                        self.area(r.x, y - 14., r.w - 36., 28.),
                        12.,
                        self.fg,
                        &p.value.replace('\n', "、"),
                    );
                } else if p.class() == "PinApplications" && r.w > 36. {
                    icon(self.s, self.area(r.x, y - 12., 24., 24.), self.fg, "apps");
                }
            }
            "PinNodeFilterList" => {
                let v = if p.caption.is_empty() {
                    "无条件"
                } else {
                    &p.caption
                };
                self.label(self.area(r.x, y - 14., r.w - 36., 28.), 12., self.fg, v);
                self.pin_button(r.x + r.w - 36., r.y, "icon_data_array");
                self.hit(
                    field(p.uid, VALUE),
                    self.area(r.x + r.w - 36., r.y, 36., 36.),
                    "条件列表",
                    false,
                );
                return;
            }
            "PinSingleSelect" | "PinMultiSelectDropdown" => {
                let value = if p.class() == "PinMultiSelectDropdown" {
                    if p.value.is_empty() {
                        "全部".into()
                    } else {
                        p.value.replace('\n', "、")
                    }
                } else {
                    p.show().to_owned()
                };
                self.outline(
                    self.area(r.x + 4., y - 14., r.w - 8., 28.),
                    14.,
                    self.text,
                    self.bg,
                );
                self.label(
                    self.area(r.x + 8., y - 13., r.w - 36., 26.),
                    12.,
                    self.fg,
                    &value,
                );
                icon(
                    self.s,
                    self.area(r.x + r.w - 32., y - 12., 24., 24.),
                    self.fg,
                    "keyboard_arrow_down",
                );
            }
            _ => {
                let extra = match p.class() {
                    _ if script => "icon_edit",
                    "PinUrlString" => "content_copy",
                    "PinTaskString" => "icon_assignment",
                    "PinVariableString" => "icon_upload",
                    "PinRingtoneString" => "icon_notifications",
                    "PinFileContentString" => "icon_folder",
                    "PinNodePathString" => "icon_widgets",
                    "PinNodePathTextString" => "icon_text_fields",

                    _ => "",
                };
                let mut w = r.w;
                if !extra.is_empty() {
                    w -= 36.;
                    self.pin_button(r.x + w, r.y, extra);
                    if script
                        || matches!(p.class(), "PinFileContentString" | "PinNodePathTextString")
                    {
                        self.hit(
                            component(p.uid, 5),
                            self.area(r.x, r.y, w, r.h),
                            &p.title,
                            false,
                        );
                    }
                    self.hit(
                        field(p.uid, VALUE),
                        self.area(r.x + w, r.y, 36., 36.),
                        &format!("选择{}", p.title),
                        false,
                    );
                }
                if p.class() == "PinIconExecute" {
                    let x = r.x + (r.w - 36.) / 2.;
                    let bounds = self.area(x, r.y, 36., 36.);
                    self.outline(bounds, 18., self.text, self.bg);
                    if !p.icon.is_empty() {
                        icon(
                            self.s,
                            self.area(x + 6., r.y + 6., 24., 24.),
                            self.fg,
                            &p.icon,
                        );
                    }
                    self.hit(field(p.uid, 6), bounds, "请选择一个图标", false);
                    let top = r.y + r.h - 36.;
                    self.outline(self.area(r.x, top + 3.5, w, 30.), 15., self.text, self.bg);
                    self.label(
                        self.area(r.x + 3., top + 5., w - 6., 27.),
                        12.,
                        self.fg,
                        p.show(),
                    );
                    self.hit(
                        field(p.uid, VALUE),
                        self.area(r.x, top, w, 36.),
                        "执行名称",
                        false,
                    );
                    return;
                }
                let top = r.y + r.h - 36.;
                self.outline(self.area(r.x, top + 3.5, w, 30.), 15., self.text, self.bg);
                self.label(
                    self.area(r.x + 3., top + 5., w - 6., 27.),
                    12.,
                    self.fg,
                    p.show(),
                );
                if !extra.is_empty() {
                    return;
                }
            }
        }
        self.hit(
            field(p.uid, VALUE),
            self.area(r.x, r.y, r.w, r.h),
            &format!("{}，{}", p.title, p.show()),
            p.value == "true",
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn insert_rows_preserve_editors_and_buttons() {
        for (i, c) in CAT.cards.iter().enumerate() {
            let Some((j, add)) = c.pins.iter().enumerate().find(|(_, p)| !p.add.is_empty()) else {
                continue;
            };
            let mut m = Model::new(i);
            for k in 0..2 {
                m.insert(field(j as i32, PLUS));
                let layout = m.layout(2, 0., &[]);
                for n in j..j + add.add.len() {
                    let p = &m.pins[n];
                    let r = layout.rows.iter().find(|(i, _)| *i == n).unwrap().1;
                    let rem = local(p, r, &p.remove).unwrap();
                    assert!(rem.x + 72. <= r.x + r.w, "{} {}", c.id, k);
                    if matches!(
                        p.class(),
                        "PinPoint"
                            | "PinInteger"
                            | "PinDouble"
                            | "PinString"
                            | "PinBoolean"
                            | "PinIconExecute"
                            | "PinStringExecute"
                    ) {
                        let edit = local(p, r, &p.widget).unwrap();
                        if p.vertical {
                            assert!(edit.y >= rem.y + rem.h)
                        } else {
                            let copy = local(p, r, &p.copy).unwrap();
                            assert!(
                                edit.x + edit.w <= copy.x && copy.x + copy.w <= rem.x,
                                "{}",
                                c.id
                            );
                        }
                    }
                }
                m.remove(field(m.pins[j].uid, MINUS));
            }
        }
    }
    #[test]
    fn independent_components_and_range_lock() {
        let mut range = Model::new(index("DELAY"))
            .pins
            .into_iter()
            .find(|p| p.class() == "PinValueArea")
            .unwrap();
        range.set_part(0, "123");
        assert_eq!(range.value, "123,123");
        range.toggle_range_lock();
        range.set_part(1, "456");
        assert_eq!(range.value, "123,456");
        range.toggle_range_lock();
        assert_eq!(range.value, "123,123");
        let mut area = Model::new(index("WAIT_NODE"))
            .pins
            .into_iter()
            .find(|p| p.class() == "PinArea")
            .unwrap();
        area.set_part(2, "45");
        assert_eq!(area.value, "1080(0,0,45,1920)");
        for i in 0..4 {
            let f = component(area.uid, i);
            assert!(!is_slot(f));
            assert_eq!(uid(f), area.uid);
            assert_eq!(decode(key(23, f)), (23, f));
        }
    }
    #[test]
    fn edges_match_exported_slot_bounds_at_each_zoom() {
        let mut g = Graph::default();
        for id in [
            "NUMBER_ADD",
            "DELAY",
            "CUSTOM_START",
            "CUSTOM_END",
            "SEND_TOAST",
            "MANUAL_START",
        ] {
            g.add(Action::from_def(index(id)));
        }
        for z in [0.2, 0.75, 2.5] {
            let origin = [-111., 97.];
            for (&i, a) in &g.cards {
                let b = g.bounds(i, origin, z);
                for f in a.ports() {
                    let p = a.port(f).unwrap();
                    if p.slot.len() != 4 {
                        continue;
                    }
                    let center = if a.model.is_some() {
                        [
                            b.x + (p.slot[0] + p.slot[2] / 2.) * z / 2.,
                            b.y + (p.slot[1] + p.slot[3] / 2.) * z / 2.,
                        ]
                    } else {
                        slot_center(a, f, b, z).unwrap()
                    };
                    let mut expected = center;
                    let axis = usize::from(p.vertical);
                    expected[axis] += p.slot[axis + 2] * z / 4. * if p.out { 1. } else { -1. };
                    assert_eq!(
                        endpoint(&g, key(i, f), origin, z),
                        Some(expected),
                        "{} {}",
                        a.definition().id,
                        p.title
                    );
                }
            }
        }
    }
    #[test]
    fn drag_and_links_use_same_scaled_offsets() {
        let mut g = Graph::default();
        g.add(Action::from_def(index("POINT_TO_TOUCH")));
        let m = g.cards.get_mut(&0).unwrap().model.as_mut().unwrap();
        m.insert(field(2, PLUS));
        m.insert(field(2, PLUS));
        let pin = |uid| key(0, field(uid, SLOT));
        let get = |g: &Graph, uid| endpoint(g, pin(uid), [0.; 2], 0.5).unwrap();
        let init: Vec<_> = (0..8).map(|i| get(&g, i)).collect();
        g.drag_pin = Some((key(0, field(4, DRAG)), key(0, field(6, DRAG)), 48., 23.));
        for i in [0, 1, 4, 5, 6, 7] {
            let [x, y] = init[i];
            assert_eq!(
                get(&g, i as i32),
                [
                    x,
                    y + match i {
                        4 | 5 => 23.,
                        6 | 7 => -36.,
                        _ => 0.,
                    }
                ]
            );
        }
    }
}
