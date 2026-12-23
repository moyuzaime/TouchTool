//! 固定 test 分支的关键交互，使用真实的 Rust 命中、布局和历史记录。
use super::*;
fn open() -> (Runtime, u64) {
    let mut r = Runtime::default();
    let id = r.attach(ABI, 0, 0);
    layout(&mut r, id);
    r.activate(id, 2000);
    layout(&mut r, id);
    (r, id)
}
fn layout(r: &mut Runtime, id: u64) -> &Scene {
    r.layout(id, 412., 850., 1., false, 0).unwrap()
}
fn tap(r: &mut Runtime, id: u64, k: i32) {
    let b = layout(r, id)
        .nodes
        .iter()
        .find(|n| n.id == k)
        .expect("控件可见")
        .bounds;
    let (x, y) = (b.x + b.w / 2., b.y + b.h / 2.);
    assert_eq!(r.windows[&id].scene.hit(x, y), k);
    r.pointer(id, 0, x, y, 0.);
    r.pointer(id, 1, x, y, 0.);
}
#[test]
fn eye_cycle_and_dependent_rows() {
    let (mut r, id) = open();
    for level in [0, 1, 2] {
        tap(&mut r, id, key(0, EYE));
        assert_eq!(r.demo.graph.cards[&0].level, level);
        let s = layout(&mut r, id);
        assert!(s.nodes.iter().any(|n| n.id == key(0, OUTPUT)));
        assert_eq!(s.nodes.iter().any(|n| n.id == key(0, DISPLAY)), level == 2);
    }
    for level in [0, 2] {
        tap(&mut r, id, key(1, EYE));
        assert_eq!(r.demo.graph.cards[&1].level, level)
    }
    tap(&mut r, id, key(0, DISPLAY));
    tap(&mut r, id, 61);
    let s = layout(&mut r, id);
    assert!(s.nodes.iter().any(|n| n.id == key(0, FIXED)));
    assert!(!s.nodes.iter().any(|n| n.id == key(0, EXPAND)));
}
#[test]
fn copy_delete_and_restore() {
    let mut g = Graph::sample();
    g.click(key(0, LOCK));
    g.click(key(0, COPY));
    let copy = &g.cards[&2];
    assert_eq!(copy.pos, [1, 1]);
    assert!(!copy.locked);
    assert_eq!(copy.next, None);
    assert_eq!(g.click(key(1, DELETE)), 17);
    g.confirm
        .insert(1, Instant::now() - std::time::Duration::from_millis(1501));
    assert_eq!(g.click(key(1, DELETE)), 17);
    g.click(key(1, DELETE));
    assert_eq!(g.cards[&0].next, None);
    assert!(!g.cards.contains_key(&1));
    g.history(false);
    assert_eq!(g.cards[&0].next, Some(1));
    assert!(g.cards.contains_key(&1));
    g.history(true);
    assert!(!g.cards.contains_key(&1));
}
#[test]
fn drag_threshold_grid_lock_and_cancel() {
    let (mut r, id) = open();
    let drag = |r: &mut Runtime, last| {
        for (action, x) in [(0, 111.), (2, 121.), (2, 140.), (last, 140.)] {
            r.pointer(id, action, x, 76., 0.);
        }
    };
    drag(&mut r, 3);
    assert_eq!(r.demo.graph.cards[&0].pos, [0, 0]);
    assert!(!r.demo.graph.available(false));
    drag(&mut r, 1);
    assert_eq!(r.demo.graph.cards[&0].pos, [2, 0]);
    assert_eq!(r.pan, [0., 0.]);
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards[&0].pos, [0, 0]);
    tap(&mut r, id, key(0, LOCK));
    layout(&mut r, id);
    drag(&mut r, 1);
    assert_eq!(r.demo.graph.cards[&0].pos, [0, 0]);
    assert!(r.pan[0] > 0.);
}
#[test]
fn marquee_copy_and_history() {
    let (mut r, id) = open();
    r.pointer(id, 0, 60., 60., 0.);
    assert_eq!(r.pointer(id, 80, 0., 0., 0.), 18);
    r.pointer(id, 2, 225., 540., 0.);
    r.pointer(id, 1, 225., 540., 0.);
    assert_eq!(r.demo.graph.selected, [0, 1]);
    tap(&mut r, id, 71);
    assert_eq!(r.demo.graph.selected, [2, 3]);
    assert_eq!(r.demo.graph.cards[&2].next, Some(3));
    tap(&mut r, id, 72);
    tap(&mut r, id, 72);
    assert_eq!(r.demo.graph.cards.len(), 2);
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards[&2].next, Some(3));
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards.len(), 2);
}
#[test]
fn edge_and_scale() {
    assert_eq!(edge(0., 412.), 10.);
    assert_eq!(edge(412., 412.), -10.);
    assert_eq!(edge(48., 412.), 0.);
    let (mut r, id) = open();
    for (action, x) in [(0, 111.), (2, 122.), (2, 411.)] {
        r.pointer(id, action, x, 76., 0.);
    }
    assert_eq!(r.pointer(id, 81, 0., 0., 0.), 1);
    assert!(r.pan[0] < 0.);
    let b = r.demo.graph.bounds(0, [89. + r.pan[0], 62.], 0.75);
    assert!((b.x - 378.).abs() < 0.01);
    r.pointer(id, 5, 200., 100., 80.);
    assert_eq!(r.demo.graph.offset, [0.; 2]);
    assert_eq!(r.demo.graph.cards[&0].pos[0], 33);
}
#[test]
fn execution_link_retarget_and_clear() {
    let mut g = Graph::sample();
    g.click(key(1, COPY));
    g.click(key(0, COPY));
    g.connect(key(3, OUTPUT), key(1, INPUT));
    g.move_endpoint(key(1, INPUT), key(2, INPUT));
    for i in [0, 3] {
        assert_eq!(g.cards[&i].next, Some(2))
    }
    g.pin(key(2, INPUT));
    g.pin(key(2, INPUT));
    for i in [0, 3] {
        assert_eq!(g.cards[&i].next, None)
    }
    g.history(false);
    g.history(false);
    assert_eq!(g.cards[&3].next, Some(1));
    g.connect(key(0, OUTPUT), key(1, OUTPUT));
    assert_eq!(g.cards[&0].next, Some(1));
}
#[test]
fn edit_undo_and_isolation() {
    let (mut r, id) = open();
    tap(&mut r, id, key(1, CONTENT));
    r.edit("内容".into(), 2, 2, -1, -1);
    tap(&mut r, id, 56);
    assert_eq!(r.demo.graph.cards[&1].content, "内容");
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards[&1].content, "运行成功");
    tap(&mut r, id, 24);
    tap(&mut r, id, 27);
    r.edit("新任务".into(), 3, 3, -1, -1);
    tap(&mut r, id, 29);
    tap(&mut r, id, 2001);
    assert!(r.demo.graph.cards.is_empty());
    tap(&mut r, id, 45);
    tap(&mut r, id, 53);
    assert_eq!(r.demo.graph.cards.len(), 1);
    tap(&mut r, id, 24);
    tap(&mut r, id, 25);
    tap(&mut r, id, 2000);
    assert_eq!(r.demo.graph.cards.len(), 2);
    assert!(!r.demo.graph.available(false));
}
#[test]
fn history_limit() {
    let mut g = Graph::sample();
    for _ in 0..55 {
        g.click(key(0, LOCK));
    }
    for _ in 0..50 {
        assert!(g.available(false));
        g.history(false)
    }
    assert!(!g.available(false));
    assert!(g.available(true));
    g.click(key(0, LOCK));
    assert!(!g.available(true))
}

