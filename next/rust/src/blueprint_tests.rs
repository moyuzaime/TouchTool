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
