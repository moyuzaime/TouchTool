//! 任务、变量按对象标识关联卡片，名称可重复。全局和自有对象共用选择器。
use super::*;
use crate::Runtime;
use std::{
    collections::HashMap,
    time::{Duration, Instant},
};

#[derive(Default, Clone, serde::Serialize, serde::Deserialize)]
pub(super) struct Entry {
    id: u64,
    owner: u64,
    var: bool,
    pub title: String,
    desc: String,
    tags: Vec<String>,
    form: usize,
    key: usize,
    value: usize,
    #[serde(skip)]
    usable: bool,
    protected: bool,
    #[serde(skip)]
    params: Vec<Pin>,
}
#[derive(Default)]
pub(super) struct State {
    pub menu: Option<(usize, usize)>,
    rows: std::cell::RefCell<Vec<usize>>,
    pub armed: Option<(u64, Instant)>,
    draft: Entry,
    pub warning: Option<(u64, bool, Vec<String>)>,
    description: bool,
    adding_tag: bool,
    tags: Vec<String>,
    selected_tag: Option<String>,
    clipboard: Option<Entry>,
    query: String,
    saved_offset: [f32; 2],
    owner: u64,
}
#[derive(Default, serde::Serialize, serde::Deserialize)]
pub(crate) struct Shared {
    serial: u64,
    roots: Vec<u64>,
    tags: Vec<String>,
    objects: Vec<Entry>,
    #[serde(skip)]
    children: HashMap<u64, Graph>,
    #[serde(skip)]
    parents: Vec<(u64, Graph, [f32; 2], f32)>,
    #[serde(skip)]
    active: u64,
    #[serde(skip)]
    clipboard: Option<Entry>,
    #[serde(skip)]
    snapshot: Vec<(Entry, Option<Graph>)>,
}
impl Shared {
    // 列表、标签和对象定义保持原顺序，编辑栈、剪贴板及临时参数不存盘。
    pub(crate) fn durable(&self) -> Self {
        Self {
            serial: self.serial,
            roots: self.roots.clone(),
            tags: self.tags.clone(),
            objects: self.objects.clone(),
            ..Self::default()
        }
    }
    pub(crate) fn roots(&self) -> &[u64] {
        &self.roots
    }
    // 魔法文本按本地、祖先、全局的次序取最近的同名变量。
    pub(crate) fn variable_names(&self, mut owner: u64) -> HashMap<String, u64> {
        let mut names = HashMap::new();
        for _ in 0..=self.objects.len() {
            for item in self.objects.iter().filter(|e| e.var && e.owner == owner) {
                names.entry(item.title.clone()).or_insert(item.id);
            }
            if owner == 0 {
                break;
            }
            owner = self
                .objects
                .iter()
                .find(|e| e.id == owner)
                .map_or(0, |e| e.owner);
        }
        names
    }
    pub(crate) fn task_ids(&self) -> impl Iterator<Item = u64> + '_ {
        self.objects.iter().filter(|e| !e.var).map(|e| e.id)
    }
    // 对象必须有唯一编号，所有父对象都必须是任务且不能形成环。
    pub(crate) fn valid_index(&self, tasks: &[(String, bool)]) -> bool {
        use std::collections::HashSet;
        let by_id: HashMap<_, _> = self.objects.iter().map(|e| (e.id, e)).collect();
        let roots: HashSet<_> = self.roots.iter().copied().collect();
        if self.serial == u64::MAX
            || by_id.len() != self.objects.len()
            || self.roots.len() != tasks.len()
            || roots.len() != tasks.len()
            || self.roots.iter().zip(tasks).any(|(id, (title, _))| {
                by_id
                    .get(id)
                    .is_none_or(|e| e.title != *title || e.var || e.owner != 0)
            })
        {
            return false;
        }
        let mut checked = HashSet::new();
        for e in &self.objects {
            if e.id == 0
                || e.id > self.serial
                || e.form > 2
                || e.key >= TYPES.len()
                || e.value >= TYPES.len()
                || (!e.var && e.owner == 0 && !roots.contains(&e.id))
            {
                return false;
            }
            let mut owner = e.owner;
            let mut seen = HashSet::new();
            while owner != 0 && !checked.contains(&owner) {
                let Some(parent) = by_id.get(&owner) else {
                    return false;
                };
                if parent.var || !seen.insert(owner) {
                    return false;
                }
                owner = parent.owner
            }
            checked.extend(seen);
        }
        true
    }
    pub(crate) fn restore_children(&mut self, children: HashMap<u64, Graph>) {
        self.children = children;
    }

    // 试运行按全局变量名称或对象编号取只读初值，不把编辑中的任务变量传出。
    pub(crate) fn preview_variables(&self) -> std::collections::BTreeMap<String, String> {
        let mut vars = std::collections::BTreeMap::new();
        for e in self.objects.iter().filter(|e| e.var && e.owner == 0) {
            let value = match (e.form, TYPES.get(e.key).map(|t| t.1)) {
                (1, _) => "[]",
                (2, _) => "{}",
                (_, Some("PinDouble")) => "0",
                (_, Some("PinBoolean")) => "false",
                _ => "",
            };
            vars.entry(e.title.clone())
                .or_insert_with(|| value.to_owned());
            vars.insert(e.id.to_string(), value.to_owned());
        }
        vars
    }
    pub(crate) fn task_id(&self) -> u64 {
        self.active
    }

    pub(crate) fn root_index(&self, current: usize) -> Option<usize> {
        if self.parents.is_empty() {
            Some(current)
        } else {
            self.roots.iter().position(|id| *id == self.active)
        }
    }
    fn id(&mut self) -> u64 {
        self.serial += 1;
        self.serial
    }
}
impl Runtime {
    // 快捷方式以当前任务对象为目标，标题只用于桌面显示。
    pub(crate) fn shortcut_target(&mut self) -> Option<(u64, String)> {
        self.sync_roots();
        let sh = &self.picker_shared;
        let entry = sh.objects.iter().find(|e| e.id == sh.active && !e.var)?;
        Some((entry.id, entry.title.clone()))
    }