#[test]
fn pin_clipboard_and_menu() {
    let (mut r, id) = open();
    tap(&mut r, id, key(0, CLIP + ENABLE));
    tap(&mut r, id, key(0, CLIP + INTERRUPT));
    assert!(r.demo.clip.is_none());
    assert_eq!(r.demo.graph.cards[&0].values[INTERRUPT as usize], 1);
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards[&0].values[INTERRUPT as usize], 0);
    tap(&mut r, id, key(0, RESTART));
    tap(&mut r, id, 62);
    tap(&mut r, id, key(0, CLIP + RESTART));
    tap(&mut r, id, key(1, CLIP + LENGTH));
    assert_eq!(r.demo.graph.cards[&1].options(LENGTH)[2], "并行执行");
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards[&1].options(LENGTH), &["短", "长"]);
}
#[test]
fn single_follow_double_disconnect() {
    let (mut r, id) = open();
    tap(&mut r, id, key(0, OUTPUT));
    r.pointer(id, 82, 0., 0., 0.);
    assert_eq!(r.demo.graph.selected, [1]);
    tap(&mut r, id, 73);
    assert_eq!(r.pan, [0., 0.]);
    tap(&mut r, id, key(0, OUTPUT));
    tap(&mut r, id, key(0, OUTPUT));
    assert_eq!(r.demo.graph.cards[&0].next, None);
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards[&0].next, Some(1));
}

