//! 蓝图相机与总览。内容坐标始终用 12dp 网格，平移/缩放只应用一次。
use crate::{
    catalog::*,
    graph::*,
    scene::{rect, Item, Rect, Scene},
};
use std::{
    cell::RefCell,
    collections::{BTreeMap, HashMap, HashSet},
    hash::{DefaultHasher, Hash, Hasher},
};

const NORMAL: f32 = 0.75;
const FLOOR: f32 = 0.025;
const TILE: f32 = 128. * CELL;
const LIMIT: usize = 32 * 1024 * 1024;
pub(crate) fn active(zoom: f32) -> bool {
    zoom * NORMAL < 0.2
}
pub(crate) fn edit_zoom(zoom: f32) -> f32 {
    if zoom * NORMAL < 0.35 {
        0.65 / NORMAL
    } else {
        zoom
    }
}
// 最小手势倍率随超大蓝图适配值下调，普通图仍以 2.5% 为限。
pub(crate) fn clamp(zoom: f32, floor: f32) -> f32 {
    let min = if floor > 0. {
        floor.min(FLOOR / NORMAL)
    } else {
        FLOOR / NORMAL
    };
    if zoom.is_nan() {
        return min;
    }
    zoom.clamp(min, 2. / NORMAL)
}
fn base(view: Rect) -> [f32; 2] {
    [view.x + (view.w - 234.) * 0.5, view.y + 62.]
}
fn union(a: Rect, b: Rect) -> Rect {
    if a.w <= 0. || a.h <= 0. {
        return b;
    }
    let x = a.x.min(b.x);
    let y = a.y.min(b.y);
    rect(
        x,
        y,
        (a.x + a.w).max(b.x + b.w) - x,
        (a.y + a.h).max(b.y + b.h) - y,
    )
}
// 一次扫描生成执行输入集合，避免对每张卡再遍历整图。
fn incoming(g: &Graph) -> HashSet<i32> {
    g.pairs()
        .into_iter()
        .filter_map(|(_, k)| {
            let (i, f) = decode(k);
            (f == INPUT).then_some(i)
        })
        .collect()
}
fn bounds(a: &Action, linked: bool) -> Rect {
    let [w, h] = a.size(linked);
    rect(
        a.pos[0] as f32 * CELL,
        a.pos[1] as f32 * CELL,
        w.max(CELL),
        h.max(CELL),
    )
}
pub(crate) fn fit(
    g: &Graph,
    view: Rect,
    pan: &mut [f32; 2],
    zoom: &mut f32,
    floor: &mut f32,
) -> bool {
    if g.cards.is_empty() || view.w <= 48. || view.h <= 168. {
        return false;
    }
    let inputs = incoming(g);
    let area = g.cards.iter().fold(Rect::default(), |area, (i, a)| {
        union(area, bounds(a, inputs.contains(i)))
    });
    let scale = ((view.w - 48.) / area.w)
        .min((view.h - 168.) / area.h)
        .min(NORMAL);
    if !scale.is_finite() || scale <= 0. {
        return false;
    }
    let [x, y] = base(view);
    *zoom = scale / NORMAL;
    *floor = clamp(0., *floor).min(*zoom);
    *pan = [
        view.x + view.w * 0.5 - x - (area.x + area.w * 0.5) * scale,
        view.y + view.h * 0.5 - 4. - y - (area.y + area.h * 0.5) * scale,
    ];
    true
}
// 只处理总览背景单击，优先命中普通卡，备注在其下。聚焦不改历史和连线。
pub(crate) fn tap(
    g: &mut Graph,
    view: Rect,
    pan: &mut [f32; 2],
    zoom: &mut f32,
    x: f32,
    y: f32,
) -> bool {
    if !active(*zoom) || *zoom <= 0. || !view.contains(x, y) {
        return false;
    }
    let [ox, oy] = base(view);
    let z = *zoom * NORMAL;
    let (cx, cy) = ((x - ox - pan[0]) / z, (y - oy - pan[1]) / z);
    let inputs = incoming(g);
    let mut target = None;
    for (&id, a) in g
        .cards
        .iter()
        .filter(|(i, _)| Some(**i) != g.front)
        .chain(g.front.and_then(|id| g.cards.get_key_value(&id)))
    {
        let b = bounds(a, inputs.contains(&id));
        if b.contains(cx, cy) && (target.is_none() || a.definition().id != "SHOW_TEXT") {
            target = Some((id, b));
        }
    }
    g.selected.clear();
    if let Some((id, b)) = target {
        *zoom = edit_zoom(*zoom);
        let z = *zoom * NORMAL;
        *pan = [
            view.x + (view.w - b.w * z) * 0.5 - b.x * z - ox,
            view.y + (view.h - b.h * z) / 3. - b.y * z - oy,
        ];
        g.front = Some(id);
        g.selected.push(id);
        g.popup = 0;
        true
    } else {
        false
    }
}
// 细线两级渐隐，网格低于可显示精度时只保留轴线，防止超大坐标触发无限遍历。
pub(crate) fn grid(s: &mut Scene, origin: [f32; 2], z: f32, bg: u32, color: u32) {
    let mut step = CELL * z;
    if !step.is_finite() || step <= 0. {
        return;
    }
    let mut lod = 0;
    while step < 4. && lod < 2 {
        step *= 10.;
        lod += 1;
    }
    let mut thin = 0;
    for shift in [0, 8, 16] {
        let a = (bg >> shift) & 255;
        let b = (color >> shift) & 255;
        thin |= ((a * lod * 2 + b * (5 - lod * 2)) / 5) << shift;
    }
    for (i, o) in origin.into_iter().enumerate() {
        let len = [s.graph.w, s.graph.h][i];
        let mut draw = |p: f32, d: f32, c: u32| {
            s.fill(
                if i == 0 {
                    rect(p, 0., d, s.graph.h)
                } else {
                    rect(0., p, s.graph.w, d)
                },
                0.,
                c,
            )
        };
        if step < 0.5 {
            if o >= 0. && o < len {
                draw(o, 1.4, color)
            }
            continue;
        }
        let start = o.rem_euclid(step);
        for j in 0..((len - start) / step).ceil().max(0.) as usize {
            let a = start + step * j as f32;
            let k = ((a - o) / step).round() as i64;
            let (d, c) = if k == 0 {
                (1.4, color)
            } else if k % 10 == 0 {
                (0.7, color)
            } else {
                (0.32, thin)
            };
            draw(a, d, c);
        }
    }
}
#[derive(Default)]
pub(crate) struct Cache(RefCell<Option<Snapshot>>);
struct Snapshot {
    signature: u64,
    tiles: BTreeMap<(u8, i32, i32), Tile>,
    bytes: usize,
}
#[derive(Default)]
struct Tile {
    area: Rect,
    items: Vec<Item>,
}
type Palette = [u32; 5];
// 缓存内容不包含相机。针脚顺序、值、展开状态、颜色和线端变化均触发重建。
fn signature(g: &Graph, colors: Palette) -> u64 {
    let mut key = DefaultHasher::new();
    colors.hash(&mut key);
    g.task_id.hash(&mut key);
    for (id, a) in &g.cards {
        (
            id,
            a.pos,
            a.level,
            a.locked,
            a.next,
            a.manual,
            a.title(),
            &a.note,
            &a.content,
            &a.linked,
            &a.wires,
            a.values,
        )
            .hash(&mut key);
        if let Some(m) = &a.model {
            m.def.hash(&mut key);
            m.text_size.map(|v| v.map(f32::to_bits)).hash(&mut key);
            for p in &m.pins {
                (
                    p.uid, &p.kind, &p.title, p.vertical, p.out, p.dynamic, p.hidden, p.visible,
                    p.link, p.index, p.color, &p.caption,
                )
                    .hash(&mut key);
                if !matches!(p.class(), "PinImage" | "PinTouchPath") {
                    p.value.hash(&mut key)
                }
            }
        }
    }
    key.finish()
}
impl Snapshot {
    fn add(&mut self, layer: u8, b: Rect, items: &mut Vec<Item>) {
        let tile = self
            .tiles
            .entry((
                layer,
                (b.x / TILE).floor() as i32,
                (b.y / TILE).floor() as i32,
            ))
            .or_default();
        tile.area = union(tile.area, b);
        self.bytes += items.len() * std::mem::size_of::<Item>()
            + items.iter().map(|item| item.text.capacity()).sum::<usize>();
        tile.items.append(items);
    }
    fn replay(&self, s: &mut Scene, [x, y]: [f32; 2], z: f32) {
        let view = rect(-x / z, -y / z, s.graph.w / z, s.graph.h / z);
        for tile in self.tiles.values() {
            if view.clip(tile.area).is_none() {
                continue;
            }
            for item in &tile.items {
                let b = item.bounds;
                if view.clip(b).is_none() {
                    continue;
                }
                let dst = rect(x + b.x * z, y + b.y * z, b.w * z, b.h * z);
                if item.text.is_empty() {
                    s.fill(dst, item.radius * z, item.color)
                } else if dst.h >= 0.6 && dst.w >= 0.6 {
                    s.label(
                        dst,
                        if item.size < 0. {
                            -dst.h
                        } else {
                            item.size * z
                        },
                        item.color,
                        &item.text,
                    )
                }
            }
        }
    }
}
impl Cache {
    pub(crate) fn draw(
        &self,
        g: &Graph,
        s: &mut Scene,
        origin: [f32; 2],
        z: f32,
        colors: Palette,
    ) -> bool {
        let mut cache = self.0.borrow_mut();
        if z >= 0.2 || g.cards.len() <= 80 {
            *cache = None;
            return false;
        }
        let id = signature(g, colors);
        if cache.as_ref().is_none_or(|data| data.signature != id) {
            *cache = Some(build(id, g, colors));
        }
        let view = cache.as_ref().unwrap();
        view.replay(s, origin, z);
        if view.bytes > LIMIT {
            *cache = None
        }
        true
    }
}
// 总览保留原卡绘制顺序。连线单独分区，跨屏幕的线不会随两端卡片一起被剔除。
fn build(signature: u64, g: &Graph, colors: Palette) -> Snapshot {
    let mut out = Snapshot {
        signature,
        tiles: BTreeMap::new(),
        bytes: 0,
    };
    let mut scene = Scene::default();
    let inputs = incoming(g);
    let mut slots = HashMap::new();
    let mut full_bytes = 0usize;
    let [surface, stroke, primary, text, header] = colors;
    scene.dark = surface < 0x808080;
    for (&id, a) in &g.cards {
        let b = bounds(a, inputs.contains(&id));
        let def = a.definition();
        let note = def.id == "SHOW_TEXT";
        let bytes = ((b.w * 0.2).ceil() * (b.h * 0.2).ceil() * 4.) as usize;
        let full = full_bytes.saturating_add(bytes) <= 2 * 1024 * 1024
            && matches!(
                def.id.as_str(),
                "DELAY"
                    | "NUMBER_SUB"
                    | "NUMBER_DIV"
                    | "NUMBER_MOD"
                    | "NUMBER_ABS"
                    | "NUMBER_GREATER"
                    | "NUMBER_TO_INT"
                    | "BOOLEAN_NOT"
                    | "STRING_EQUAL"
                    | "STRING_SUBSTRING"
                    | "STRING_REPLACE"
                    | "GET_CURRENT_TIME"
                    | "BATTERY_START"
                    | "SCREEN_START"
            )
            && a.model
                .as_ref()
                .is_some_and(|m| m.pins.iter().all(|p| !p.dynamic));
        if full {
            full_bytes += bytes;
            crate::blueprint::stamp(&mut scene, g, id, b, colors);
            scene.nodes.clear();
        } else {
            scene.fill(b, CELL * 0.72, stroke);
            let border = CELL * 0.18;
            scene.fill(
                rect(
                    b.x + border,
                    b.y + border,
                    b.w - border * 2.,
                    b.h - border * 2.,
                ),
                CELL * 0.6,
                surface,
            );
            if !note {
                scene.label(
                    rect(
                        b.x + CELL * 0.75,
                        b.y + CELL * 0.65,
                        CELL * 1.25,
                        CELL * 1.25,
                    ),
                    -15.,
                    primary,
                    &def.icon,
                );
            }
            label(
                &mut scene,
                b.x + CELL * 2.5,
                b.y + CELL * 1.26,
                b.w - CELL * 3.,
                CELL * 1.12,
                primary,
                a.title(),
            );
            label(
                &mut scene,
                b.x + CELL,
                b.y + CELL * 2.8,
                b.w - CELL * 2.,
                CELL * 0.92,
                text,
                &a.note,
            );
        }
        if !note {
            let mut groups: [Vec<(i32, &Pin)>; 4] = Default::default();
            if let Some(m) = &a.model {
                for (j, _) in m.layout(a.level, a.note_height(), &a.linked).rows {
                    let p = &m.pins[j];
                    groups[2 * p.vertical as usize + p.out as usize].push((field(p.uid, SLOT), p));
                }
            } else {
                for f in a.ports() {
                    if a.level == 0
                        && !(f == INPUT && inputs.contains(&id)
                            || f == OUTPUT && a.next.is_some()
                            || a.linked.contains(&uid(f)))
                    {
                        continue;
                    }
                    if let Some(p) = a.port(f) {
                        groups[2 * p.vertical as usize + p.out as usize].push((f, p));
                    }
                }
            }
            let start = (CELL * if a.note.trim().is_empty() { 3.6 } else { 4.8 }).min(b.h * 0.7);
            for group in groups {
                let count = group.len() as f32;
                for (i, (f, p)) in group.into_iter().enumerate() {
                    let idx = i as f32;
                    let x = b.x
                        + if p.vertical {
                            b.w * (idx + 1.) / (count + 1.)
                        } else if p.out {
                            b.w - CELL * 0.45
                        } else {
                            CELL * 0.45
                        };
                    let y = b.y
                        + if p.vertical {
                            if p.out {
                                b.h
                            } else {
                                0.
                            }
                        } else {
                            start
                                + ((b.h - start - CELL * 0.5).max(0.) / count).min(CELL * 1.5)
                                    * (idx + 0.5)
                        };
                    if p.link {
                        let k = key(id, f);
                        let center = if full {
                            crate::blueprint::stamp_endpoint(g, k).unwrap_or([x, y])
                        } else {
                            [x, y]
                        };
                        slots.insert(k, (center, p.vertical));
                    }
                    if full {
                        continue;
                    }
                    let radius = CELL * 0.36;
                    scene.fill(
                        rect(x - radius, y - radius, radius * 2., radius * 2.),
                        radius,
                        if p.vertical { text } else { primary },
                    );
                    if p.vertical {
                        label(
                            &mut scene,
                            x - CELL,
                            y + if p.out { -CELL * 0.8 } else { CELL * 0.68 },
                            CELL * 3.6,
                            CELL * 0.85,
                            text,
                            &p.title,
                        );
                    } else {
                        let width = b.w * 0.32;
                        let lx = if p.out {
                            b.x + b.w - width - CELL
                        } else {
                            b.x + CELL
                        };
                        label(&mut scene, lx, y, width, CELL * 0.87, text, &p.title);
                        if !p.out && !a.linked.contains(&p.uid) {
                            let w = b.w - 2. * (CELL + width);
                            let v = match p.class() {
                                "PinImage" => "图片",
                                "PinTouchPath" => "手势",
                                "PinList" => "列表",
                                "PinMap" => "字典",
                                _ if a.model.is_none() && p.title == "内容" => &a.content,
                                _ => p.show(),
                            };
                            if w > CELL && !v.is_empty() {
                                scene.fill(
                                    rect(lx + width, y - CELL * 0.58, w, CELL * 1.16),
                                    CELL * 0.5,
                                    header,
                                );
                                label(
                                    &mut scene,
                                    lx + width + CELL * 0.35,
                                    y,
                                    w - CELL * 0.7,
                                    CELL * 0.84,
                                    text,
                                    v,
                                );
                            }
                        }
                    }
                }
            }
        }
        out.add(if note { 1 } else { 2 }, b, &mut scene.items);
    }
    for (from, to) in g.pairs() {
        if let (Some(&(a, vertical)), Some(&(b, _))) = (slots.get(&from), slots.get(&to)) {
            if vertical {
                crate::blueprint::wire(&mut scene, a, b, 1., text)
            } else {
                crate::blueprint::wire(&mut scene, [a[1], a[0]], [b[1], b[0]], 1., text);
                for item in &mut scene.items {
                    let r = item.bounds;
                    item.bounds = rect(r.y, r.x, r.h, r.w);
                }
            }
            let area = scene
                .items
                .iter()
                .fold(Rect::default(), |b, i| union(b, i.bounds));
            out.add(0, area, &mut scene.items);
        }
    }
    out
}
fn label(scene: &mut Scene, x: f32, y: f32, width: f32, size: f32, ink: u32, text: &str) {
    if text.is_empty() || width <= 0. {
        return;
    }
    let short = text
        .lines()
        .next()
        .unwrap_or_default()
        .chars()
        .take(80)
        .collect::<String>();
    let w = (text_width(&short) * size / 12.5 + 1.).min(width);
    scene.label(rect(x, y - size * 0.65, w, size * 1.3), size, ink, &short)
}

