//! 任务代码单独暴露当前子树。所有编号和双向连线校验通过后才替换内存对象。
use super::*;
use crate::task_menu::Settings;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashSet};

#[derive(Serialize, Deserialize)]
struct CodePin {
    id: String,
    #[serde(default)]
    links: BTreeMap<String, String>,
    #[serde(flatten)]
    pin: Pin,
}
#[derive(Serialize, Deserialize)]
struct Position {
    x: i32,
    y: i32,
}
#[derive(Serialize, Deserialize)]
struct CodeAction {
    id: String,
    #[serde(rename = "type")]
    kind: String,
    pos: Position,
    #[serde(default)]
    title: String,
    #[serde(default)]
    note: String,
    level: u8,
    locked: bool,
    reference: Option<u64>,
    text_size: Option<[f32; 2]>,
    #[serde(default)]
    serial: i32,
    pins: Vec<CodePin>,
}
const MANUAL: [i32; 13] = [
    ENABLE, RESTART, INTERRUPT, SHOW, OUTPUT, CONTENT, DISPLAY, EXPAND, -1, ANCHOR, GRAVITY, FIXED,
    -1,
];
const TOAST: [i32; 4] = [INPUT, OUTPUT, CONTENT, LENGTH];
fn manual_key(manual: bool, i: usize) -> i32 {
    if manual {
        MANUAL[i]
    } else {
        TOAST[i]
    }
}
fn slot(a: &Action, p: &Pin, i: usize) -> i32 {
    if a.model.is_some() {
        return field(p.uid, SLOT);
    }
    match (a.manual, i) {
        (false, 0) => INPUT,
        (false, 1) | (true, 4) => OUTPUT,
        (false, 2) => field(0, SLOT),
        (false, 3) => field(1, SLOT),
        (true, 2) => field(2, SLOT),
        (true, 12) => field(3, SLOT),
        (true, 7) => field(4, SLOT),
        _ => -1,
    }
}
impl CodeAction {
    fn capture(id: i32, a: &Action) -> Self {
        let mut pins = a
            .model
            .as_ref()
            .map(|m| m.pins.clone())
            .unwrap_or_else(|| a.definition().pins.clone());
        if a.model.is_none() {
            for (i, p) in pins.iter_mut().enumerate() {
                p.uid = i as i32;
                match manual_key(a.manual, i) {
                    CONTENT => p.value.clone_from(&a.content),
                    ENABLE | INTERRUPT | SHOW | EXPAND | FIXED => {
                        p.value = (a.values[manual_key(a.manual, i) as usize] != 0).to_string()
                    }
                    RESTART | DISPLAY | LENGTH | ANCHOR | GRAVITY => {
                        p.index = a.values[manual_key(a.manual, i) as usize] as i32
                    }
                    _ if a.manual && i == 8 => *p = a.point.clone(),
                    _ => {}
                }
            }
        }
        Self {
            id: id.to_string(),
            kind: a.definition().id.clone(),
            pos: Position {
                x: a.pos[0],
                y: a.pos[1],
            },
            title: a.title().to_string(),
            note: a.note.clone(),
            level: a.level,
            locked: a.locked,
            reference: a.reference,
            text_size: a.model.as_ref().and_then(|m| m.text_size),
            serial: a.model.as_ref().map_or(0, |m| m.serial),
            pins: pins
                .into_iter()
                .map(|pin| CodePin {
                    id: format!("{id}:{}", pin.uid),
                    pin,
                    links: BTreeMap::new(),
                })
                .collect(),
        }
    }
    fn build(&self) -> Result<Action, String> {
        let def = CAT
            .cards
            .iter()
            .position(|d| d.id == self.kind)
            .ok_or("未知动作类型")?;
        if self.level > 2
            || (self.pins.is_empty() && !CAT.cards[def].pins.is_empty())
            || !(0..=8184).contains(&self.serial)
        {
            return Err("动作层级或针脚数量无效".into());
        }
        let mut a = Action::from_def(def);
        a.pos = [self.pos.x, self.pos.y];
        a.note.clone_from(&self.note);
        a.level = self.level;
        a.locked = self.locked;
        a.reference = self.reference;
        let mut seen = HashSet::new();
        for p in &self.pins {
            if !(0..8184).contains(&p.pin.uid) || !seen.insert(p.pin.uid) || p.pin.kind.is_empty() {
                return Err("针脚编号重复或类型为空".into());
            }
            for shape in [
                &p.pin.frame,
                &p.pin.slot,
                &p.pin.label,
                &p.pin.widget,
                &p.pin.copy,
                &p.pin.remove,
            ] {
                if !shape.is_empty() && shape.len() != 4 {
                    return Err("针脚布局数据无效".into());
                }
            }
        }
        if let Some(m) = &mut a.model {
            if m.pins
                .iter()
                .filter(|p| !p.dynamic)
                .any(|p| !seen.contains(&p.uid))
            {
                return Err("缺少固定针脚".into());
            }
            m.pins = self.pins.iter().map(|p| p.pin.clone()).collect();
            m.serial = self
                .serial
                .max(m.pins.iter().map(|p| p.uid + 1).max().unwrap_or(0));
            m.text_size = self.text_size;
            if a.reference.is_some() {
                m.title.clone_from(&self.title)
            }
        } else {
            if self.pins.len() != a.definition().pins.len() {
                return Err("固定针脚数量不符".into());
            }
            for (i, item) in self.pins.iter().enumerate() {
                let p = &item.pin;
                if p.kind != a.definition().pins[i].kind {
                    return Err("固定针脚类型不符".into());
                }
                let k = manual_key(a.manual, i);
                match k {
                    CONTENT => a.content.clone_from(&p.value),
                    ENABLE | INTERRUPT | SHOW | EXPAND | FIXED => {
                        a.values[k as usize] =
                            p.value.parse::<bool>().map_err(|_| "布尔值无效")? as usize
                    }
                    RESTART | DISPLAY | LENGTH | ANCHOR | GRAVITY => {
                        if (p.index as usize) >= a.options(k).len() {
                            return Err("选项越界".into());
                        }
                        a.values[k as usize] = p.index as usize;
                    }
                    _ if a.manual && i == 8 => a.point = p.clone(),
                    _ => {}
                }
            }
        }
        Ok(a)
    }
}

