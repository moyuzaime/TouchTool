//! 新建列表、字典及其下游卡片。类型由同一列的槽、添加模板和容器共同维护。
use super::*;
use std::collections::{BTreeMap, HashMap, HashSet, VecDeque};

pub(super) const KEY: i32 = 26;
pub(super) const VAL: i32 = 27;
const DYNAMIC: &str = "PinObject/OBJECT/DYNAMIC";
fn collection(id: &str) -> bool {
    (id.starts_with("LIST_") && id != "LIST_DIR") || id.starts_with("MAP_")
}
fn label(class: &str) -> &'static str {
    TYPES.iter().find(|v| v.0 == class).map_or(
        match class {
            "PinInteger" => "整数",
            "PinFloat" => "小数",
            "PinLong" => "长整数",
            _ => "对象",
        },
        |v| v.1,
    )
}
fn proto(class: &str) -> Option<&'static Pin> {
    CAT.cards
        .iter()
        .flat_map(|d| &d.pins)
        .find(|p| p.class() == class)
}
// 在类型切换时重建值控件，保留针脚自身的身份、顺序和方向。
fn element(p: &mut Pin, class: &str) {
    let source = proto(class);
    p.kind = source.map_or_else(|| DYNAMIC.into(), |p| p.kind.clone());
    p.color = source.map_or(0x5a5a5a, |p| p.color);
    p.value = match class {
        "PinBoolean" => "false",
        "PinDouble" | "PinFloat" | "PinLong" | "PinInteger" => "0",
        "PinPoint" => "(0,0)",
        "PinArea" => "(0,0,0,0)",
        "PinValueArea" => "0,0",
        _ => "",
    }
    .into();
    p.caption.clear();
    p.icon.clear();
    p.options.clear();
    p.index = 0;
    p.keys.clear();
    p.range_lock = None;
    p.init_temporal();
    if p.out {
        return;
    }
    let w = match class {
        "" | "PinNode" => 0.,
        "PinImage" | "PinTouchPath" => 72.,
        "PinRingtoneString"
        | "PinFileContentString"
        | "PinNodePathString"
        | "PinNodePathTextString" => 92.,
        "PinApplication" | "PinApplications" => 36.,
        "PinDate" | "PinTime" | "PinPeriodic" => 154.,
        _ => p.widget_width(),
    };
    let left = 68. + text_width(&p.title) * 2.;
    let end = left + w * 2.;
    p.frame = vec![0., 0., end + 72. + if p.dynamic { 144. } else { 0. }, 72.];
    p.slot = vec![0., 18., 36., 36.];
    p.label = vec![52., 18., left - 68., 35.];
    p.widget = if w == 0. {
        vec![]
    } else {
        vec![left, 0., w * 2., 72.]
    };
    p.copy = vec![end, 0., 72., 72.];
    if p.dynamic {
        p.remove = vec![end + 72., 0., 72., 72.]
    }
}
fn column(id: &str, p: &Pin) -> usize {
    usize::from(
        id == "MAP_CONTAIN_VALUE"
            || id == "MAP_VALUES" && p.class() == "PinList"
            || matches!(p.title.as_str(), "值" | "之前的值"),
    )
}
fn scalar(def: usize, p: &Pin) -> bool {
    CAT.cards[def].pins.get(p.origin).map_or_else(
        || CAT.cards[def].layout == "CreateListActionCard" && p.dynamic,
        |q| q.class() == "PinObject",
    )
}
impl Pin {
    // 拼接卡片新增的行也要从类型模板生成标题，并同步移动复制、删除及槽位。
    pub(crate) fn refresh_collection_title(&mut self) {
        let map = self.class() == "PinMap";
        if !matches!(self.class(), "PinMap" | "PinList")
            || self.keys.len() < if map { 2 } else { 1 }
        {
            return;
        }
        let title = if map {
            format!("{}-{}", label(&self.keys[0]), label(&self.keys[1]))
        } else {
            format!("{}列表", label(&self.keys[0]))
        };
        let delta = (text_width(&title) - text_width(&self.title)) * 2.;
        if self.label.len() == 4 && self.frame.len() == 4 {
            self.label[2] += delta;
            self.frame[2] += delta;
            if self.out {
                self.slot[0] += delta
            } else {
                if let Some(x) = self.copy.first_mut() {
                    *x += delta
                }
                if let Some(x) = self.remove.first_mut() {
                    *x += delta
                }
            }
        }
        self.title = title;
    }
}
impl Model {
    fn head(&self) -> Option<&Pin> {
        let class = if CAT.cards[self.def].id.starts_with("MAP_") {
            "PinMap"
        } else {
            "PinList"
        };
        self.pins.iter().find(|p| p.class() == class)
    }
    pub(super) fn element_kind(&self, n: usize) -> &str {
        self.head()
            .and_then(|p| p.keys.get(n))
            .map_or("", String::as_str)
    }
    pub(crate) fn collection_width(&self) -> f32 {
        let d = &CAT.cards[self.def];
        if d.layout != "CreateListActionCard" {
            return 0.;
        }
        let mut width = 148.;
        for n in 0..if d.id == "MAP_MAKE" { 2 } else { 1 } {
            width += 8. + text_width(label(self.element_kind(n))) + 4.;
        }
        width
    }
    pub(crate) fn init_fixed_collection(&mut self) {
        let id = CAT.cards[self.def].id.as_str();
        if collection(id) {
            return;
        }
        // 与非泛型卡片构造时传给 PinList/PinMap 的模板一致。
        for p in &mut self.pins {
            match p.class() {
                "PinMap" if id != "PARSE_JSON" => p.keys = vec!["PinString".into(); 2],
                "PinList" => {
                    let ty = match id {
                        "SENSOR_WATCH" => "PinFloat",
                        "STRING_TO_NUMBER" => "PinDouble",
                        "FIND_IMAGE_BATCH" if !p.out => "PinImage",
                        "POINTS_TO_TOUCH" => "PinPoint",
                        "GET_NODE_CHILDREN" | "GET_WINDOWS" | "FIND_NODE" | "IS_NODE_EXIST" => {
                            "PinNode"
                        }
                        _ if p.title.contains("区域") => "PinArea",
                        _ if matches!(
                            p.title.as_str(),
                            "整数列表" | "目标下标" | "置信度" | "相似度列表"
                        ) =>
                        {
                            "PinInteger"
                        }
                        _ => "PinString",
                    };
                    p.keys = vec![ty.into()]
                }
                _ => {}
            }
        }
    }
    fn set_element(&mut self, n: usize, class: &str) {
        let id = CAT.cards[self.def].id.as_str();
        for p in &mut self.pins {
            if p.class() == "PinAdd" {
                let index = if p
                    .add
                    .first()
                    .is_some_and(|v| matches!(v.class(), "PinList" | "PinMap"))
                {
                    0
                } else {
                    n
                };
                if let Some(template) = p.add.get_mut(index) {
                    if matches!(template.class(), "PinList" | "PinMap") {
                        template.keys.resize(
                            if template.class() == "PinList" { 1 } else { 2 },
                            String::new(),
                        );
                        template.keys[n] = class.into()
                    } else {
                        template.dynamic = true;
                        element(template, class)
                    }
                }
            } else if matches!(p.class(), "PinMap" | "PinList") {
                let map = p.class() == "PinMap";
                if !map && column(id, p) != n {
                    continue;
                }
                let slot = if map { n } else { 0 };
                p.keys.resize(if map { 2 } else { 1 }, String::new());
                p.keys[slot] = class.into();
                let default = CAT.cards[self.def]
                    .pins
                    .get(p.origin)
                    .map_or(p.title.as_str(), |v| v.title.as_str());
                if matches!(default, "对象列表" | "对象-对象")
                    || p.origin == usize::MAX && p.dynamic
                {
                    p.refresh_collection_title();
                }
            } else if scalar(self.def, p) && column(id, p) == n {
                element(p, class)
            }
        }
    }
}
impl Card<'_> {
    pub(super) fn collection_buttons(&mut self, m: &Model, y: f32) {
        let mut x = 40.;
        for n in 0..if CAT.cards[m.def].id == "MAP_MAKE" {
            2
        } else {
            1
        } {
            let text = label(m.element_kind(n));
            let width = text_width(text) + 8.;
            let b = self.area(x, y + 4., width, 28.);
            self.outline(
                b,
                14.,
                if self.s.dark { 0x535353 } else { 0xcfcfcf },
                self.bg,
            );
            self.label(b, 12., self.text, text);
            self.hit(KEY + n as i32, self.area(x, y, width, 36.), text, false);
            x += width + 4.;
        }
    }
}
impl Graph {
    // 已定型时改列类型只断开该列和结果，另一列的值与连线保持不变。
    pub(super) fn select_element(&mut self, i: i32, n: usize, class: &str) {
        let mut card = self.cards[&i].clone();
        let model = card.model.as_mut().unwrap();
        let id = CAT.cards[model.def].id.as_str();
        let mut changes = vec![];
        if !model.element_kind(n).is_empty() {
            card.wires.clear();
            for (&source, a) in &self.cards {
                let drop = |k: i32| {
                    let (dest, f) = decode(k);
                    dest == i && model.pin(f).is_some_and(|p| column(id, p) == n)
                };
                if source != i && a.wires.iter().any(|&(_, k)| drop(k)) {
                    let mut c = a.clone();
                    c.wires.retain(|&(_, k)| !drop(k));
                    changes.push((source, Some(c)))
                }
            }
        }
        model.set_element(n, class);
        changes.push((i, Some(card)));
        self.apply(changes)
    }
}
// 每个结点代表卡片的一列。字典的键、值互不污染，取键/取值卡把指定列传给列表。
type Node = (i32, usize);
struct End<'a> {
    node: Option<Node>,
    kind: &'a str,
}
fn end<'a>(a: &'a Action, id: i32, p: &'a Pin, n: usize) -> End<'a> {
    let container = matches!(p.class(), "PinMap" | "PinList");
    let action = &a.definition().id;
    let slot = if p.class() == "PinMap" {
        n
    } else {
        column(action, p)
    };
    let node = (collection(action) && (container || scalar(a.model.as_ref().unwrap().def, p)))
        .then_some((id, slot));
    let kind = if container {
        p.keys.get(n).map_or("", String::as_str)
    } else {
        p.class()
    };
    End { node, kind }
}
impl Graph {
    // 首个有效输入决定整列类型，沿列表和字典连线传播。只在改线或切换类型时扫描。
    pub(crate) fn collection_changes(
        &self,
        old: &[(i32, Option<Action>)],
    ) -> Vec<(i32, Option<Action>)> {
        if !old.iter().any(|(i, before)| {
            let now = self.cards.get(i);
            let before = before.as_ref();
            let edges = |a: Option<&Action>| a.is_some_and(|v| !v.wires.is_empty());
            if !edges(now) && !edges(before) {
                return false;
            }
            now.zip(before).is_none_or(|(a, b)| {
                a.wires != b.wires || collection(&a.definition().id) && a.model != b.model
            })
        }) {
            return vec![];
        }
        let mut links: HashMap<Node, Vec<Node>> = HashMap::new();
        let mut known = HashMap::new();
        let mut connected = HashSet::new();
        for (&i, a) in &self.cards {
            for &(f, target) in &a.wires {
                let (j, t) = decode(target);
                let Some(b) = self.cards.get(&j) else {
                    continue;
                };
                if !collection(&a.definition().id) && !collection(&b.definition().id) {
                    continue;
                }
                let (Some(src), Some(dst)) = (a.port(f), b.port(t)) else {
                    continue;
                };
                if src.vertical {
                    continue;
                }
                for n in 0..if src.class() == "PinMap" { 2 } else { 1 } {
                    let left = end(a, i, src, n);
                    let right = end(b, j, dst, n);
                    for (here, there) in [(&left, &right), (&right, &left)] {
                        let Some(node) = here.node else { continue };
                        connected.insert(node);
                        if let Some(other) = there.node {
                            links.entry(node).or_default().push(other);
                        } else if !matches!(there.kind, "" | "PinObject") {
                            known.entry(node).or_insert(there.kind);
                        }
                    }
                }
            }
        }
        let mut columns = Vec::new();
        for (&i, a) in &self.cards {
            let id = &a.definition().id;
            if !collection(id) {
                continue;
            }
            let Some(m) = &a.model else { continue };
            for n in 0..if id.starts_with("MAP_") { 2 } else { 1 } {
                let node = (i, n);
                let class = m.element_kind(n);
                columns.push((node, class));
                if !class.is_empty()
                    && (a.definition().layout == "CreateListActionCard"
                        || connected.contains(&node))
                {
                    known.entry(node).or_insert(class);
                }
            }
        }
        let mut queue: VecDeque<_> = columns
            .iter()
            .filter(|(node, _)| known.contains_key(node))
            .map(|e| e.0)
            .collect();
        while let Some(node) = queue.pop_front() {
            let class = known[&node];
            for &other in links.get(&node).into_iter().flatten() {
                if let std::collections::hash_map::Entry::Vacant(v) = known.entry(other) {
                    v.insert(class);
                    queue.push_back(other)
                }
            }
        }
        let mut changes = BTreeMap::new();
        for ((i, n), before) in columns {
            let class = known.get(&(i, n)).copied().unwrap_or("");
            if class != before {
                let card = changes.entry(i).or_insert_with(|| self.cards[&i].clone());
                card.model.as_mut().unwrap().set_element(n, class)
            }
        }
        changes.into_iter().map(|(i, c)| (i, Some(c))).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn graph(ids: &[&str]) -> Graph {
        let mut g = Graph::default();
        for id in ids {
            g.add(Action::from_def(index(id)))
        }
        g
    }
    fn k(i: i32, p: i32) -> i32 {
        key(i, field(p, SLOT))
    }
    fn m(g: &Graph, i: i32) -> &Model {
        g.cards[&i].model.as_ref().unwrap()
    }
    #[test]
    fn list_type_menu_and_new_rows() {
        for (n, &(class, _)) in TYPES.iter().enumerate() {
            let mut g = graph(&["LIST_MAKE"]);
            assert_eq!(g.special_dialog(key(0, KEY)), Some(1));
            assert_eq!(g.special_dialog(4000 + n as i32), Some(1));
            let mut model = m(&g, 0).clone();
            model.insert(field(1, SLOT));
            assert_eq!(model.pins[0].class(), class);
            assert_eq!(model.pins[1].class(), class);
            assert_eq!(model.pins[0].widget, model.pins[1].widget);
            assert!(!model.pins[1].remove.is_empty());
            assert_eq!(model.element_kind(0), class);
            g.history(false);
            assert_eq!(m(&g, 0).element_kind(0), "")
        }
    }
    #[test]
    fn map_columns_and_list_chain() {
        let mut g = graph(&["MAP_MAKE", "MAP_VALUES", "MAP_KEYS", "LIST_GET", "LIST_GET"]);
        g.select_element(0, 0, "PinString");
        g.select_element(0, 1, "PinBoolean");
        g.connect(k(0, 3), k(1, 0));
        g.connect(k(0, 3), k(2, 0));
        g.connect(k(1, 1), k(3, 0));
        g.connect(k(2, 1), k(4, 0));
        assert_eq!(m(&g, 3).pins[2].class(), "PinBoolean");
        assert_eq!(m(&g, 4).pins[2].class(), "PinString");
        g.disconnect(k(4, 0));
        assert_eq!(m(&g, 4).pins[2].class(), "PinObject");
        g.history(false);
        assert_eq!(m(&g, 4).pins[2].class(), "PinString");
        let mut model = m(&g, 0).clone();
        model.insert(field(2, SLOT));
        assert_eq!(model.pins[2].class(), "PinString");
        assert_eq!(model.pins[3].class(), "PinBoolean");
        assert_eq!(model.pins[2].bundle, model.pins[3].bundle)
    }
    #[test]
    fn input_type_propagates_and_undo_restores_every_card() {
        let mut g = graph(&["STRING_APPEND", "LIST_MAKE", "LIST_GET"]);
        g.connect(k(1, 2), k(2, 0));
        g.connect(k(0, 2), k(1, 0));
        assert_eq!(m(&g, 2).pins[2].class(), "PinString");
        g.history(false);
        assert_eq!(m(&g, 1).pins[0].class(), "PinObject");
        assert_eq!(m(&g, 2).pins[2].class(), "PinObject");
        g.history(true);
        assert_eq!(m(&g, 2).pins[2].class(), "PinString");
        g.select_element(1, 0, "PinBoolean");
        assert!(!g.linked(k(1, 0)));
        assert!(!g.linked(k(1, 2)));
        assert_eq!(m(&g, 2).pins[2].class(), "PinObject")
    }
    #[test]
    fn append_inherits_both_columns_after_all_inputs_are_removed() {
        let mut g = graph(&["MAP_MAKE", "MAP_APPEND"]);
        g.select_element(0, 0, "PinString");
        g.select_element(0, 1, "PinBoolean");
        g.connect(k(0, 3), k(1, 2));
        let mut model = m(&g, 1).clone();
        model.remove(field(2, MINUS));
        model.remove(field(3, MINUS));
        model.insert(field(4, PLUS));
        let new = model.pins.iter().find(|p| p.origin == usize::MAX).unwrap();
        assert_eq!(new.keys, ["PinString", "PinBoolean"]);
        assert_eq!(new.title, "文本-条件");
        assert!(!new.slot.is_empty());
        assert!(!new.remove.is_empty());
    }
    #[test]
    fn choice_menu_follows_button_and_scrolls_to_last_item() {
        let mut g = graph(&["MAP_MAKE"]);
        g.select_element(0, 1, "PinApplications");
        for (w, h) in [(412., 850.), (850., 412.)] {
            g.special_dialog(key(0, VAL));
            let mut scene = Scene {
                graph: rect(0., 0., w, h),
                ..Default::default()
            };
            let anchor = rect(60., h - 100., 60., 36.);
            g.draw_special_dialog(&mut scene, anchor, [0; 5]);
            assert_eq!(scene.nodes[0].id, 4000);
            assert!(scene
                .nodes
                .iter()
                .all(|n| n.bounds.y + n.bounds.h <= anchor.y));
            assert!(g.scroll_types(&scene, 9999.));
            scene.nodes.clear();
            g.draw_special_dialog(&mut scene, anchor, [0; 5]);
            assert_eq!(scene.nodes.last().unwrap().id, 4019);
            assert!(scene.nodes.last().unwrap().selected);
            g.popup = 0;
        }
    }
}