    // 打开前先校验任务与外部调用卡，旧入口不重定向至重名任务。
    pub(crate) fn open_shortcut(&mut self, task: u64, card: i32) -> i32 {
        self.sync_roots();
        if !self
            .picker_shared
            .objects
            .iter()
            .any(|e| e.id == task && !e.var)
            || self
                .document(task)
                .and_then(|g| g.cards.get(&card))
                .is_none_or(|a| a.definition().id != "OUT_CALL_START")
        {
            return 0;
        }
        while self.picker_return() {}
        self.demo.graph.clear();
        self.page = 4;
        self.demo.menu = false;
        if self.picker_shared.active != task {
            return self.enter_task(task);
        }
        self.pan = [0.; 2];
        self.zoom = 1.;
        self.refresh_picker();
        16
    }
    // 首页任务保留原顺序，改名不影响选择器和卡片的引用。
    pub(crate) fn sync_roots(&mut self) {
        let sh = &mut self.picker_shared;
        for (i, (title, _)) in self.tasks.iter().enumerate() {
            if i == sh.roots.len() {
                let id = sh.id();
                sh.roots.push(id);
                sh.objects.push(Entry {
                    id,
                    ..Default::default()
                });
            }
            if let Some(e) = sh.objects.iter_mut().find(|e| e.id == sh.roots[i]) {
                e.title.clone_from(title)
            }
        }
        if sh.parents.is_empty() {
            sh.active = sh.roots.get(self.current).copied().unwrap_or_default()
        }
    }
    // 选择已有对象时只回写针脚；执行任务卡还需重建被引用任务的参数行。
    pub(crate) fn select_object(&mut self, hit: i32) -> i32 {
        let g = &mut self.demo.graph;
        let Some((target, _, _)) = g.picker.target else {
            return 0;
        };
        let Some(e) = g.picker.items.get((hit - 2000) as usize).cloned() else {
            return 0;
        };
        let (i, f) = decode(target);
        let Some(mut a) = g.cards.get(&i).cloned() else {
            return 0;
        };
        if a.definition().id == "EXECUTE_TASK" {
            let Some(fresh) = e.action(None) else {
                return 0;
            };
            a.reference = fresh.reference;
            a.model = fresh.model;
        } else if let Some(p) = a.model.as_mut().and_then(|m| m.pin_mut(f)) {
            p.object_id = Some(e.id);
            p.value = e.title;
        }
        g.remove_or_update(vec![(i, Some(a))]);
        g.picker.close();
        g.popup = 0;
        16
    }
    pub(crate) fn refresh_picker(&mut self) {
        self.sync_roots();
        let sh = &self.picker_shared;
        self.demo.graph.task_id = sh.task_id();
        self.demo.graph.task_menu.root = sh.root_index(self.current).is_some();
        let mut items = sh.objects.clone();
        for e in &mut items {
            e.usable = true;
            if !e.var {
                let doc = self.document(e.id);
                e.read_params(doc);
            }
        }
        sync_references(&mut self.demo.graph, &items);
        // 连线选择窗在构建标签和祖先分组前先过滤候选，避免留下空标签。
        let source = self.demo.graph.source.and_then(|k| self.demo.graph.port(k));
        let var = self.demo.graph.picker.tab == 2;
        let target = self.demo.graph.picker.target;
        if let Some((k, _, _)) = target {
            let (i, f) = decode(k);
            if let Some(pin) = self
                .demo
                .graph
                .cards
                .get(&i)
                .and_then(|a| a.model.as_ref())
                .and_then(|m| m.pin(f))
            {
                if pin.kind.ends_with("/TASK_ID") {
                    items.retain(|e| e.usable)
                } else if pin.class() == "PinTaskString" {
                    for e in &mut items {
                        e.usable = true
                    }
                }
            }
        }
        items.retain(|e| e.var == var && (source.is_none() || e.action(source).is_some()));
        let linking = source.is_some();
        let p = &mut self.demo.graph.picker;
        p.state.clipboard = sh.clipboard.clone();
        p.sections = vec![(sh.active, "自有".into()), (0, "全局".into())];
        let mut owner = sh.active;
        let mut ancestors = vec![owner];
        while let Some(parent) = sh.objects.iter().find(|e| e.id == owner && e.owner != 0) {
            owner = parent.owner;
            ancestors.push(owner);
            if let Some(e) = sh.objects.iter().find(|e| e.id == owner) {
                if !items
                    .iter()
                    .any(|entry| entry.owner == owner || (linking && !var && entry.id == owner))
                {
                    continue;
                }
                p.sections.push((owner, format!("👨{}", e.title)))
            }
        }
        let mut queue = if sh.active == 0 || linking || target.is_some() {
            vec![]
        } else {
            vec![sh.active]
        };
        while let Some(id) = queue.pop() {
            for e in sh.objects.iter().filter(|e| !e.var && e.owner == id) {
                if sh.objects.iter().any(|c| c.owner == e.id && c.var == var) {
                    p.sections.push((e.id, format!("👶{}", e.title)))
                }
                queue.push(e.id)
            }
        }
        // 标签按自有和全局的成员合并，子级和上级的标签不进入本级分组。
        p.state.tags.clone_from(&sh.tags);
        let mut groups: Vec<_> = sh
            .tags
            .iter()
            .filter(|tag| {
                items.iter().any(|e| {
                    e.var == var && (e.owner == 0 || e.owner == sh.active) && e.tags.contains(*tag)
                })
            })
            .collect();
        groups.sort();
        if target.is_some() {
            groups.clear()
        }
        for tag in groups {
            p.sections.push((0, format!("🔗{tag}")))
        }
        if p.scope >= p.sections.len() {
            p.scope = 0
        }
        p.state.owner = p.sections[p.scope].0;
        p.state.selected_tag = p.sections[p.scope].1.strip_prefix('🔗').map(str::to_owned);
        p.items = items
            .iter()
            .filter(|e| p.sections.iter().any(|s| s.0 == e.owner))
            .cloned()
            .collect();
        for e in &mut p.items {
            e.protected = ancestors.contains(&e.id) || sh.parents.iter().any(|v| v.0 == e.id);
            e.usable &= e.owner == 0 || ancestors.contains(&e.owner);
        }
    }
    pub(crate) fn picker_back(&mut self) -> bool {
        let p = &mut self.demo.graph.picker;
        if p.state.warning.take().is_some() || p.state.menu.take().is_some() {
            return true;
        }
        if p.state.adding_tag {
            self.leave_tag();
            return true;
        }
        if !p.creating {
            return false;
        }
        p.creating = false;
        let offset = p.state.saved_offset;
        let query = std::mem::take(&mut p.state.query);
        let n = query.encode_utf16().count();
        self.edit(query, n, n, -1, -1);
        self.demo.graph.picker.offset = offset;
        true
    }
    pub(crate) fn picker_return(&mut self) -> bool {
        let sh = &mut self.picker_shared;
        let Some((id, g, pan, zoom)) = sh.parents.pop() else {
            return false;
        };
        let mut child = std::mem::replace(&mut self.demo.graph, g);
        child.clear();
        if let Some(i) = sh.roots.iter().position(|n| *n == sh.active) {
            self.documents.insert(i, child);
        } else {
            sh.children.insert(sh.active, child);
        }
        sh.active = id;
        self.pan = pan;
        self.zoom = zoom;
        self.refresh_picker();
        true
    }
    pub(crate) fn picker_action(&mut self, hit: i32) -> i32 {
        let g = &mut self.demo.graph;
        let p = &mut g.picker;
        match hit {
            85 => {
                p.store_field(&self.text);
                p.state.adding_tag = true;
                self.edit(String::new(), 0, 0, -1, -1);
                return 14;
            }
            86 => {
                self.leave_tag();
                return 14;
            }
            87 => {
                let tag = self.text.trim().to_owned();
                if tag.is_empty() || tag.encode_utf16().count() > 20 {
                    return 0;
                }
                if !p.state.tags.contains(&tag) {
                    p.state.tags.push(tag.clone());
                    self.picker_shared.tags.push(tag.clone())
                }
                if !p.state.draft.tags.contains(&tag) {
                    p.state.draft.tags.push(tag)
                }
                self.leave_tag();
                return 14;
            }
            4500..=4999 if p.creating => {
                if let Some(tag) = p.state.tags.get((hit - 4500) as usize) {
                    let tags = &mut p.state.draft.tags;
                    if tags.contains(tag) {
                        tags.retain(|t| t != tag)
                    } else {
                        tags.push(tag.clone())
                    }
                }
                return 1;
            }
            75 => {
                p.search = !p.search;
                p.offset = [0.; 2];
                let code = if p.search { 14 } else { 16 };
                self.edit(String::new(), 0, 0, -1, -1);
                return code;
            }
            76 => {
                p.state.draft = Entry {
                    owner: p.state.owner,
                    var: p.tab == 2,
                    ..Default::default()
                };
                return self.edit_entry();
            }
            77 => {
                self.picker_back();
                return 16;
            }
            78 => {
                p.store_field(&self.text);
                let e = p.state.draft.clone();
                if e.title.trim().is_empty() {
                    return 0;
                }
                self.save_entry(e);
                self.picker_back();
                return 16;
            }
            79 => {
                let owner = p.state.owner;
                let tag = p.state.selected_tag.clone();
                self.paste_entry(owner, tag);
            }
            80..=82 => {
                p.tab = (hit - 80) as usize;
                p.offset = [0.; 2];
            }
            83 | 84 => {
                p.store_field(&self.text);
                p.state.description = hit == 84;
                let v = if p.state.description {
                    &p.state.draft.desc
                } else {
                    &p.state.draft.title
                };
                let n = v.encode_utf16().count();
                let v = v.clone();
                self.edit(v, n, n, -1, -1);
                return 14;
            }
            88 => {
                if let Some((id, false, _)) = p.state.warning.take() {
                    self.remove_entry(id)
                }
            }
            89 => {
                p.state.warning = None;
                p.state.menu = None
            }
            500..=527 | 4100..=4499 => {
                if p.tab == 0 {
                    g.group = (hit - 500) as usize
                } else {
                    p.scope = if hit >= 4100 {
                        (hit - 4100 + 28) as usize
                    } else {
                        (hit - 500) as usize
                    }
                }
                p.offset[1] = 0.
            }
            _ => return self.object_action(hit),
        }
        self.refresh_picker();
        1
    }
    fn leave_tag(&mut self) {
        let state = &mut self.demo.graph.picker.state;
        state.adding_tag = false;
        let v = if state.description {
            &state.draft.desc
        } else {
            &state.draft.title
        };
        let n = v.encode_utf16().count();
        let v = v.clone();
        self.edit(v, n, n, -1, -1)
    }
    fn edit_entry(&mut self) -> i32 {
        let p = &mut self.demo.graph.picker;
        p.creating = true;
        p.state.description = false;
        p.state.query = self.text.clone();
        p.state.saved_offset = p.offset;
        let value = p.state.draft.title.clone();
        let n = value.encode_utf16().count();
        self.edit(value, 0, n, -1, -1);
        14
    }
    fn save_entry(&mut self, mut e: Entry) {
        let sh = &mut self.picker_shared;
        if e.id == 0 {
            e.id = sh.id();
            if !e.var {
                if e.owner == 0 {
                    sh.roots.push(e.id);
                    self.tasks.push((e.title.clone(), false))
                } else {
                    let mut doc = Graph::default();
                    doc.add(Action::from_def(index("CUSTOM_START")));
                    let mut end = Action::from_def(index("CUSTOM_END"));
                    end.pos = [0, 30];
                    doc.add(end);
                    doc.clear();
                    sh.children.insert(e.id, doc);
                }
            }
            sh.objects.insert(0, e)
        } else if let Some(old) = sh.objects.iter_mut().find(|old| old.id == e.id) {
            if let Some(i) = sh.roots.iter().position(|id| *id == e.id) {
                self.tasks[i].0.clone_from(&e.title)
            }
            *old = e;
        }
        self.refresh_picker()
    }
    fn object_action(&mut self, hit: i32) -> i32 {
        let p = &mut self.demo.graph.picker;
        if let Some((i, role)) = p.state.menu.take() {
            let mut e = p.items[i].clone();
            let n = (hit - 4000) as usize;
            match role {
                4 if n < TYPES.len() => {
                    e.key = n;
                    if n == 19 {
                        e.form = 0
                    }
                }
                5 if n < 3 && e.key != 19 && n != e.form => {
                    e.form = n;
                    e.value = e.key
                }
                6 if n < TYPES.len() => e.value = n,
                _ => return 1,
            }
            self.save_entry(e);
            return 1;
        }
        if hit < 5000 {
            return 0;
        }
        let i = p.row_index((hit - 5000) as usize / 7);
        let role = (hit - 5000) as usize % 7;
        let Some(mut e) = p.items.get(i).cloned() else {
            return 0;
        };
        match role {
            0 => {
                p.state.draft = e;
                return self.edit_entry();
            }
            1 => {
                e.title.push_str("_复制");
                self.snapshot_entry(e)
            }
            2 if !e.protected => {
                if !p.armed(e.id) {
                    p.state.armed = Some((e.id, Instant::now()));
                    return 17;
                }
                p.state.armed = None;
                let uses = self.usages(e.id);
                if !uses.is_empty() {
                    self.demo.graph.picker.state.warning = Some((e.id, e.var, uses));
                    return 1;
                }
                self.remove_entry(e.id)
            }
            3 => return self.enter_task(e.id),
            4..=6 => p.state.menu = Some((i, role)),
            _ => return 0,
        }
        self.refresh_picker();
        1
    }
}
impl Picker {
    pub(super) fn row_index(&self, slot: usize) -> usize {
        self.state.rows.borrow().get(slot).copied().unwrap_or(slot)
    }
    fn store_field(&mut self, text: &str) {
        if self.state.description {
            self.state.draft.desc = text.into()
        } else {
            self.state.draft.title = text.into()
        }
    }
    fn armed(&self, id: u64) -> bool {
        self.state
            .armed
            .is_some_and(|(key, t)| key == id && t.elapsed() < Duration::from_millis(1500))
    }
}