// 逐个对照导出的动作声明、尺寸、针脚顺序和两个配色下的命中区域。
#[test]
fn registered_layouts() {
    use std::collections::BTreeSet;
    let mut ids = BTreeSet::new();
    let (mut r, id) = open();
    for (idx, d) in CAT.cards.iter().enumerate() {
        assert!(ids.insert(&d.id));
        let m = Model::new(idx);
        let l = m.layout(2, 0., &[]);
        assert_eq!([l.w, l.h], [d.width / 2., d.height / 2.], "{}", d.id);
        for (n, p) in m.pins.iter().enumerate() {
            let row = l.rows.iter().find(|(i, _)| *i == n);
            assert_eq!(row.is_some(), !p.frame.is_empty(), "{} {}", d.id, p.title);
            if let Some((_, b)) = row {
                assert_eq!([b.x, b.y], [p.frame[0] / 2., p.frame[1] / 2.]);
                assert!(
                    b.x + b.w <= l.w + 1. && b.y + b.h <= l.h + 1.,
                    "{} {}",
                    d.id,
                    p.title
                )
            }
        }
        r.demo.graph = Graph::default();
        r.demo.graph.add(Action::from_def(idx));
        for (width, height, night) in [(412., 850., false), (850., 412., true)] {
            let s = r.layout(id, width, height, 1., night, 0).unwrap();
            assert!(
                s.nodes
                    .iter()
                    .any(|v| v.id == key(0, BODY) && v.title == d.title),
                "{}",
                d.id
            );
            let mut unique = BTreeSet::new();
            for node in &s.nodes {
                assert!(unique.insert(node.id), "{} {}", d.id, node.id)
            }
            for item in &s.items {
                assert!(
                    item.bounds.w > 0. && item.bounds.h > 0.,
                    "{} {:?}",
                    d.id,
                    item.text
                )
            }
        }
    }
    assert_eq!(ids.len(), 242);
    assert_eq!(CAT.groups.len(), 28);
    let groups = r.demo.graph.groups("");
    assert_eq!(groups.len(), 28);
    let presets: BTreeSet<_> = groups.iter().flat_map(|g| &g.2).collect();
    assert_eq!(presets.len(), 238);
    assert_eq!(CAT.cards.iter().map(|d| d.pins.len()).sum::<usize>(), 1407);
}
#[test]
fn all_presets_search_and_insert() {
    let (mut r, id) = open();
    for def in CAT.groups.iter().flat_map(|g| &g.items) {
        let idx = index(def);
        let d = &CAT.cards[idx];
        r.demo.graph = Graph::default();
        tap(&mut r, id, 45);
        tap(&mut r, id, 75);
        r.edit(d.title.clone(), 0, 0, -1, -1);
        let k = picker::pick_id(idx);
        let s = layout(&mut r, id);
        assert!(s.nodes.iter().any(|n| n.id == k), "{} {}", d.id, d.title);
        r.activate(id, k);
        assert_eq!(r.demo.graph.cards[&0].definition().id, d.id);
        tap(&mut r, id, 46);
        assert!(r.demo.graph.cards.is_empty());
    }
    for term in ["数值相加", "szxj", "shuzhixiangjia"] {
        assert!(r.demo.graph.groups(term)[0]
            .2
            .contains(&index("NUMBER_ADD")))
    }
}
#[test]
fn add_remove_reorder_all_templates() {
    let mut count = 0;
    for (idx, d) in CAT.cards.iter().enumerate() {
        for (j, template) in d.pins.iter().enumerate().filter(|(_, p)| !p.add.is_empty()) {
            let mut g = Graph::default();
            g.add(Action::from_def(idx));
            let k = key(0, field(j as i32, PLUS));
            g.edit_pin(k);
            g.edit_pin(k);
            let m = g.cards[&0].model.as_ref().unwrap();
            let n = template.add.len();
            assert_eq!(m.pins.len(), d.pins.len() + n * 2);
            let first = field(m.pins[j].uid, DRAG);
            let second = field(m.pins[j + n].uid, DRAG);
            let old = m.clone();
            g.update(0, |a| a.model.as_mut().unwrap().reorder(first, second));
            let m = g.cards[&0].model.as_ref().unwrap();
            assert_eq!(m.pins[j..j + n], old.pins[j + n..j + 2 * n], "{}", d.id);
            g.history(false);
            assert_eq!(g.cards[&0].model.as_ref().unwrap(), &old);
            g.edit_pin(key(0, field(uid(first), MINUS)));
            assert_eq!(
                g.cards[&0].model.as_ref().unwrap().pins.len(),
                d.pins.len() + n
            );
            g.history(false);
            assert_eq!(g.cards[&0].model.as_ref().unwrap(), &old);
            count += 1
        }
    }
    assert_eq!(count, 14)
}
#[test]
fn cross_card_data_edges_and_history() {
    let mut g = Graph::default();
    for name in ["NUMBER_ADD", "NUMBER_MUL", "NUMBER_ADD", "IF_LOGIC"] {
        g.add(Action::from_def(index(name)))
    }
    let slot = |i, j| key(i, field(j, SLOT));
    g.connect(slot(0, 2), slot(1, 0));
    g.connect(slot(0, 2), slot(1, 1));
    assert_eq!(g.pairs().len(), 2);
    g.connect(slot(2, 2), slot(1, 1));
    assert_eq!(g.opposite(slot(1, 1)), [slot(2, 2)]);
    g.connect(slot(0, 2), slot(3, 0));
    assert_eq!(g.pairs().len(), 2);
    g.edit_pin(key(1, field(3, PLUS)));
    g.connect(slot(0, 2), slot(1, 4));
    assert_eq!(g.pairs().len(), 3);
    g.edit_pin(key(1, field(4, MINUS)));
    assert_eq!(g.pairs().len(), 2);
    g.history(false);
    assert_eq!(g.pairs().len(), 3);
    g.click(key(1, DELETE));
    g.click(key(1, DELETE));
    assert!(g.pairs().is_empty());
    g.history(false);
    assert_eq!(g.pairs().len(), 3);
    g.selected = vec![0, 1];
    g.batch(71);
    assert_eq!(g.opposite(slot(4, 2)).len(), 2);
}
#[test]
fn pin_filter_and_modes() {
    let mut m = Model::new(index("GET_NODE_INFO"));
    m.pins[1].change(0);
    let visible = m.layout(1, 0., &[]);
    assert!(visible.rows.len() > 2);
    for (i, _) in visible.rows {
        if m.pins[i].out {
            assert_eq!(m.pins[i].class(), "PinString")
        }
    }
    let mut g = Graph::sample();
    g.source = Some(key(0, OUTPUT));
    let all = g.groups("");
    assert!(all
        .iter()
        .all(|(_, _, list)| !list.contains(&index("NUMBER_ADD"))));
    assert!(all
        .iter()
        .any(|(_, _, list)| list.contains(&index("DELAY"))));
    g.add(Action::from_def(index("DELAY")));
    assert_eq!(g.opposite(key(0, OUTPUT)), [key(2, field(0, SLOT))]);
}

