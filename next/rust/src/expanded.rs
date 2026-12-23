//! 长按原有文本值显示“全屏编辑”，公式的说明和函数顺序与 test 资源一致。
use crate::{
    catalog::*,
    graph::*,
    scene::{rect, Rect, Scene},
    Runtime, EDIT,
};
use std::cell::Cell;
use unicode_segmentation::UnicodeSegmentation;

const EXPAND_TEXT: i32 = 9099;
const FUNCTION: i32 = 9100;
const HEADER: &str = "常用函数（点一下就能插入）";
const HELP:&str="变量要用英文字母或下划线开头，后面可以跟字母、数字、下划线，长短不限，大写和小写算不同变量。加、减、乘、除分别用 +、-、*、/，乘方用 ^，取余用 %。换行会直接接在一起、不留空格，留意别把两行的名字连成一个变量。公式也可以由文本拼接等针脚连入：这时请把数值直接拼进公式里（例如 3*sqrt(4)+2），不要留下字母变量名；连入公式时不会生成变量针脚，运行时没地方给它们赋值，公式会算不出来。";
const FUNCTIONS: [(&str, &str); 19] = [
    ("abs", "取绝对值"),
    ("acos", "求反余弦"),
    ("asin", "求反正弦"),
    ("atan", "求反正切"),
    ("cbrt", "求立方根"),
    ("ceil", "向上取整"),
    ("cos", "求余弦"),
    ("cosh", "求双曲余弦"),
    ("exp", "求指数（e 的 x 次方）"),
    ("floor", "向下取整"),
    ("log", "求自然对数（底 e）"),
    ("log2", "求以 2 为底的对数"),
    ("log10", "求以 10 为底的对数"),
    ("sin", "求正弦"),
    ("sinh", "求双曲正弦"),
    ("sqrt", "求平方根"),
    ("tan", "求正切"),
    ("tanh", "求双曲正切"),
    ("signum", "求符号（负 -1、零 0、正 1）"),
];

pub(crate) struct Dialog {
    menu: bool,
    from_inline: bool,
    formula: bool,
    single: bool,
    anchor: Rect,
    selection: [usize; 2],
    offset: f32,
    limit: Cell<f32>,
}
impl Runtime {
    // 仅 PinWidgetString 中可直接输入的文本区域拥有操作菜单，选择按钮和拖动行不参与。
    pub(crate) fn open_expanded(&mut self, hit: i32) -> i32 {
        let g = &self.demo.graph;
        if g.expanded.is_some() || g.popup != 0 && hit != EDIT {
            return 0;
        }
        let target = if hit == EDIT { g.popup } else { hit };
        if target < BASE {
            return 0;
        }
        let (i, f) = decode(target);
        let Some(a) = g.cards.get(&i).filter(|a| !a.locked) else {
            return 0;
        };
        let (formula, single, value) = if f == CONTENT && a.model.is_none() && !a.manual {
            (false, false, a.content.clone())
        } else {
            if f < FIELD || f % 8 != if f >= 65536 { 5 } else { VALUE } {
                return 0;
            }
            let Some(pin) = a.model.as_ref().and_then(|m| m.pin(f)) else {
                return 0;
            };
            if pin.out
                || pin.dynamic && pin.title == "针脚名"
                || g.linked(key(i, field(pin.uid, SLOT)))
            {
                return 0;
            }
            let script = a.definition().id == "SCRIPT" && pin.origin == 2;
            let allowed = if f >= 65536 {
                script
                    || matches!(
                        pin.class(),
                        "PinNodePathTextString" | "PinFileContentString"
                    )
            } else {
                !script
                    && matches!(
                        pin.class(),
                        "PinString" | "PinSingleLineString" | "PinAutoPinString"
                    )
            };
            if !allowed {
                return 0;
            }
            (
                pin.class() == "PinAutoPinString",
                pin.class() == "PinSingleLineString",
                pin.value.clone(),
            )
        };
        let anchor = self
            .windows
            .values()
            .filter(|w| w.role == 0)
            .flat_map(|w| &w.scene.nodes)
            .find(|n| n.id == hit)
            .map(|n| n.bounds)
            .unwrap_or_default();
        if hit != EDIT {
            let n = value.encode_utf16().count();
            self.edit(value, n, n, -1, -1);
        }
        let g = &mut self.demo.graph;
        g.popup = target;
        g.expanded = Some(Dialog {
            menu: true,
            from_inline: hit == EDIT,
            formula,
            single,
            anchor,
            selection: self.selection,
            offset: 0.,
            limit: Cell::new(0.),
        });
        1
    }
    // 公式编辑框保留多行显示，传回原卡的值按 TextWatcher 规则去除换行。
    pub(crate) fn expanded_changed(&mut self) {
        let g = &mut self.demo.graph;
        let Some(d) = g.expanded.as_mut() else { return };
        d.selection = self.selection;
        if d.menu {
            return;
        }
        let (i, f) = decode(g.popup);
        if f == CONTENT {
            if g.cards.get(&i).is_some_and(|a| a.content != self.text) {
                g.update(i, |a| a.content.clone_from(&self.text));
            }
            return;
        }
        let value = if d.formula || d.single {
            self.text.replace(['\n', '\r'], "")
        } else {
            self.text.clone()
        };
        if g.cards
            .get(&i)
            .and_then(|a| a.model.as_ref())
            .and_then(|m| m.pin(f))
            .is_some_and(|p| p.value != value)
        {
            g.write_string(&value)
        }
    }
    pub(crate) fn expanded_action(&mut self, hit: i32) -> i32 {
        let Some(d) = self.demo.graph.expanded.as_mut() else {
            return 0;
        };
        if matches!(hit, 50 | 55 | 56) {
            // 仅收起操作菜单时回到原行内输入，避免丢失还未提交的文字和选区。
            let resume = d.menu && d.from_inline;
            self.demo.graph.expanded = None;
            if resume {
                return 1;
            }
            self.demo.graph.popup = 0;
            return 16;
        }
        if d.menu {
            if hit != EXPAND_TEXT {
                return 0;
            }
            d.menu = false;
            let single = d.single;
            if d.from_inline {
                self.expanded_changed();
            }
            return if single { 87 } else { 14 };
        }
        if hit == EDIT {
            return if d.single { 87 } else { 14 };
        }
        if !d.formula || hit < FUNCTION {
            return 0;
        }
        let Some(&(name, _)) = FUNCTIONS.get((hit - FUNCTION) as usize) else {
            return 0;
        };
        // 原控件按 selectionStart 插入，不覆盖已有选区；UTF-16 下标与输入法一致。
        let mut text: Vec<u16> = self.text.encode_utf16().collect();
        let start = self.selection[0].min(text.len());
        text.splice(start..start, format!("{name}()").encode_utf16());
        let pos = start + name.len() + 1;
        self.edit(String::from_utf16_lossy(&text), pos, pos, -1, -1);
        14
    }
}