const FORMS: [&str; 3] = ["单独", "列表", "字典"];
// 顺序取自 PinInfo 中 customAble 的注册项。
const TYPES: [(&str, &str); 20] = [
    ("文本", "PinString"),
    ("铃声", "PinRingtoneString"),
    ("文件内容", "PinFileContentString"),
    ("单行文本", "PinSingleLineString"),
    ("控件身份", "PinNodePathString"),
    ("控件路径", "PinNodePathTextString"),
    ("单选", "PinSingleSelect"),
    ("数值", "PinDouble"),
    ("日期", "PinDate"),
    ("时间", "PinTime"),
    ("条件", "PinBoolean"),
    ("数值区域", "PinValueArea"),
    ("位置", "PinPoint"),
    ("区域", "PinArea"),
    ("手势", "PinTouchPath"),
    ("控件", "PinNode"),
    ("图片", "PinImage"),
    ("颜色", "PinColor"),
    ("应用或界面", "PinApplication"),
    ("应用列表", "PinApplications"),
];
impl Entry {
    // 变量类型取真实针脚定义，保留卡片自身可见性条件和槽位。
    pub(super) fn action(&self, source: Option<&Pin>) -> Option<Action> {
        if !self.usable {
            return None;
        }
        let mut a = Action::from_def(index(if self.var {
            "GET_OR_SET_VARIABLE"
        } else {
            "EXECUTE_TASK"
        }));
        a.reference = Some(self.id);
        let m = a.model.as_mut()?;
        let global = if self.owner == 0 { "🌍 " } else { "" };
        if self.var {
            let (name, class) = match self.form {
                1 => ("列表", "PinList"),
                2 => ("字典", "PinMap"),
                _ => TYPES[self.key],
            };
            let proto = CAT
                .cards
                .iter()
                .flat_map(|c| &c.pins)
                .filter(|v| v.class() == class)
                .min_by_key(|v| {
                    !v.kind.ends_with("/NORMAL") && !v.kind.ends_with("/MULTI_APP_WITH_ACTIVITY")
                })?;
            m.title = format!("{}变量-{}{}", name, global, self.title);
            for p in &mut m.pins {
                if p.title == "示例文本" {
                    // 快照在“设置”模式采集，获取针脚默认隐藏，但切换后必须支持接线。
                    p.link = true;
                    p.title.clone_from(&self.title);
                    p.kind.clone_from(&proto.kind);
                    p.color = proto.color;
                    p.value = match class {
                        "PinBoolean" => "false",
                        "PinDouble" => "0",
                        _ => "",
                    }
                    .into();
                } else if p.title == "设置/获取" {
                    if let Some(src) = source {
                        p.value = (!src.out).to_string()
                    }
                }
            }
        } else {
            m.title = format!("{}{}", global, self.title);
            m.pins.first_mut()?.value = self.title.clone();
            m.pins.extend_from_slice(&self.params)
        }
        if let Some(src) = source {
            // SelectActionByPinDialog 按触摸值类型列候选；点击后才根据实际方向和模式选槽。
            let takes = |from: &Pin, to: &Pin| {
                CAT.links
                    .get(&from.kind)
                    .is_some_and(|v| v.contains(&to.kind))
            };
            let candidate = if self.var {
                let value = &m.pins[3];
                src.vertical
                    || if src.class() == "PinSingleSelect" {
                        value.class() == src.class() && src.options == value.options
                    } else {
                        takes(value, src)
                    }
            } else {
                // 调用卡里的方向已经反转。原版筛选用自定义开始、结束卡的原方向。
                self.params
                    .iter()
                    .any(|v| v.link && if v.out { takes(src, v) } else { takes(v, src) })
            };
            if !candidate {
                return None;
            }
        }
        Some(a)
    }
    fn read_params(&mut self, doc: Option<&Graph>) {
        self.params.clear();
        let Some(g) = doc else {
            self.usable = false;
            return;
        };
        for id in ["CUSTOM_START", "CUSTOM_END"] {
            let Some(m) = g
                .cards
                .values()
                .find(|a| a.definition().id == id)
                .and_then(|a| a.model.as_ref())
            else {
                if id == "CUSTOM_START" {
                    self.usable = false
                }
                continue;
            };
            for src in &m.pins {
                if src.title == "实时模式" || src.class() == "PinAdd" {
                    continue;
                }
                let mut pin = src.clone();
                pin.out = !pin.out;
                // 参数编辑页的控件宽度和槽位方向不能沿用到调用卡。
                if !pin.vertical {
                    pin.frame.clear();
                    pin.slot.clear();
                    pin.label.clear();
                    pin.widget.clear();
                    pin.remove.clear();
                    pin.copy.clear();
                }
                pin.dynamic = false;
                pin.uid = 1 + self.params.len() as i32;
                pin.origin = usize::MAX;
                self.params.push(pin)
            }
        }
    }
}
impl Runtime {
    // 子任务保留父画布、视角和撤销栈，返回时恢复。
    pub(crate) fn enter_task(&mut self, id: u64) -> i32 {
        let sh = &mut self.picker_shared;
        if id == sh.active || sh.parents.iter().any(|p| p.0 == id) {
            return 0;
        }
        let graph = if let Some(i) = sh.roots.iter().position(|n| *n == id) {
            self.documents.remove(&i).unwrap_or_default()
        } else if let Some(g) = sh.children.remove(&id) {
            g
        } else {
            return 0;
        };
        let mut prev = std::mem::replace(&mut self.demo.graph, graph);
        prev.popup = 0;
        prev.source = None;
        prev.pending_move = None;
        prev.place = None;
        prev.picker.close();
        sh.parents.push((sh.active, prev, self.pan, self.zoom));
        sh.active = id;
        self.pan = [0.; 2];
        self.zoom = 1.;
        self.refresh_picker();
        16
    }
    fn remove_entry(&mut self, id: u64) {
        let sh = &mut self.picker_shared;
        if let Some(i) = sh.roots.iter().position(|n| *n == id) {
            if i == self.current {
                return;
            }
            self.tasks.remove(i);
            sh.roots.remove(i);
            if self.current > i {
                self.current -= 1
            }
            self.documents = std::mem::take(&mut self.documents)
                .into_iter()
                .filter(|(k, _)| *k != i)
                .map(|(k, g)| (if k > i { k - 1 } else { k }, g))
                .collect();
        }
        let mut ids = vec![id];
        while let Some(i) = ids.pop() {
            ids.extend(sh.objects.iter().filter(|e| e.owner == i).map(|e| e.id));
            sh.children.remove(&i);
            sh.objects.retain(|e| e.id != i)
        }
    }
}