// 用真实触摸事件检查半行阈值、取消手势、整行命中和撤销后对象顺序。
#[test]
fn reorder_with_pointer() {
    let (mut r, id) = open();
    r.demo.graph = Graph::default();
    let g = &mut r.demo.graph;
    g.add(Action::from_def(index("NUMBER_ADD")));
    let plus = key(0, field(3, PLUS));
    g.edit_pin(plus);
    g.edit_pin(plus);
    let old = g.cards[&0].model.clone().unwrap();
    let (a, b) = (old.pins[3].uid, old.pins[4].uid);
    let row = |r: &mut Runtime, u| {
        layout(r, id)
            .nodes
            .iter()
            .find(|n| n.id == key(0, field(u, DRAG)))
            .unwrap()
            .bounds
    };
    let first = row(&mut r, a);
    let second = row(&mut r, b);
    let (x, y) = (first.x + first.w * 0.35, first.y + first.h / 2.);
    for end in [3, 1] {
        layout(&mut r, id);
        r.pointer(id, 0, x, y, 0.);
        assert_eq!(r.pointer(id, 80, x, y, 0.), 18);
        for (step, want) in [(0.45, a), (0.6, b), (0.1, a), (1., b)] {
            r.pointer(id, 2, x, y + step * (second.y - first.y), 0.);
            let target = r.demo.graph.drag_pin.unwrap().1;
            assert_eq!(
                uid(decode(target).1),
                want,
                "{step} {:?} {:?}",
                (first.y, second.y, first.h, r.zoom),
                r.demo.graph.drag_pin
            );
            layout(&mut r, id);
        }
        r.pointer(id, end, x, y + second.y - first.y, 0.);
        assert!(r.demo.graph.drag_pin.is_none());
        assert_eq!(
            r.demo.graph.cards[&0].model.as_ref().unwrap().pins[3].uid,
            if end == 3 { a } else { b }
        );
    }
    tap(&mut r, id, 46);
    assert_eq!(r.demo.graph.cards[&0].model.as_ref().unwrap(), &old);
}