// 导出时保留原始倍率下的网格、卡片和连线，不携带视口、工具栏、选择态和命中数据。
pub(crate) fn capture(g: &Graph, dark: bool) -> String {
    let graph = g.copy_document();
    let g = &graph;
    let mut s = Scene {
        dark,
        ..Default::default()
    };
    let colors = if dark {
        [0x1a1a1a, 0x454545, 0xf2f2f2, 0xc7c7c7, 0x262626]
    } else {
        [0xf7f7f7, 0xcfcfcf, 0, 0x5a5a5a, 0xececec]
    };
    let inputs = incoming(g);
    for (k, target) in g.pairs() {
        if let (Some(a), Some(b)) = (
            crate::blueprint::stamp_endpoint(g, k),
            crate::blueprint::stamp_endpoint(g, target),
        ) {
            crate::blueprint::draw_line(g, 1., colors[2], &mut s, k, a, b);
        }
    }
    let mut area = s
        .items
        .iter()
        .fold(Rect::default(), |b, i| union(b, i.bounds));
    for note in [true, false] {
        for (&id, a) in &g.cards {
            if (a.definition().id == "SHOW_TEXT") != note {
                continue;
            }
            let b = bounds(a, inputs.contains(&id));
            area = union(area, b);
            crate::blueprint::stamp(&mut s, g, id, b, colors);
            s.nodes.clear();
        }
    }
    let frame = rect(
        area.x - 2. * CELL,
        area.y - 2. * CELL,
        area.w + 4. * CELL,
        area.h + 4. * CELL,
    );
    // 按内容原点绘制，整张图只算一次网格，后端切带时不会在接缝处重新对齐。
    if frame.w * frame.h > i32::MAX as f32 {
        return String::new();
    }
    let mut background = Scene {
        graph: rect(0., 0., frame.w, frame.h),
        dark,
        ..Default::default()
    };
    let (base, stroke) = if dark {
        (0x121212, 0x353535)
    } else {
        (0xfafafa, 0xdbdbdb)
    };
    grid(&mut background, [-frame.x, -frame.y], 1., base, stroke);
    for item in &mut s.items {
        item.bounds.x -= frame.x;
        item.bounds.y -= frame.y;
    }
    background.items.append(&mut s.items);
    encode(&background, background.graph)
}
// 保留负坐标蓝图的左上角留白，密度换算在 Android 侧完成。
fn encode(s: &Scene, area: Rect) -> String {
    let bg = if s.dark { 0x121212 } else { 0xfafafa };
    let items = s
        .items
        .iter()
        .map(|i| {
            let b = i.bounds;
            (
                b.x - area.x,
                b.y - area.y,
                b.w,
                b.h,
                i.radius,
                i.color,
                i.size,
                i.text.as_str(),
            )
        })
        .collect::<Vec<_>>();
    serde_json::to_string(&(area.w, area.h, bg, items)).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;
    const COLORS: Palette = [0xf7f7f7, 0xcfcfcf, 0, 0x5a5a5a, 0xececec];
    fn sample(n: i32) -> Graph {
        let mut g = Graph::default();
        for i in 0..n {
            let mut a = Action::new(false, [(i % 9 - 4) * 32, (i / 9 - 5) * 30]);
            if i >= 9 {
                a.next = Some(i - 9)
            }
            g.cards.insert(i, a);
        }
        g
    }

    #[test]
    fn fit_negative_coordinates_and_focus_center() {
        let view = rect(0., 0., 432., 864.);
        let mut g = sample(99);
        let (mut pan, mut z, mut min) = ([0.; 2], 1., 0.);
        assert!(fit(&g, view, &mut pan, &mut z, &mut min));
        assert!(active(z));
        let [x, y] = base(view);
        let l = bounds(&g.cards[&0], true);
        let r = bounds(&g.cards[&98], false);
        assert!((x + pan[0] + l.x * z * NORMAL - 24.).abs() < 0.01);
        assert!((x + pan[0] + (r.x + r.w) * z * NORMAL - 408.).abs() < 0.01);
        assert!(y + pan[1] + l.y * z * NORMAL >= 80.);
        assert!(y + pan[1] + (r.y + r.h) * z * NORMAL <= 776.);
        assert!(!tap(&mut g, view, &mut pan, &mut z, 20., 20.));
        assert!(tap(&mut g, view, &mut pan, &mut z, 216., 428.));
        assert_eq!(g.selected, [49]);
        assert_eq!(g.front, Some(49));
        assert!((z * NORMAL - 0.65).abs() < 0.0001);
        assert!(!tap(&mut g, view, &mut pan, &mut z, 216., 428.));
    }

    #[test]
    fn very_large_and_empty_fit_are_bounded() {
        let view = rect(0., 0., 432., 864.);
        let (mut pan, mut z, mut min) = ([0.; 2], 1., 0.);
        let mut g = sample(0);
        assert!(!fit(&g, view, &mut pan, &mut z, &mut min));
        g.cards.insert(0, Action::new(false, [0, 0]));
        assert!(fit(&g, view, &mut pan, &mut z, &mut min));
        assert_eq!(z, 1.);
        g.cards.insert(1, Action::new(false, [1_000_000, 0]));
        assert!(fit(&g, view, &mut pan, &mut z, &mut min));
        assert!(z < 0.025 / NORMAL);
        assert_eq!(clamp(0., min), z);
        let mut scene = Scene {
            graph: view,
            ..Default::default()
        };
        grid(&mut scene, pan, z * NORMAL, 0, 0xffffff);
        assert!(scene.items.len() <= 2);
    }

    #[test]
    fn cache_threshold_pan_mutation_and_release() {
        let mut g = sample(80);
        let mut scene = Scene {
            graph: rect(0., 0., 432., 864.),
            ..Default::default()
        };
        let cache = Cache::default();
        assert!(!cache.draw(&g, &mut scene, [216., 428.], 0.1, COLORS));
        g.cards.insert(80, Action::new(false, [0, 0]));
        assert!(cache.draw(&g, &mut scene, [216., 428.], 0.1, COLORS));
        assert!(!scene.items.is_empty());
        assert!(scene.nodes.is_empty());
        let id = cache.0.borrow().as_ref().unwrap().signature;
        scene.items.clear();
        assert!(cache.draw(&g, &mut scene, [9999., 9999.], 0.1, COLORS));
        assert!(scene.items.is_empty());
        assert_eq!(cache.0.borrow().as_ref().unwrap().signature, id);
        g.cards.get_mut(&80).unwrap().note = "更新".into();
        assert!(cache.draw(&g, &mut scene, [216., 428.], 0.1, COLORS));
        assert_ne!(cache.0.borrow().as_ref().unwrap().signature, id);
        assert!(!cache.draw(&g, &mut scene, [216., 428.], 0.2, COLORS));
        assert!(cache.0.borrow().is_none());
    }

    #[test]
    fn capture_ignores_selection_and_camera() {
        let mut g = sample(1);
        let [w, h] = g.cards[&0].size(false);
        let original = capture(&g, false);
        let data: serde_json::Value = serde_json::from_str(&original).unwrap();
        assert_eq!(data[0].as_f64().unwrap(), (w + 48.) as f64);
        assert_eq!(data[3][0][5], 0xdbdbdb);
        assert_eq!(data[1].as_f64().unwrap(), (h + 48.) as f64);
        assert!(data[3]
            .as_array()
            .unwrap()
            .iter()
            .any(|i| i[7] == g.cards[&0].title()));
        g.selected.push(0);
        g.offset = [110., 56.];
        g.moving = true;
        assert_eq!(capture(&g, false), original);
        assert_eq!(g.selected, [0]);
        assert_ne!(capture(&g, true), original);
    }
}
