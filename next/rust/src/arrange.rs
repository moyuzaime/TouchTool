//! 对齐 test 的 CardLayoutHelper.Arrangement。原始卡片尺寸先取整到网格，
//! 后续每一次相加、相减和取最大值都保持整格，直接在网格坐标内计算。
use super::graph::{decode, Graph, CELL, INPUT};
use std::collections::{HashMap, HashSet};

// SettingKeys.BLUEPRINT_CARD_ARRANGE_PADDING 默认 2，原版左右各留一份。
const GAP: i32 = 2 * 2;
type Size = [i32; 2];

#[derive(Default)]
struct Area {
    id: Option<i32>,
    execute: bool,
    column: usize,
    size: Size,
    all: Size,
    occupied: Size,
    start: Size,
    offset: i32,
    pos: Size,
    executes: Vec<usize>,
    params: Vec<usize>,
}

#[derive(Default)]
struct Arrangement {
    areas: Vec<Area>,
    columns: Vec<i32>,
    order: Vec<usize>,
}

impl Arrangement {
    // 跟随执行输出和参数输入。每个槽只取第一条，避免扫描整图查找相邻卡。
    fn capture(g: &Graph) -> Self {
        let mut edges = HashMap::new();
        let mut incoming = HashSet::new();
        for (from, to) in g.pairs() {
            let (i, f) = decode(from);
            let (j, t) = decode(to);
            if t == INPUT {
                incoming.insert(j);
            }
            if let Some(p) = g.port(from) {
                if p.vertical {
                    edges.entry((i, f)).or_insert((j, true));
                } else {
                    edges.entry((j, t)).or_insert((i, false));
                }
            }
        }
        let mut tree = Self::default();
        tree.push(None, [0, 0], true, None);
        tree.order.push(0);
        let mut seen = HashSet::new();
        let mut pending = Vec::new();
        // 普通触发器先于自定义开始。每个根节点的整棵子树抢占完成才处理下一棵。
        let roots = g.cards.iter().filter(|(_, a)| a.definition().start).chain(
            g.cards
                .iter()
                .filter(|(_, a)| a.definition().id == "CUSTOM_START"),
        );
        let size = |id| {
            g.cards[&id]
                .size(incoming.contains(&id))
                .map(|v| (v / CELL).round() as i32)
        };
        for (&id, _) in roots {
            if !seen.insert(id) {
                continue;
            }
            let first = tree.push(Some(id), size(id), true, None);
            tree.areas[0].executes.push(first);
            pending.push(first);
            while let Some(n) = pending.pop() {
                tree.order.push(n);
                let id = tree.areas[n].id.unwrap();
                let card = &g.cards[&id];
                // 先标记本层所有直接邻居，之后才按参数、执行的顺序深入。
                for f in card.ports() {
                    let Some(&(child, execute)) = edges.get(&(id, f)) else {
                        continue;
                    };
                    if !g.cards.contains_key(&child) || !seen.insert(child) {
                        continue;
                    }
                    let shared = (execute && tree.areas[n].executes.is_empty())
                        .then_some(tree.areas[n].column);
                    let sub = tree.push(Some(child), size(child), execute, shared);
                    if execute {
                        tree.areas[n].executes.push(sub)
                    } else {
                        tree.areas[n].params.push(sub)
                    }
                }
                pending.extend(tree.areas[n].executes.iter().rev().copied());
                pending.extend(tree.areas[n].params.iter().rev().copied());
            }
        }
        tree
    }

    // 每条连续执行链共享参数列，其余分支和参数子树拥有独立列。
    fn push(&mut self, id: Option<i32>, size: Size, execute: bool, column: Option<usize>) -> usize {
        let index = self.areas.len();
        let column = column.unwrap_or_else(|| {
            self.columns.push(0);
            self.columns.len() - 1
        });
        self.areas.push(Area {
            id,
            size,
            execute,
            column,
            ..Default::default()
        });
        index
    }

    fn branch_width(&self, i: usize) -> i32 {
        let a = &self.areas[i];
        self.columns[a.column] + a.occupied[0] + GAP
    }