#[test]
fn realtime_bypass_is_one_command() {
    for name in [
        "GET_IMAGE",
        "GET_ALL_RUNNING_TASK",
        "GET_OCR_TEXT",
        "GET_OR_SET_VARIABLE",
    ] {
        let mut g = Graph::default();
        for id in ["MANUAL_START", name, "SEND_TOAST"] {
            g.add(Action::from_def(index(id)))
        }
        let mode = key(1, field(2, VALUE));
        if g.cards[&1].model.as_ref().unwrap().pins[2].value == "true" {
            g.edit_pin(mode);
        }
        g.connect(key(0, OUTPUT), key(1, field(0, SLOT)));
        g.connect(key(1, field(1, SLOT)), key(2, INPUT));
        let old = g.pairs();
        assert_eq!(old.len(), 2, "{name}");
        g.edit_pin(mode);
        assert_eq!(g.pairs(), [(key(0, OUTPUT), key(2, INPUT))]);
        g.history(false);
        assert_eq!(g.pairs(), old);
        g.history(true);
        assert_eq!(g.cards[&0].next, Some(2));
    }
}

#[test]
fn move_to_blank_selects_same_side_and_records_two_steps() {
    let mut g = Graph::sample();
    let scene = Scene {
        graph: scene::rect(0., 0., 420., 800.),
        ..Default::default()
    };
    g.moving = true;
    g.wire = Some((key(1, INPUT), [0., 0.]));
    g.drop_wire(&scene, 100., 200., [0.; 2], 1.);
    assert_eq!(g.source, Some(key(0, OUTPUT)));
    assert_eq!(g.cards[&0].next, Some(1));
    assert!(g.choose(picker::pick_id(index("DELAY")), &scene, [0.; 2], 1.));
    assert_eq!(g.opposite(key(0, OUTPUT)), [key(2, field(0, SLOT))]);
    g.history(false);
    assert_eq!(g.cards[&0].next, Some(1));
    assert_eq!(g.cards.len(), 3);
    g.history(false);
    assert_eq!(g.cards.len(), 2);
}