pub(crate) fn action_template(def: usize, id: i32, pos: [i32; 2]) -> serde_json::Value {
    let mut a = Action::from_def(def);
    a.pos = pos;
    serde_json::to_value(CodeAction::capture(id, &a)).unwrap_or_default()
}
fn export_actions(g: &Graph) -> Result<Vec<CodeAction>, String> {
    let mut out = vec![];
    let mut by_slot = HashMap::new();
    for (&id, a) in &g.cards {
        let row = CodeAction::capture(id, a);
        for (i, p) in row.pins.iter().enumerate() {
            let f = slot(a, &p.pin, i);
            if f >= 0 {
                by_slot.insert(key(id, f), (out.len(), i, p.id.clone()));
            }
        }
        out.push(row)
    }
    for (from, to) in g.pairs() {
        for (k, t) in [(from, to), (to, from)] {
            let (row, i, _) = by_slot.get(&k).ok_or("连线起点不存在")?;
            let (_, _, pin) = by_slot.get(&t).ok_or("连线终点不存在")?;
            out[*row].pins[*i]
                .links
                .insert(pin.clone(), decode(t).0.to_string());
        }
    }
    Ok(out)
}
fn build_graph(actions: &[CodeAction]) -> Result<Graph, String> {
    let mut g = Graph::default();
    let mut by_id = HashMap::new();
    for row in actions {
        let id = row.id.parse::<i32>().map_err(|_| "动作编号应为非负整数")?;
        if !(0..14000).contains(&id) || g.cards.contains_key(&id) {
            return Err("动作编号重复或超出范围".into());
        }
        let a = row.build()?;
        for (i, p) in row.pins.iter().enumerate() {
            let f = slot(&a, &p.pin, i);
            if p.id.is_empty() || by_id.insert(&p.id, (id, f, p)).is_some() {
                return Err("针脚编号为空或重复".into());
            }
        }
        g.serial = g.serial.max(id + 1);
        g.cards.insert(id, a);
    }
    let mut exclusive = HashSet::new();
    for row in actions {
        for p in &row.pins {
            let (from, f, _) = by_id[&p.id];
            for (target, owner) in &p.links {
                let &(to, t, q) = by_id.get(target).ok_or("连线指向不存在的针脚")?;
                if to.to_string() != *owner
                    || from == to
                    || f < 0
                    || t < 0
                    || q.links.get(&p.id) != Some(&row.id)
                {
                    return Err("连线不成对或归属错误".into());
                }
                let a = g.cards[&from].port(f).ok_or("起点不可连线")?;
                let b = g.cards[&to].port(t).ok_or("终点不可连线")?;
                if !a.can_pair(b) {
                    return Err("针脚类型或方向不匹配".into());
                }
                if !a.out {
                    continue;
                }
                if !exclusive.insert(if a.vertical { key(from, f) } else { key(to, t) }) {
                    return Err("单连针脚有多条连线".into());
                }
                let card = g.cards.get_mut(&from).unwrap();
                if f == OUTPUT && t == INPUT {
                    card.next = Some(to)
                } else {
                    card.wires.push((f, key(to, t)))
                }
            }
        }
    }
    g.rebuild_links();
    Ok(g)
}