#[derive(Clone, Copy)]
pub(super) struct Colors {
    pub bg: u32,
    pub surface: u32,
    pub tonal: u32,
    pub primary: u32,
    pub ink: u32,
    pub sub: u32,
}
impl Picker {
    pub(super) fn can_paste(&self) -> bool {
        self.state
            .clipboard
            .as_ref()
            .is_some_and(|e| e.var == (self.tab == 2))
    }
    pub(super) fn draw_edit(&self, s: &mut Scene, w: f32, h: f32, input: &str, c: Colors) {
        let e = &self.state.draft;
        let name = match (e.var, e.id == 0) {
            (false, true) => "添加任务",
            (false, false) => "编辑任务",
            (true, true) => "添加变量",
            (true, false) => "编辑变量",
        };
        let width = (w - 32.).min(480.);
        let x = (w - width) * 0.5;
        if self.state.adding_tag {
            let y = ((h - 168.) / 2.).max(0.);
            s.nodes.clear();
            s.node(86, rect(0., 0., w, h), "取消", false);
            let panel = rect(x, y, width, 168.);
            s.fill(panel, 24., c.surface);
            s.node(90, panel, "添加标签", false);
            title(
                s,
                rect(x + 20., y + 8., width - 40., 38.),
                c.ink,
                18.,
                "添加标签",
            );
            let b = rect(x + 16., y + 48., width - 32., 48.);
            s.fill(b, 12., c.tonal);
            title(s, rect(b.x + 12., b.y, b.w - 24., b.h), c.ink, 15., input);
            s.node(EDIT, b, "标签", true);
            for (i, label) in ["取消", "确定"].iter().enumerate() {
                s.button(
                    86 + i as i32,
                    rect(x + width - 172. + 80. * i as f32, y + 108., 76., 44.),
                    label,
                    c.surface,
                    c.primary,
                    14.,
                    false,
                )
            }
            return;
        }
        let mut chips = vec![];
        let mut dx = 16.;
        let mut dy = 198.;
        for tag in &self.state.tags {
            let tw = (tag.chars().count() as f32 * 14. + 26.).min(width - 32.);
            if dx + tw > width - 16. {
                dx = 16.;
                dy += 38.
            }
            chips.push(rect(dx, dy, tw, 34.));
            dx += tw + 4.;
        }
        let height = (dy + 66. + if chips.is_empty() { 0. } else { 38. }).min(h);
        let y = ((h - height) * 0.5).max(0.);
        let panel = rect(x, y, width, height);
        s.nodes.clear();
        s.node(77, rect(0., 0., w, h), "取消", false);
        s.fill(panel, 26., c.surface);
        s.node(90, panel, name, false);
        title(s, rect(x + 20., y + 8., width - 40., 38.), c.ink, 18., name);
        for (i, (hint, value)) in [("标题", &e.title), ("描述", &e.desc)].iter().enumerate() {
            let focused = self.state.description == (i == 1);
            let text = if focused { input } else { value.as_str() };
            let b = rect(x + 16., y + 50. + i as f32 * 56., width - 32., 48.);
            s.fill(b, 12., if focused { c.tonal } else { c.bg });
            title(
                s,
                rect(b.x + 12., b.y, b.w - 24., b.h),
                if text.is_empty() { c.sub } else { c.ink },
                15.,
                if text.is_empty() { hint } else { text },
            );
            s.node(if focused { EDIT } else { 83 + i as i32 }, b, hint, focused)
        }
        title(s, rect(x + 18., y + 158., 50., 36.), c.ink, 14., "标签");
        let add = rect(x + width - 56., y + 158., 36., 36.);
        s.label(add, -20., c.primary, "add");
        s.node(85, add, "添加标签", false);
        for (i, mut b) in chips.into_iter().enumerate() {
            if b.y + b.h > height - 54. {
                break;
            }
            b.x += x;
            b.y += y;
            let tag = &self.state.tags[i];
            let selected = e.tags.contains(tag);
            s.button(
                4500 + i as i32,
                b,
                tag,
                if selected { c.tonal } else { c.bg },
                c.primary,
                14.,
                selected,
            )
        }
        for (i, label) in ["取消", "确定"].iter().enumerate() {
            s.button(
                77 + i as i32,
                rect(
                    x + width - 172. + 80. * i as f32,
                    y + height - 54.,
                    76.,
                    44.,
                ),
                label,
                c.surface,
                c.primary,
                14.,
                false,
            )
        }
    }
    pub(super) fn draw_types(&self, s: &mut Scene, w: f32, h: f32, c: Colors) {
        if let Some((_, var, uses)) = &self.state.warning {
            let w2 = (w - 40.).min(420.);
            let h2 = (164. + uses.len() as f32 * 28.).min(h);
            let x = (w - w2) * 0.5;
            let y = (h - h2) * 0.5;
            s.nodes.clear();
            s.node(89, rect(0., 0., w, h), "取消", false);
            let b = rect(x, y, w2, h2);
            s.fill(b, 24., c.surface);
            s.node(90, b, "删除", false);
            title(s, rect(x + 24., y + 12., w2 - 48., 36.), c.ink, 20., "删除");
            let message = if *var {
                "引用了此变量"
            } else {
                "调用了此任务"
            };
            title(
                s,
                rect(x + 24., y + 54., w2 - 48., 34.),
                c.ink,
                14.,
                &format!("有{}个任务{}，分别是：", uses.len(), message),
            );
            for (i, t) in uses.iter().enumerate() {
                let yy = y + 90. + i as f32 * 28.;
                if yy + 28. > y + h2 - 56. {
                    break;
                }
                title(s, rect(x + 24., yy, w2 - 48., 28.), c.sub, 14., t);
            }
            s.button(
                89,
                rect(x + w2 - 94., y + h2 - 52., 74., 40.),
                "确定",
                c.surface,
                c.primary,
                14.,
                false,
            );
            if !*var {
                s.button(
                    88,
                    rect(x + w2 - 196., y + h2 - 52., 98., 40.),
                    "强制删除",
                    c.surface,
                    c.primary,
                    14.,
                    false,
                )
            }
            return;
        }
        let Some((i, role)) = self.state.menu else {
            return;
        };
        let e = &self.items[i];
        let selected = match role {
            4 => e.key,
            5 => e.form,
            _ => e.value,
        };
        let count = if role == 5 { 3 } else { TYPES.len() };
        let lines = (((h - 40.) / 42.).floor() as usize).clamp(1, count);
        let columns = count.div_ceil(lines);
        let width = ((w - 32.) / columns as f32).min(144.);
        let x = (w - columns as f32 * width) * 0.5;
        let y = (h - lines as f32 * 42.) * 0.5;
        s.nodes.clear();
        s.node(89, rect(0., 0., w, h), "取消", false);
        s.fill(
            rect(
                x - 8.,
                y - 8.,
                columns as f32 * width + 16.,
                lines as f32 * 42. + 16.,
            ),
            18.,
            c.bg,
        );
        for j in 0..count {
            let b = rect(
                x + (j / lines) as f32 * width,
                y + (j % lines) as f32 * 42.,
                width - 2.,
                40.,
            );
            let label = if role == 5 { FORMS[j] } else { TYPES[j].0 };
            s.button(
                4000 + j as i32,
                b,
                label,
                if j == selected { c.tonal } else { c.bg },
                c.ink,
                14.,
                j == selected,
            );
        }
    }
}
impl Graph {
    // 自有、全局、上级和子级任务按同一瀑布流排列，搜索合并当前页的所有分组。
    pub(super) fn draw_objects(&self, s: &mut Scene, area: Rect, q: &str, c: Colors) {
        let p = &self.picker;
        let source = self.source.and_then(|k| self.port(k));
        let unit = (area.w / 2.).max(42.);
        let mut ys = [0f32; 2];
        let mut cards = vec![];
        for (i, e) in p.items.iter().enumerate() {
            let in_group = if let Some(tag) = &p.state.selected_tag {
                (e.owner == 0 || e.owner == p.sections[0].0) && e.tags.contains(tag)
            } else {
                e.owner == p.state.owner
                    || (source.is_some() && !e.var && e.id == p.state.owner && p.scope > 1)
            };
            if (q.is_empty() && !in_group) || !matches(&e.title, "", q) {
                continue;
            }
            let col = usize::from(ys[0] > ys[1]);
            let desc = wrap(&e.desc, unit - 24., 12.);
            let labels = wrap(&e.title, unit - 54., 14.);
            let head = (labels.len().min(2) as f32 * 20.).max(36.);
            let height = head + desc.len() as f32 * 17. + if e.var { 92. } else { 52. };
            let b = rect(area.x + unit * col as f32, ys[col], unit - 8., height);
            ys[col] += height + 8.;
            cards.push((i, b, head, labels, desc))
        }
        let scroll = p.offset_for(1, ys[0].max(ys[1]) + 128. - area.h);
        let mut visible = p.state.rows.borrow_mut();
        visible.clear();
        for (i, mut b, head, labels, desc) in cards {
            b.y += area.y - scroll;
            let Some(clip) = b.clip(area) else { continue };
            let e = &p.items[i];
            // 仅为可见行分配编号，避免长列表越过卡片命中编号起点。
            let slot = if p.items.len() > 714 {
                visible.push(i);
                visible.len() - 1
            } else {
                i
            };
            let id = 5000 + slot as i32 * 7;
            s.fill(clip, 16., c.tonal);
            if e.usable {
                s.node(2000 + slot as i32, clip, &e.title, false)
            }
            if b.y >= area.y {
                s.label(
                    rect(b.x + b.w - 44., b.y + 8., 36., 36.),
                    -24.,
                    if s.dark { 0x414141 } else { 0xdcdcdc },
                    if e.owner == 0 {
                        "icon_globe"
                    } else if e.var {
                        "icon_note_stack"
                    } else {
                        "icon_assignment"
                    },
                );
                for (n, line) in labels.iter().take(2).enumerate() {
                    title(
                        s,
                        rect(b.x + 8., b.y + 6. + 20. * n as f32, b.w - 46., 20.),
                        if e.usable { c.ink } else { c.sub },
                        14.,
                        line,
                    )
                }
                if !e.var {
                    let btn = rect(b.x + b.w - 38., b.y + 2., 36., 36.);
                    s.label(btn, -20., c.primary, "icon_settings");
                    s.node(id + 3, btn, "任务设置", false)
                }
            }
            let mut y = b.y + head + 4.;
            for line in desc {
                if y >= area.y {
                    title(s, rect(b.x + 8., y, b.w - 16., 17.), c.sub, 12., &line)
                }
                y += 17.;
            }
            if e.var {
                if y >= area.y {
                    let width = if e.form == 2 {
                        (b.w - 42.) / 2.
                    } else {
                        b.w - 42.
                    };
                    s.button(
                        id + 4,
                        rect(b.x + 4., y, width, 34.),
                        TYPES[e.key].0,
                        c.surface,
                        c.primary,
                        12.,
                        false,
                    );
                    let btn = rect(b.x + 5. + width, y, 32., 34.);
                    s.fill(btn, 14., c.surface);
                    s.label(
                        btn,
                        -18.,
                        c.primary,
                        ["icon_variables", "icon_data_array", "icon_map"][e.form],
                    );
                    s.node(id + 5, btn, FORMS[e.form], false);
                    if e.form == 2 {
                        s.button(
                            id + 6,
                            rect(btn.x + 33., y, width, 34.),
                            TYPES[e.value].0,
                            c.surface,
                            c.primary,
                            12.,
                            false,
                        )
                    }
                }
                y += 40.;
            }
            if y < area.y {
                continue;
            }
            let size = ((b.w - 8.) / 3.).min(40.);
            for (r, (icon, name)) in [
                ("edit", "编辑"),
                ("content_copy", "复制"),
                ("delete", "删除"),
            ]
            .iter()
            .enumerate()
            {
                if r == 2 && e.protected {
                    continue;
                }
                let x = if r == 2 {
                    b.x + b.w - size - 4.
                } else {
                    b.x + 4. + size * r as f32
                };
                let btn = rect(x, y, size, 40.);
                let armed = r == 2 && p.armed(e.id);
                s.fill(btn, 18., if armed { 0xba1a1a } else { c.surface });
                s.label(btn, -18., if armed { 0xffffff } else { c.primary }, icon);
                s.node(
                    id + r as i32,
                    btn,
                    if armed { "确认删除" } else { name },
                    armed,
                )
            }
        }
    }
}