    // 逆序测量。参数子树之间只隔一格，执行分支之间使用整理间距。
    fn measure(&mut self) {
        for &i in self.order.iter().rev() {
            let a = &self.areas[i];
            let mut all = [0, 0];
            if a.id.is_some() {
                let mut width = 0;
                let mut height = 0;
                for (j, &p) in a.params.iter().enumerate() {
                    let [w, h] = self.areas[p].all;
                    width = width.max(w);
                    height += h + i32::from(j != 0);
                }
                self.columns[a.column] = self.columns[a.column].max(width);
                all = [width + GAP + a.size[0], height.max(a.size[1])];
            }
            let mut width = 0;
            let mut height = 0;
            for (j, &e) in a.executes.iter().enumerate() {
                let [w, h] = self.areas[e].occupied;
                width += if j == 0 { w } else { self.branch_width(e) };
                height = height.max(h);
            }
            self.areas[i].occupied = [width.max(a.size[0]), all[1] + GAP + height];
            self.areas[i].all = all;
        }
    }

    // 正序摆位。第一执行分支和父卡对齐，参数从父卡左侧向外延伸。
    fn place(&mut self) {
        for &i in &self.order {
            let a = &self.areas[i];
            let [left, top] = a.start;
            let column = if a.execute {
                self.columns[a.column]
            } else {
                a.offset
            };
            let mut x = left;
            let y = top + a.all[1] + if i == 0 { 0 } else { GAP };
            self.areas[i].pos = [left + a.offset, top];
            for n in 0..self.areas[i].executes.len() {
                let j = self.areas[i].executes[n];
                let child = &mut self.areas[j];
                child.start = [x, y];
                child.offset = self.columns[child.column];
                x += self.branch_width(j)
            }
            let mut y = top;
            for n in 0..self.areas[i].params.len() {
                let j = self.areas[i].params[n];
                let child = &mut self.areas[j];
                child.start = [left, y];
                child.offset = column - child.size[0] - GAP;
                y += child.all[1] + 1
            }
        }
    }
    // 子树在先序列表中连续。先压缩下层分支，再平移整段，参数相对位置始终不变。
    fn compact(&mut self) {
        let mut spans = vec![0..0; self.areas.len()];
        for (start, &i) in self.order.iter().enumerate().rev() {
            let a = &self.areas[i];
            let end = a
                .executes
                .last()
                .or_else(|| a.params.last())
                .map_or(start + 1, |&j| spans[j].end);
            spans[i] = start..end;
        }
        let mut branches = vec![0];
        let mut n = 0;
        while n < branches.len() {
            branches.extend_from_slice(&self.areas[branches[n]].executes);
            n += 1;
        }
        for &i in branches.iter().rev() {
            let mut occupied = Vec::new();
            for k in 1..self.areas[i].executes.len() {
                let prev = self.areas[i].executes[k - 1];
                for &j in &self.order[spans[prev].clone()] {
                    let a = &self.areas[j];
                    occupied.push((a.pos[0] + a.size[0], a.pos[1], a.pos[1] + a.size[1]));
                }
                let next = self.areas[i].executes[k];
                let branch = &self.areas[next];
                let top = branch.pos[1];
                let bottom = top + branch.occupied[1].max(branch.size[1]);
                // 边界恰好接触也视为同行，与 RectF 的严格不相交判断一致。
                let right = occupied
                    .iter()
                    .filter(|&&(_, y, b)| b >= top && y <= bottom)
                    .fold(0, |max, &(x, _, _)| max.max(x));
                let dx = right + GAP + self.columns[branch.column] - branch.pos[0];
                if dx != 0 {
                    for &j in &self.order[spans[next].clone()] {
                        self.areas[j].pos[0] += dx;
                    }
                }
            }
        }
    }
}

impl Graph {
    // 锁定卡参与测量但不写回，孤立卡不入树。所有移动合并为一条历史。
    pub fn arrange(&mut self) {
        let mut tree = Arrangement::capture(self);
        tree.measure();
        tree.place();
        tree.compact();
        let mut changes = Vec::new();
        for &n in &tree.order {
            let area = &tree.areas[n];
            let Some(i) = area.id else { continue };
            let a = &self.cards[&i];
            if a.locked || a.pos == area.pos {
                continue;
            }
            let mut moved = a.clone();
            moved.pos = area.pos;
            changes.push((i, Some(moved)));
        }
        if !changes.is_empty() {
            self.apply(changes)
        }
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        catalog::{field, index, SLOT},
        graph::{key, Action, OUTPUT},
    };