struct Line<'a> {
    text: &'a str,
    start: usize,
    width: f32,
}
fn advance(cluster: &str, size: f32) -> f32 {
    if cluster.is_ascii() {
        size * 0.56
    } else {
        size
    }
}
fn wrap(text: &str, width: f32, size: f32) -> Vec<Line<'_>> {
    let (mut lines, mut begin, mut start, mut used, mut offset) = (Vec::new(), 0, 0, 0., 0);
    for (i, g) in text.grapheme_indices(true) {
        let step = advance(g, size);
        let newline = g.contains(['\r', '\n']);
        if newline || used > 0. && used + step > width {
            lines.push(Line {
                text: &text[begin..i],
                start,
                width: used,
            });
            begin = i;
            start = offset;
            used = 0.;
        }
        offset += g.encode_utf16().count();
        if newline {
            begin = i + g.len();
            start = offset
        } else {
            used += step
        }
    }
    lines.push(Line {
        text: &text[begin..],
        start,
        width: used,
    });
    lines
}
impl Dialog {
    pub(crate) fn scroll(&mut self, delta: f32) {
        self.offset = (self.offset.min(self.limit.get()) + delta).clamp(0., self.limit.get())
    }
    pub(crate) fn draw(
        &self,
        s: &mut Scene,
        input: &str,
        [surface, tonal, primary, ink, sub]: [u32; 5],
    ) {
        let (w, h) = (s.graph.w, s.graph.h);
        s.nodes.clear();
        s.node(50, s.graph, "关闭", false);
        if self.menu {
            let a = self.anchor;
            let width = 116f32.min(w);
            let x = (a.x + (a.w - width) * 0.5).clamp(0., (w - width).max(0.));
            let y = if a.y >= 56. {
                a.y - 52.
            } else {
                (a.y + a.h + 4.).min((h - 48.).max(0.))
            };
            let b = rect(x, y, width, 46.);
            s.fill(b, 22., surface);
            s.label(b, 14., ink, "全屏编辑");
            s.node(EXPAND_TEXT, b, "全屏编辑", false);
            return;
        }
        let ratio = if self.formula {
            0.9
        } else if w > h {
            0.8
        } else {
            0.7
        };
        let y = h * (1. - ratio);
        let sheet = rect(0., y, w, h - y);
        s.fill(sheet, 24., surface);
        s.node(90, sheet, "全屏编辑", false);
        s.fill(rect(w * 0.5 - 16., y + 10., 32., 4.), 2., sub);
        let top = y + 28.;
        let view = rect(0., top, w, (h - top).max(0.));
        let rows = wrap(input, (w - 50.).max(1.), 16.);
        let active = rows
            .partition_point(|line| line.start <= self.selection[1])
            .saturating_sub(1);
        let count = if self.formula {
            rows.len().clamp(5, 12)
        } else if self.single {
            1
        } else {
            rows.len()
        };
        let first = if self.single || self.formula {
            (active + 1).saturating_sub(count)
        } else {
            0
        };
        let height = 24. + count as f32 * 23.;
        let help = if self.formula {
            wrap(HELP, (w - 18.).max(1.), 12.)
        } else {
            vec![]
        };
        let content = height
            + 8.
            + if self.formula {
                48. + help.len() as f32 * 18. + FUNCTIONS.len() as f32 * 66.
            } else {
                0.
            };
        self.limit.set((content - view.h).max(0.));
        let origin = top - self.offset.min(self.limit.get());
        let edit = rect(8., origin, w - 16., height);
        if let Some(visible) = edit.clip(view) {
            s.fill(visible, 16., primary);
            s.fill(
                rect(
                    visible.x + 2.,
                    visible.y + 2.,
                    visible.w - 4.,
                    (visible.h - 4.).max(0.),
                ),
                14.,
                surface,
            );
            s.node(EDIT, visible, "编辑文本", true);
        }
        for (i, line) in rows.iter().enumerate().skip(first).take(count) {
            let yy = origin + 12. + (i - first) as f32 * 23.;
            if yy < top || yy + 22. > h {
                continue;
            }
            let x = 24.;
            let pos = |index: usize| {
                let mut n = line.start;
                let mut dx = 0.;
                for g in line.text.graphemes(true) {
                    n += g.encode_utf16().count();
                    if n > index {
                        break;
                    }
                    dx += advance(g, 16.);
                }
                x + dx
            };
            let [a, b] = self.selection;
            if a != b {
                let left = pos(a.min(b));
                let right = pos(a.max(b));
                if right > left {
                    s.fill(rect(left, yy, right - left, 22.), 2., tonal)
                }
            }
            s.label(rect(x, yy, line.width + 2., 22.), 16., ink, line.text);
            if a == b && i == active {
                s.fill(rect(pos(b), yy, 2., 22.), 1., primary)
            }
        }
        if !self.formula {
            return;
        }
        let mut yy = origin + height;
        if yy >= top {
            s.label(rect(8., yy, w - 16., 36.), 14., primary, HEADER)
        }
        yy += 36.;
        for line in help {
            if yy >= top && yy < h {
                s.label(rect(8., yy, line.width + 2., 18.), 12., sub, line.text)
            }
            yy += 18.;
        }
        yy += 12.;
        for (i, (name, description)) in FUNCTIONS.iter().enumerate() {
            if yy >= h {
                break;
            }
            let b = rect(8., yy, w - 16., 64.);
            if let Some(visible) = b.clip(view) {
                s.fill(
                    visible,
                    if i == 0 || i + 1 == FUNCTIONS.len() {
                        18.
                    } else {
                        5.
                    },
                    tonal,
                );
                if yy >= top {
                    s.label(
                        rect(24., yy + 8., name.len() as f32 * 9. + 3., 24.),
                        16.,
                        ink,
                        name,
                    );
                    s.label(rect(w - 50., yy + 20., 24., 24.), -24., primary, "add");
                }
                if yy + 33. >= top {
                    let width = description
                        .graphemes(true)
                        .map(|g| advance(g, 13.))
                        .sum::<f32>();
                    s.label(
                        rect(24., yy + 33., (width + 3.).min(w - 84.), 22.),
                        13.,
                        sub,
                        description,
                    )
                }
                s.node(
                    FUNCTION + i as i32,
                    visible,
                    &format!("{name} {description}"),
                    false,
                );
            }
            yy += 66.;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn editor(name: &str) -> Runtime {
        let mut rt = Runtime {
            page: 4,
            ..Default::default()
        };
        rt.demo.graph.add(Action::from_def(index(name)));
        rt
    }
    fn render(rt: &Runtime, w: f32, h: f32) -> Scene {
        let mut s = Scene {
            graph: rect(0., 0., w, h),
            ..Default::default()
        };
        rt.demo
            .graph
            .expanded
            .as_ref()
            .unwrap()
            .draw(&mut s, &rt.text, [1, 2, 3, 4, 5]);
        s
    }
    #[test]
    fn formula_updates_pins_and_inserts_at_utf16_start() {
        let mut rt = editor("MATH_EXPRESSION");
        assert_eq!(rt.open_expanded(key(0, field(0, VALUE))), 1);
        assert!(render(&rt, 420., 850.)
            .nodes
            .iter()
            .any(|n| n.id == EXPAND_TEXT && n.title == "全屏编辑"));
        assert_eq!(rt.expanded_action(EXPAND_TEXT), 14);
        rt.edit("a+\r\nb".into(), 2, 5, -1, -1);
        let m = rt.demo.graph.cards[&0].model.as_ref().unwrap();
        assert_eq!(m.pins[0].value, "a+b");
        assert_eq!(
            (&m.pins[2].title, &m.pins[3].title),
            (&"a".into(), &"b".into())
        );
        assert_eq!(rt.expanded_action(FUNCTION + 15), 14);
        assert_eq!(rt.text, "a+sqrt()\r\nb");
        assert_eq!(rt.selection, [7, 7]);
        rt.edit("🌟+b".into(), 3, 4, -1, -1);
        rt.expanded_action(FUNCTION);
        assert_eq!(rt.text, "🌟+abs()b");
        assert_eq!(rt.selection, [7, 7]);
        assert_eq!(rt.back(), 16);
        assert!(rt.demo.graph.expanded.is_none());
        assert_eq!(
            rt.demo.graph.cards[&0].model.as_ref().unwrap().pins[0].value,
            "🌟+abs()b"
        );
    }
    #[test]
    fn dismissing_menu_keeps_pending_inline_input() {
        let mut rt = editor("MATH_EXPRESSION");
        let target = key(0, field(0, VALUE));
        rt.demo.graph.popup = target;
        rt.edit("x+y".into(), 1, 1, -1, -1);
        assert_eq!(rt.open_expanded(EDIT), 1);
        assert_eq!(rt.back(), 1);
        assert_eq!(rt.demo.graph.popup, target);
        assert_eq!(rt.selection, [1, 1]);
        assert_eq!(rt.text, "x+y");
        assert_eq!(rt.back(), 16);
        assert_eq!(
            rt.demo.graph.cards[&0].model.as_ref().unwrap().pins[0].value,
            "x+y"
        );
    }
    #[test]
    fn panel_and_functions_follow_viewport() {
        let mut rt = editor("MATH_EXPRESSION");
        rt.open_expanded(key(0, field(0, VALUE)));
        rt.expanded_action(EXPAND_TEXT);
        for (w, h) in [(412., 800.), (800., 360.)] {
            let s = render(&rt, w, h);
            assert!((s.nodes.iter().find(|n| n.id == 90).unwrap().bounds.h - 0.9 * h).abs() < 0.01);
            rt.demo.graph.expanded.as_mut().unwrap().scroll(10000.);
            let s = render(&rt, w, h);
            let last = s.nodes.iter().find(|n| n.id == FUNCTION + 18).unwrap();
            assert!(last.title.starts_with("signum"));
            assert_eq!(s.hit(last.bounds.x + 12., last.bounds.y + 4.), last.id);
            rt.demo.graph.expanded.as_mut().unwrap().scroll(-10000.);
        }
    }
    #[test]
    fn only_editable_values_receive_expansion() {
        let mut rt = editor("SCRIPT");
        assert_eq!(rt.open_expanded(key(0, field(2, VALUE))), 0);
        assert_eq!(rt.open_expanded(key(0, field(4, VALUE))), 0);
        assert_eq!(rt.open_expanded(key(0, component(2, 5))), 1);
        rt.expanded_action(EXPAND_TEXT);
        let s = render(&rt, 412., 800.);
        assert!(!s.nodes.iter().any(|n| n.id >= FUNCTION));
        assert!((s.nodes.iter().find(|n| n.id == 90).unwrap().bounds.h - 560.).abs() < 0.01);
        rt.edit("one\ntwo".into(), 7, 7, -1, -1);
        rt.back();
        assert_eq!(
            rt.demo.graph.cards[&0].model.as_ref().unwrap().pins[2].value,
            "one\ntwo"
        );
        let mut rt = editor("HTTP_REQUEST");
        assert_eq!(rt.open_expanded(key(0, field(3, VALUE))), 1);
        assert_eq!(rt.expanded_action(EXPAND_TEXT), 87);
        rt.edit("x\ny".into(), 3, 3, -1, -1);
        assert_eq!(
            rt.demo.graph.cards[&0].model.as_ref().unwrap().pins[3].value,
            "xy"
        );
    }
}