#[derive(Serialize, Deserialize)]
struct Variable {
    id: String,
    title: String,
    #[serde(default)]
    description: String,
    #[serde(default)]
    tags: Vec<String>,
    #[serde(default)]
    form: usize,
    #[serde(default)]
    key: usize,
    #[serde(default)]
    value: usize,
}
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Task {
    id: String,
    #[serde(default)]
    title: String,
    #[serde(default)]
    description: String,
    #[serde(default)]
    flag: i32,
    #[serde(default)]
    screen_id: String,
    #[serde(default)]
    screen_name: String,
    #[serde(default)]
    display_mode: i32,
    #[serde(default)]
    display_profile: String,
    #[serde(default = "default_life")]
    display_keep_alive_mode: i32,
    #[serde(default)]
    display_keep_alive_minutes: i32,
    #[serde(default)]
    tags: Vec<String>,
    #[serde(default)]
    variables: Vec<Variable>,
    #[serde(default)]
    tasks: Vec<Task>,
    actions: Vec<CodeAction>,
}
fn default_life() -> i32 {
    -1
}
fn capture_task(r: &Runtime, item: &Entry, depth: usize) -> Result<Task, String> {
    if depth > 48 {
        return Err("子任务嵌套过深".into());
    }
    let doc = r.document(item.id);
    let settings = doc
        .map(|g| g.task_menu.settings.clone())
        .unwrap_or_default();
    let mut tasks = vec![];
    let mut variables = vec![];
    for e in r
        .picker_shared
        .objects
        .iter()
        .filter(|o| o.owner == item.id)
    {
        if e.var {
            variables.push(Variable {
                id: e.id.to_string(),
                title: e.title.clone(),
                description: e.desc.clone(),
                tags: e.tags.clone(),
                form: e.form,
                key: e.key,
                value: e.value,
            })
        } else {
            tasks.push(capture_task(r, e, depth + 1)?)
        }
    }
    Ok(Task {
        id: item.id.to_string(),
        title: item.title.clone(),
        description: item.desc.clone(),
        flag: i32::from(settings.debug) | (i32::from(!settings.preview) << 1),
        screen_id: settings.id,
        screen_name: settings.name,
        display_mode: settings.mode,
        display_profile: settings.profile,
        display_keep_alive_mode: settings.life,
        display_keep_alive_minutes: settings.minutes,
        tags: item.tags.clone(),
        variables,
        tasks,
        actions: doc.map(export_actions).transpose()?.unwrap_or_default(),
    })
}
fn parse_id(text: &str) -> Result<u64, String> {
    text.parse::<u64>()
        .ok()
        .filter(|n| *n > 0 && *n < u64::MAX)
        .ok_or_else(|| format!("对象编号无效：{text}"))
}
impl Task {
    fn unpack(
        self,
        owner: u64,
        entries: &mut Vec<Entry>,
        docs: &mut HashMap<u64, Graph>,
    ) -> Result<(), String> {
        let id = parse_id(&self.id)?;
        if docs.contains_key(&id) {
            return Err("任务编号重复".into());
        }
        let mut g = build_graph(&self.actions)?;
        g.task_id = id;
        g.task_menu.settings = Settings {
            debug: self.flag & 1 != 0,
            preview: self.flag & 2 == 0,
            id: self.screen_id,
            name: self.screen_name,
            mode: self.display_mode,
            profile: self.display_profile,
            life: self.display_keep_alive_mode,
            minutes: self.display_keep_alive_minutes,
        };
        docs.insert(id, g);
        entries.push(Entry {
            id,
            owner,
            title: self.title,
            desc: self.description,
            tags: self.tags,
            ..Default::default()
        });
        for var in self.variables {
            entries.push(Entry {
                id: parse_id(&var.id)?,
                owner: id,
                var: true,
                title: var.title,
                desc: var.description,
                tags: var.tags,
                form: var.form,
                key: var.key,
                value: var.value,
                ..Default::default()
            })
        }
        for task in self.tasks {
            task.unpack(id, entries, docs)?;
        }
        Ok(())
    }
}
impl Runtime {
    pub(crate) fn task_dump(&mut self) -> Result<String, String> {
        self.sync_roots();
        let sh = &self.picker_shared;
        let root = sh
            .objects
            .iter()
            .find(|e| e.id == sh.active && !e.var)
            .ok_or("当前任务不存在")?;
        serde_json::to_string_pretty(&capture_task(self, root, 0)?).map_err(|e| e.to_string())
    }
    pub(crate) fn task_apply(&mut self, text: &str) -> Result<(), String> {
        let tree: Task = serde_json::from_str(text).map_err(|e| format!("任务格式错误：{e}"))?;
        self.sync_roots();
        let sh = &self.picker_shared;
        let id = sh.active;
        if tree.id != id.to_string() {
            return Err(format!("顶层任务的 id 必须保持 {id}"));
        }
        let original = sh
            .objects
            .iter()
            .find(|e| e.id == id && !e.var)
            .ok_or("当前任务不存在")?;
        let mut descendants = HashSet::from([id]);
        loop {
            let n = descendants.len();
            for e in &sh.objects {
                if descendants.contains(&e.owner) {
                    descendants.insert(e.id);
                }
            }
            if descendants.len() == n {
                break;
            }
        }
        if sh.parents.iter().any(|p| descendants.contains(&p.0)) {
            return Err("请先返回父任务再修改当前任务树".into());
        }
        let mut entries = vec![];
        let mut docs = HashMap::new();
        tree.unpack(original.owner, &mut entries, &mut docs)?;
        let mut index = sh.durable();
        let mut tasks = self.tasks.clone();
        if let Some(i) = index.roots.iter().position(|root| *root == id) {
            tasks[i].0.clone_from(&entries[0].title);
            tasks[i].1 = docs[&id]
                .cards
                .values()
                .any(|a| a.manual && a.values[ENABLE as usize] != 0)
        }
        // 保留同一编号对象原先的位置和编号高水位，避免删除后重用桌面入口。
        index.serial = index
            .serial
            .max(entries.iter().map(|e| e.id).max().unwrap_or(0));
        let start = index.objects.iter().position(|e| e.id == id).unwrap_or(0);
        let at = index.objects[..start]
            .iter()
            .filter(|e| !descendants.contains(&e.id))
            .count();
        index.objects.retain(|e| !descendants.contains(&e.id));
        index.objects.splice(at..at, entries);
        if !index.valid_index(&tasks) {
            return Err("任务或变量编号重复、类型越界或所属任务错误".into());
        }
        for (&task, g) in &mut docs {
            if let Some(prev) = self.document(task) {
                g.serial = g.serial.max(prev.serial)
            }
            g.set_model_options(&self.model_options);
        }
        let mut root = docs.remove(&id).ok_or("缺少当前任务")?;
        root.group = self.demo.graph.group;
        let shared = &mut self.picker_shared;
        shared.children.retain(|key, _| !descendants.contains(key));
        shared.children.extend(docs);
        shared.serial = index.serial;
        shared.objects = index.objects;
        self.tasks = tasks;
        self.demo.graph = root;
        self.refresh_picker();
        Ok(())
    }
}