#[test]
fn conditions_cancel_and_reference_reselection() {
    let (mut r, id) = open();
    r.demo.graph = Graph::default();
    r.demo.graph.add(Action::from_def(index("FIND_NODE")));
    let k = key(0, field(30, VALUE));
    assert_eq!(r.begin_field(k), 1);
    r.filter_action(91);
    assert_eq!(r.filter_action(1001), 14);
    r.edit("x.*".into(), 0, 0, -1, -1);
    r.filter_action(91);
    r.filter_action(1003);
    r.filter_action(605);
    r.filter_action(56);
    let value = |r: &Runtime| {
        r.demo.graph.cards[&0].model.as_ref().unwrap().pins[30]
            .value
            .clone()
    };
    let before = value(&r);
    assert_eq!(before, r#"[[0,"x.*"],[5,""]]"#);
    r.begin_field(k);
    r.filter_action(1002);
    r.back();
    assert_eq!(value(&r), before);
    r.demo.graph.history(false);
    assert_eq!(value(&r), "");
    r.demo.graph = Graph::default();
    r.demo.graph.add(Action::from_def(index("SWITCH_TASK")));
    let hit = key(0, field(2, VALUE));
    layout(&mut r, id);
    assert_eq!(r.activate(id, hit), 1);
    assert_eq!(r.demo.graph.picker.tab, 1);
    let s = layout(&mut r, id);
    assert!(!s.nodes.iter().any(|n| matches!(n.id, 80 | 82)));
    r.activate(id, 501);
    layout(&mut r, id);
    assert_eq!(r.activate(id, 2000), 16);
    assert_eq!(r.demo.graph.cards.len(), 1);
    assert!(r.demo.graph.cards[&0].model.as_ref().unwrap().pins[2]
        .object_id
        .is_some());
}
#[test]
fn inline_formula_and_expression_wire_undo() {
    let mut g = Graph::default();
    for name in ["MATH_EXPRESSION", "NUMBER_ADD", "PARSE_JSON"] {
        g.add(Action::from_def(index(name)))
    }
    let expr = key(0, field(0, VALUE));
    g.popup = expr;
    g.write_string("a+b+a+sin(x)+xx+2h");
    let ids = |g: &Graph| {
        g.cards[&0].model.as_ref().unwrap().pins[2..]
            .iter()
            .map(|p| (p.title.clone(), p.uid))
            .collect::<Vec<_>>()
    };
    assert_eq!(
        ids(&g),
        vec![("a".into(), 2), ("b".into(), 3), ("x".into(), 4)]
    );
    g.connect(key(1, field(2, SLOT)), key(0, field(3, SLOT)));
    assert_eq!(g.pairs().len(), 1);
    g.write_string("x+a");
    assert!(g.pairs().is_empty());
    g.history(false);
    assert_eq!(g.pairs().len(), 1);
    assert_eq!(ids(&g).len(), 3);
}
#[test]
fn multi_search_descriptions_patterns_and_invalid_input() {
    let opts = |id: &str| {
        CAT.cards[index(id)]
            .pins
            .iter()
            .find(|p| !p.descriptions.is_empty())
            .unwrap()
    };
    assert_eq!(opts("OPEN_APP").matching_options("^新建任务栈"), [0]);
    assert_eq!(
        opts("OPEN_APP").matching_options("FLAG_ACTIVITY_(NEW_TASK|NO_HISTORY)"),
        [0, 1]
    );
    assert_eq!(opts("FIND_IMAGE").matching_options("模板原尺寸"), [2]);
    assert_eq!(opts("FIND_IMAGE").matching_options("^150$"), [4]);
    assert_eq!(opts("OPEN_APP").matching_options("(").len(), 19);
    assert!(!opts("SEND_BROADCAST").matching_options("浏览").is_empty());
}

#[test]
fn filtered_multi_select_retains_original_index() {
    let (mut r, id) = open();
    r.demo.graph = Graph::default();
    r.demo.graph.add(Action::from_def(index("GET_NODE_INFO")));
    let p = key(0, field(1, VALUE));
    layout(&mut r, id);
    r.activate(id, p);
    r.edit("身份".into(), 2, 2, -1, -1);
    let s = layout(&mut r, id);
    assert!(s.nodes.iter().any(|n| n.id == 601));
    assert!(!s.nodes.iter().any(|n| n.id == 600));
    r.activate(id, 601);
    assert_eq!(r.demo.graph.popup, p);
    layout(&mut r, id);
    r.activate(id, 94);
    assert_eq!(
        r.demo.graph.cards[&0].model.as_ref().unwrap().pins[1].value,
        ""
    );
    r.back();
    r.demo.graph.history(false);
    assert_eq!(
        r.demo.graph.cards[&0].model.as_ref().unwrap().pins[1].value,
        "控件身份"
    );
}