    fn card(name: &str) -> Action {
        Action::from_def(index(name))
    }

    #[test]
    fn parameter_column_and_single_undo() {
        let mut g = Graph::default();
        let mut first = card("MANUAL_START");
        first.next = Some(1);
        first.pos = [-10, 5];
        let mut input = card("STRING_APPEND");
        input.wires.push((field(2, SLOT), key(1, field(0, SLOT))));
        let mut nested = card("STRING_APPEND");
        nested.wires.push((field(2, SLOT), key(2, field(0, SLOT))));
        g.cards
            .extend([(0, first), (1, card("SEND_TOAST")), (2, input), (3, nested)]);
        let before = g.cards.clone();
        g.arrange();
        assert_eq!(g.cards[&0].pos, [46, 0]);
        assert_eq!(g.cards[&1].pos, [46, 36]);
        assert_eq!(g.cards[&2].pos, [23, 36]);
        assert_eq!(g.cards[&3].pos, [0, 36]);
        g.arrange();
        g.history(false);
        let positions = |g: &Graph| g.cards.values().map(|c| c.pos).collect::<Vec<_>>();
        assert_eq!(
            positions(&g),
            before.values().map(|c| c.pos).collect::<Vec<_>>()
        );
        g.history(true);
        assert_eq!(g.cards[&3].pos, [0, 36]);
    }

    #[test]
    fn execution_order_lock_and_disconnected() {
        let mut g = Graph::default();
        let mut first = card("MANUAL_START");
        first.wires.push((OUTPUT, key(1, field(0, SLOT))));
        let mut branch = card("IF_LOGIC");
        branch.locked = true;
        branch.pos = [90, -7];
        // 连线插入顺序与针脚顺序相反，仍由第一个执行输出延续主列。
        branch.wires = vec![
            (field(3, SLOT), key(2, INPUT)),
            (field(1, SLOT), key(3, INPUT)),
        ];
        let mut isolated = card("SEND_TOAST");
        isolated.pos = [88, 77];
        g.cards.extend([
            (0, first),
            (1, branch),
            (2, card("SEND_TOAST")),
            (3, card("SEND_TOAST")),
            (4, isolated),
        ]);
        g.arrange();
        assert_eq!(g.cards[&1].pos, [90, -7]);
        assert_eq!(g.cards[&3].pos, [0, 57]);
        assert_eq!(g.cards[&2].pos, [18, 57]);
        assert_eq!(g.cards[&4].pos, [88, 77]);
    }

    #[test]
    fn starts_before_custom_and_non_manual_root() {
        let mut g = Graph::default();
        g.cards
            .extend([(0, card("CUSTOM_START")), (1, card("CRON_TRIGGER"))]);
        g.arrange();
        let width = (g.cards[&1].size(false)[0] / CELL).round() as i32;
        assert_eq!(g.cards[&1].pos, [0, 0]);
        assert_eq!(g.cards[&0].pos, [width + GAP, 0]);
    }

    #[test]
    fn compact_skips_wide_descendant_below_sibling() {
        let mut t = Arrangement::default();
        t.push(None, [0, 0], true, None);
        t.push(Some(1), [10, 10], true, None);
        t.push(Some(2), [60, 12], true, Some(1));
        t.push(Some(3), [5, 3], true, None);
        t.order = vec![0, 1, 2, 3];
        t.areas[0].executes = vec![1, 3];
        t.areas[1].executes = vec![2];
        t.measure();
        t.place();
        assert_eq!(t.areas[3].pos, [64, 0]);
        t.compact();
        assert_eq!(t.areas[3].pos, [14, 0]);
    }

    #[test]
    fn long_chain_with_cycle_uses_no_recursion() {
        let mut g = Graph::default();
        for i in 0..10000 {
            let mut a = Action::new(i == 0, [0, 0]);
            a.next = Some(if i == 9999 { 1 } else { i + 1 });
            g.cards.insert(i, a);
        }
        g.arrange();
        assert_eq!(g.cards[&9999].pos, [0, 36 + 9998 * 24]);
    }
}