// 拷贝整棵任务子树，并把副本内部引用指向新对象，外部引用保持不变。
impl Runtime {
    // 批量关联运行屏幕时只编辑目标任务的配置，不切换当前蓝图。
    pub(crate) fn document_mut(&mut self, id: u64) -> Option<&mut Graph> {
        let sh = &mut self.picker_shared;
        if sh.active == id {
            Some(&mut self.demo.graph)
        } else if let Some((_, g, _, _)) = sh.parents.iter_mut().find(|v| v.0 == id) {
            Some(g)
        } else if let Some(i) = sh.roots.iter().position(|n| *n == id) {
            let graph = self.documents.entry(i).or_default();
            graph.task_id = id;
            Some(graph)
        } else {
            sh.children.get_mut(&id)
        }
    }
    pub(crate) fn document(&self, id: u64) -> Option<&Graph> {
        let sh = &self.picker_shared;
        if sh.active == id {
            Some(&self.demo.graph)
        } else if let Some((_, g, _, _)) = sh.parents.iter().find(|v| v.0 == id) {
            Some(g)
        } else if let Some(i) = sh.roots.iter().position(|n| *n == id) {
            self.documents.get(&i)
        } else {
            sh.children.get(&id)
        }
    }
    fn snapshot_entry(&mut self, e: Entry) {
        let mut work = vec![e.clone()];
        let mut copy = vec![];
        while let Some(obj) = work.pop() {
            let doc = if obj.var {
                None
            } else {
                work.extend(
                    self.picker_shared
                        .objects
                        .iter()
                        .filter(|v| v.owner == obj.id)
                        .cloned(),
                );
                Some(
                    self.document(obj.id)
                        .map(Graph::copy_document)
                        .unwrap_or_default(),
                )
            };
            copy.push((obj, doc));
        }
        self.picker_shared.snapshot = copy;
        self.picker_shared.clipboard = Some(e)
    }
    fn paste_entry(&mut self, owner: u64, tag: Option<String>) {
        let sh = &mut self.picker_shared;
        let Some(original) = sh.clipboard.take() else {
            return;
        };
        let snapshot = std::mem::take(&mut sh.snapshot);
        let remap: HashMap<_, _> = snapshot.iter().map(|(e, _)| (e.id, sh.id())).collect();
        for (mut e, doc) in snapshot.into_iter().rev() {
            e.owner = if e.id == original.id {
                if let Some(t) = &tag {
                    e.tags = vec![t.clone()]
                }
                owner
            } else {
                remap[&e.owner]
            };
            e.id = remap[&e.id];
            if let Some(mut g) = doc {
                for a in g.cards.values_mut() {
                    if let Some(new) = a.reference.and_then(|id| remap.get(&id)) {
                        a.reference = Some(*new)
                    }
                }
                if e.owner == 0 {
                    let i = sh.roots.len();
                    sh.roots.push(e.id);
                    self.tasks.push((e.title.clone(), false));
                    self.documents.insert(i, g);
                } else {
                    sh.children.insert(e.id, g);
                }
            }
            sh.objects.insert(0, e)
        }
    }
    fn usages(&self, id: u64) -> Vec<String> {
        self.picker_shared
            .objects
            .iter()
            .filter(|e| {
                !e.var
                    && self
                        .document(e.id)
                        .is_some_and(|g| g.cards.values().any(|a| a.reference == Some(id)))
            })
            .map(|e| e.title.clone())
            .collect()
    }
}
// 同步已有变量卡的显示名、类型和任务入口，不覆盖已编辑的值和连线。
fn sync_references(g: &mut Graph, items: &[Entry]) {
    for a in g.cards.values_mut() {
        if let Some(m) = a.model.as_mut() {
            for p in &mut m.pins {
                if let Some(id) = p.object_id {
                    p.value = items
                        .iter()
                        .find(|e| e.id == id)
                        .map(|e| e.title.clone())
                        .unwrap_or_default();
                }
            }
        }
        let Some(id) = a.reference else { continue };
        let Some(e) = items.iter().find(|e| e.id == id) else {
            continue;
        };
        let Some(mut fresh) = e.action(None).and_then(|v| v.model) else {
            continue;
        };
        let Some(old) = &a.model else { continue };
        for p in &mut fresh.pins {
            if let Some(prev) = old.pins.iter().find(|v| v.uid == p.uid && v.kind == p.kind) {
                if p.class() != "PinTaskString" {
                    let title = p.title.clone();
                    *p = prev.clone();
                    p.title = title;
                }
            }
        }
        a.model = Some(fresh);
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    fn editor(tab: i32) -> Runtime {
        let mut rt = Runtime::default();
        rt.tasks.push(("根任务".into(), false));
        rt.demo.graph.popup = 45;
        rt.picker_action(tab);
        rt
    }
    fn create(rt: &mut Runtime, title: &str) {
        assert_eq!(rt.picker_action(76), 14);
        rt.text = title.into();
        assert_eq!(rt.picker_action(78), 16);
    }
    #[test]
    fn variable_modes_and_identity() {
        let mut rt = editor(82);
        create(&mut rt, "状态");
        let id = rt.demo.graph.picker.items[0].id;
        for (n, (_, class)) in TYPES.iter().enumerate() {
            rt.picker_action(5004);
            rt.picker_action(4000 + n as i32);
            let e = &rt.demo.graph.picker.items[0];
            let a = e.action(None).unwrap();
            assert_eq!(a.reference, Some(id));
            assert_eq!(a.model.unwrap().pins[3].class(), *class);
        }
        rt.picker_action(5004);
        rt.picker_action(4000);
        rt.picker_action(5005);
        rt.picker_action(4002);
        rt.picker_action(5006);
        rt.picker_action(4007);
        let e = &rt.demo.graph.picker.items[0];
        assert_eq!((e.form, e.key, e.value), (2, 0, 7));
        assert_eq!(
            e.action(None).unwrap().model.unwrap().pins[3].class(),
            "PinMap"
        );
        rt.picker_action(5001);
        rt.picker_action(501);
        rt.picker_action(79);
        let pasted = &rt.demo.graph.picker.items[0];
        assert_eq!(pasted.owner, 0);
        assert_ne!(pasted.id, id);
        assert_eq!(pasted.title, "状态_复制");
        assert_eq!(rt.picker_action(5002), 17);
        rt.picker_action(5002);
        assert_eq!(rt.demo.graph.picker.items[0].id, id);
    }
    #[test]
    fn task_params_and_return() {
        let mut rt = editor(81);
        create(&mut rt, "登录");
        let e = &rt.demo.graph.picker.items[0];
        let id = e.id;
        let a = e.action(None).unwrap();
        assert_eq!(a.reference, Some(id));
        let m = a.model.unwrap();
        assert_eq!(m.pins.len(), 3);
        assert!(!m.pins[1].out && m.pins[2].out);
        rt.picker_action(5003);
        assert_eq!(rt.demo.graph.cards.len(), 2);
        assert_eq!(rt.demo.graph.cards[&1].pos, [0, 30]);
        rt.demo.graph.add(Action::new(false, [0, 10]));
        assert!(rt.picker_return());
        assert_eq!(rt.demo.graph.cards.len(), 0);
        rt.enter_task(id);
        assert_eq!(rt.demo.graph.cards.len(), 3);
    }
    #[test]
    fn copy_remaps_child_references_and_blocks_variable_deletion() {
        let mut rt = editor(81);
        create(&mut rt, "子任务");
        rt.picker_action(5003);
        rt.picker_action(82);
        create(&mut rt, "自有变量");
        let var = &rt.demo.graph.picker.items[0];
        let old = var.id;
        rt.demo.graph.add(var.action(None).unwrap());
        rt.picker_action(5002);
        rt.picker_action(5002);
        assert!(rt.demo.graph.picker.state.warning.is_some());
        rt.picker_action(89);
        rt.picker_return();
        rt.picker_action(5001);
        rt.picker_action(79);
        assert_eq!(rt.demo.graph.picker.items[0].title, "子任务_复制");
        rt.picker_action(5003);
        rt.picker_action(82);
        let new_id = rt.demo.graph.picker.items[0].id;
        assert_ne!(old, new_id);
        assert_eq!(rt.demo.graph.cards[&2].reference, Some(new_id));
        rt.picker_action(5000);
        rt.text = "更名".into();
        rt.picker_action(78);
        assert_eq!(rt.demo.graph.cards[&2].title(), "文本变量-更名");
    }
    #[test]
    fn tags_group_both_scopes_and_preserve_input() {
        let mut rt = editor(82);
        for scope in [500, 501] {
            rt.picker_action(scope);
            rt.picker_action(76);
            rt.text = "测试".into();
            rt.picker_action(85);
            rt.text = "分类".into();
            rt.picker_action(87);
            assert_eq!(rt.text, "测试");
            rt.picker_action(78);
        }
        rt.picker_action(502);
        let p = &rt.demo.graph.picker;
        assert_eq!(p.state.selected_tag.as_deref(), Some("分类"));
        assert_eq!(p.items.len(), 2);
        assert_eq!(p.state.tags.len(), 1);
    }
    #[test]
    fn variable_wire_filters_modes_connects_and_undoes() {
        for (origin, other, is_get) in [(OUTPUT, 0, false), (field(0, SLOT), 4, true)] {
            let mut rt = editor(82);
            create(&mut rt, "文本变量");
            rt.demo.graph.add(Action::new(false, [0, 0]));
            let from = key(0, origin);
            let scene = drop_and_draw(&mut rt, from);
            assert!(scene.nodes.iter().any(|n| n.id == 2000));
            let g = &mut rt.demo.graph;
            let pos = g.place.unwrap();
            assert!(g.choose(2000, &scene, [0.; 2], 1.));
            assert_eq!(g.cards[&1].pos, pos);
            assert_eq!(g.opposite(from), vec![key(1, field(other, SLOT))]);
            let m = g.cards[&1].model.as_ref().unwrap();
            assert_eq!(m.pins[2].value, is_get.to_string());
            assert!(m
                .layout(2, 0., &[])
                .rows
                .iter()
                .any(|(i, _)| *i == other as usize));
            assert_eq!(g.popup, 0);
            assert!(g.source.is_none());
            g.history(false);
            assert!(g.pairs().is_empty());
            assert_eq!(g.cards.len(), 2);
            g.history(false);
            assert_eq!(g.cards.len(), 1);
            g.history(true);
            g.history(true);
            assert_eq!(g.opposite(from), vec![key(1, field(other, SLOT))]);
        }
    }
    // 用实际拖线落点、渲染命中编号和选择器点击路径检验双向自动接线。
    fn drop_and_draw(rt: &mut Runtime, from: i32) -> Scene {
        let mut scene = Scene {
            graph: rect(0., 0., 400., 760.),
            ..Default::default()
        };
        let g = &mut rt.demo.graph;
        g.wire = Some((from, [0., 0.]));
        g.drop_wire(&scene, 195., 280., [0.; 2], 1.);
        assert_eq!(g.popup, 45);
        rt.refresh_picker();
        super::super::draw(&rt.demo.graph, &mut scene, 400., 760., "", 0, 0, 0, 0, 0, 0);
        scene
    }
    #[test]
    fn task_wire_filters_and_syncs_return_params() {
        let mut rt = editor(81);
        create(&mut rt, "登录");
        let id = rt.demo.graph.picker.items[0].id;
        rt.demo.graph.add(Action::new(false, [0, 0]));
        let from = key(0, field(0, SLOT));
        let scene = drop_and_draw(&mut rt, from);
        assert!(!scene.nodes.iter().any(|n| n.id == 2000));
        assert!(!rt.demo.graph.choose(2000, &scene, [0.; 2], 1.));
        let scene = drop_and_draw(&mut rt, key(0, OUTPUT));
        assert!(rt.demo.graph.choose(2000, &scene, [0.; 2], 1.));
        assert_eq!(
            rt.demo.graph.opposite(key(0, OUTPUT)),
            vec![key(1, field(1, SLOT))]
        );
        rt.enter_task(id);
        rt.demo.graph.special_click(key(1, 21));
        rt.picker_return();
        let scene = drop_and_draw(&mut rt, from);
        assert!(scene.nodes.iter().any(|n| n.id == 2000));
        assert!(rt.demo.graph.choose(2000, &scene, [0.; 2], 1.));
        assert_eq!(rt.demo.graph.opposite(from), vec![key(2, field(3, SLOT))]);
        // 子任务新增返回值后，代码往返必须保持调用槽位和跨方向连线。
        let pairs = rt.demo.graph.pairs();
        let code = rt.task_dump().unwrap();
        rt.task_apply(&code).unwrap();
        assert_eq!(rt.demo.graph.pairs(), pairs);
        assert_eq!(rt.demo.graph.cards[&2].reference, Some(id));
    }
    #[test]
    fn data_output_sets_variable_and_rejects_wrong_type() {
        let mut rt = editor(82);
        create(&mut rt, "条件");
        rt.picker_action(5004);
        rt.picker_action(4010);
        create(&mut rt, "图片");
        rt.picker_action(5004);
        rt.picker_action(4016);
        rt.demo
            .graph
            .add(Action::from_def(index("CHECK_CAPTURE_READY")));
        let from = key(0, field(0, SLOT));
        let scene = drop_and_draw(&mut rt, from);
        assert!(scene
            .nodes
            .iter()
            .any(|n| n.id == 2000 && n.title == "条件"));
        assert!(!scene
            .nodes
            .iter()
            .any(|n| n.id >= 2000 && n.title == "图片"));
        assert!(rt.demo.graph.choose(2000, &scene, [0.; 2], 1.));
        assert_eq!(rt.demo.graph.opposite(from), vec![key(1, field(3, SLOT))]);
        assert_eq!(
            rt.demo.graph.cards[&1].model.as_ref().unwrap().pins[2].value,
            "false"
        );
    }
    #[test]
    fn input_execute_lists_variable_and_keeps_get_mode() {
        let mut rt = editor(82);
        create(&mut rt, "变量");
        rt.demo.graph.add(Action::new(false, [0, 0]));
        let scene = drop_and_draw(&mut rt, key(0, INPUT));
        assert!(scene.nodes.iter().any(|n| n.id == 2000));
        assert!(rt.demo.graph.choose(2000, &scene, [0.; 2], 1.));
        assert_eq!(
            rt.demo.graph.cards[&1].model.as_ref().unwrap().pins[2].value,
            "true"
        );
        assert!(rt.demo.graph.pairs().is_empty());
    }
    #[test]
    fn editing_and_back_restore_search_and_scroll() {
        let mut rt = editor(82);
        rt.page = 4;
        create(&mut rt, "状态🌍");
        rt.picker_action(75);
        rt.edit("状态".into(), 2, 2, -1, -1);
        rt.demo.graph.picker.offset = [0., 46.];
        rt.picker_action(5000);
        assert_eq!(rt.selection, [0, 4]);
        rt.picker_action(84);
        rt.text = "描述".into();
        rt.picker_action(85);
        rt.text = "尚未提交".into();
        assert!(rt.picker_back());
        assert_eq!(rt.text, "描述");
        assert!(rt.picker_back());
        assert_eq!(rt.text, "状态");
        assert_eq!(rt.demo.graph.picker.offset, [0., 46.]);
        assert!(rt.demo.graph.picker.items[0].desc.is_empty());
    }
    #[test]
    fn scroll_clamps_to_measured_bounds() {
        let mut rt = editor(80);
        let g = &mut rt.demo.graph;
        super::super::draw(g, &mut Scene::default(), 400., 750., "", 0, 0, 0, 0, 0, 0);
        g.picker.scroll(0, 10000.);
        let y = g.picker.offset[0];
        assert!(y > 0. && y < 28. * 44.);
        g.picker.scroll(0, -5.);
        assert_eq!(g.picker.offset[0], y - 5.);
    }
}

#[path = "task_code.rs"]
mod task_code;
#[cfg(any(test, target_os = "android"))]
pub(crate) use task_code::action_template;
