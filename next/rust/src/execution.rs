//! 蓝图运行副本。每次只让工作线程推进一小段，等待时不持有 UI 锁。
use super::*;
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use std::time::Duration;
mod branches;
mod collections;
mod files;
pub(crate) mod platform;
mod sync;
mod tasks;
mod values;
use values::*;
#[derive(Default)]
pub(crate) struct Execution {
    pub(crate) saved: HashMap<u64, String>,
    serial: u64,
    last: Option<Instant>,
    jobs: HashMap<u64, Job>,
    pub(crate) logs: HashMap<u64, Vec<String>>,
}
struct Job {
    task: u64,
    start: Instant,
    run: Arc<Mutex<Run>>,
}
impl Execution {
    pub fn elapsed(&self, task: u64) -> Option<u64> {
        self.jobs
            .values()
            .find(|j| j.task == task)
            .map(|j| j.start.elapsed().as_secs())
    }
}
impl Runtime {
    fn log_id(&self, index: usize) -> u64 {
        self.picker_shared
            .roots()
            .get(index)
            .copied()
            .unwrap_or(self.demo.graph.task_id)
    }
    pub(crate) fn read_task_log(&self, index: usize) -> Vec<String> {
        self.execution
            .logs
            .get(&self.log_id(index))
            .cloned()
            .unwrap_or_else(|| task_menu::disk_log(self.log_id(index)))
    }
    pub(crate) fn clear_task_log(&mut self, index: usize) {
        let key = self.log_id(index);
        self.execution.logs.remove(&key);
        task_menu::queue_log(key, &[]);
    }
    // 停止先于防抖和服务检查，手动测试不受启动卡开关限制。
    pub(crate) fn toggle_task(&mut self, enabled: bool) -> Value {
        let g = &self.demo.graph;
        let task = g.task_id;
        let e = &mut self.execution;
        if let Some((&id, _)) = e.jobs.iter().find(|(_, j)| j.task == task) {
            e.jobs.remove(&id);
            return json!({"stop":id});
        }
        if e.last
            .is_some_and(|t| t.elapsed() < Duration::from_millis(300))
        {
            return json!({});
        }
        e.last = Some(Instant::now());
        if !enabled {
            return json!({"hint":"无障碍服务未开启，无法运行"});
        }
        let Some((&entry, _)) = g.cards.iter().find(|(_, a)| a.manual) else {
            return json!({"hint":if g.cards.values().any(|a|a.definition().start){"该任务由触发条件启动，无法用运行按钮测试，请做出对应的触发动作"}else{"任务里没有手动执行卡，无法用运行按钮启动"}});
        };
        self.start_trigger(task, entry, 0, HashMap::new())
    }
    pub(crate) fn run_on_screen(&mut self, id: u64, screen: &str, enabled: bool) -> Value {
        if !enabled {
            return json!({"hint":"无障碍服务未开启，无法运行"});
        }
        let Some(g) = self.document(id) else {
            return json!({"hint":"任务不存在"});
        };
        let Some((&entry, _)) = g.cards.iter().find(|(_, a)| a.manual) else {
            return json!({"hint":"任务里没有手动执行卡，无法用运行按钮启动"});
        };
        let mut job = self.start_trigger(id, entry, 0, HashMap::new());
        job["mode"] = json!(3);
        job["display"] = json!(screen);
        job
    }
    // 先处理重入策略，再从存档生成独立副本。触发器携带的数据按完整针脚编号传递。
    pub(crate) fn start_trigger(
        &mut self,
        task: u64,
        entry: i32,
        restart: i32,
        outputs: HashMap<i32, String>,
    ) -> Value {
        let Some(g) = self
            .document(task)
            .or_else(|| (self.demo.graph.task_id == task).then_some(&self.demo.graph))
        else {
            return json!({});
        };
        if !g.cards.get(&entry).is_some_and(|a| a.definition().start) {
            return json!({});
        }
        let graph = g.copy_document();
        let settings = graph.task_menu.settings.clone();
        let docs = self.callees(&graph);
        let names = self.picker_shared.variable_names(task);
        let e = &mut self.execution;
        let mut stops = e
            .jobs
            .iter()
            .filter_map(|(&id, j)| (j.task == task).then_some(id))
            .collect::<Vec<_>>();
        if !stops.is_empty() && restart == 1 {
            return json!({});
        }
        if stops.is_empty() || restart != 2 {
            e.logs.remove(&task);
            task_menu::queue_log(task, &[]);
            for id in &stops {
                e.jobs.remove(id);
            }
        } else {
            stops.clear();
        }
        let mut run = Run::new(graph, entry);
        run.graph.task_id = task;
        run.pins = outputs;
        run.calls.docs = docs;
        run.names = names;
        run.variables.clone_from(&e.saved);

        e.serial += 1;
        let id = e.serial;
        e.jobs.insert(
            id,
            Job {
                task,
                start: Instant::now(),
                run: Arc::new(Mutex::new(run)),
            },
        );
        json!({"stops":stops,"run":id,"mode":settings.mode,"display":settings.id,"profile":settings.profile,"life":settings.life,"minutes":settings.minutes,"preview":settings.preview})
    }
}
#[cfg(target_os = "android")]
pub(super) fn step(text: &str) -> String {
    let mut data: Value = serde_json::from_str(text).unwrap_or_default();
    let id = data["run"].as_u64().unwrap_or_default();
    let Some((task, run)) = android::core()
        .execution
        .jobs
        .get(&id)
        .map(|j| (j.task, j.run.clone()))
    else {
        return "{}".into();
    };
    {
        let rt = android::core();
        let roots = rt.picker_shared.roots();
        data["running"] = json!(rt
            .execution
            .jobs
            .values()
            .filter_map(|j| roots
                .iter()
                .position(|t| *t == j.task)
                .map(|n| rt.tasks[n].0.clone()))
            .collect::<Vec<_>>());
    }
    let mut run = run.lock().unwrap_or_else(|e| e.into_inner());
    let mut out = if let Some(err) = data["error"].as_str() {
        Err(err.into())
    } else {
        run.scheduled(&data)
    };
    let mut rt = android::core();
    if !rt.execution.jobs.contains_key(&id) {
        return "{}".into();
    }
    if let Ok(Some(event)) = &mut out {
        if let Some(target) = event["switch"].as_u64() {
            if rt.update_task_state(target, event["enabled"].as_bool().unwrap_or_default()) {
                persistence::changed();
            }
        }
        if event.get("stopOthers").is_some() {
            let all = event["stopOthers"] == true;
            let target = event["target"].as_u64();
            let ids = rt
                .execution
                .jobs
                .iter()
                .filter_map(|(&key, j)| {
                    ((all && j.task != task) || (!all && Some(j.task) == target)).then_some(key)
                })
                .collect::<Vec<_>>();
            for other in &ids {
                if *other != id {
                    rt.execution.jobs.remove(other);
                } else {
                    run.branches.stop = true;
                    run.stack.clear();
                }
            }
            event["stops"] = json!(ids.into_iter().filter(|n| *n != id).collect::<Vec<_>>());
        }
    }
    // 对话框打开期间可能切换任务或删除针脚，只更新原图中仍存在的动态输入。
    for (doc, card, uid, value) in run.config_updates.drain(..) {
        let Some(pin) = rt
            .document_mut(doc)
            .and_then(|g| g.cards.get_mut(&card))
            .filter(|a| a.definition().id == "INPUT_CONFIG")
            .and_then(|a| a.model.as_mut())
            .and_then(|m| {
                m.pins
                    .iter_mut()
                    .find(|p| p.uid == uid && p.dynamic && !p.out && !p.vertical)
            })
        else {
            continue;
        };
        if pin.options.is_empty() {
            pin.value = value
        } else if let Some(n) = pin.options.iter().position(|o| o == &value) {
            pin.index = n as i32
        } else {
            continue;
        }
        persistence::changed();
    }
    let e = &mut rt.execution;
    if !e.jobs.contains_key(&id) {
        return "{}".into();
    }
    if !run.saved.is_empty() {
        e.saved.extend(run.saved.drain());
        persistence::changed();
    }
    let log = e.logs.entry(task).or_default();
    log.append(&mut run.log);
    if log.len() > 4000 {
        log.drain(..log.len() - 4000);
    }
    let result = match out {
        Ok(Some(v)) => v.to_string(),
        other => {
            if let Err(msg) = other {
                log.push(msg);
            }
            // 提前返回和错误分支只收尾本次运行，保留同任务的并发日志。
            let prefix = format!("{id}:");
            for line in log
                .iter_mut()
                .filter(|line| line.contains("\"running\":true"))
            {
                if let Ok(mut row) = serde_json::from_str::<Value>(line) {
                    if row["uid"].as_str().is_some_and(|s| s.starts_with(&prefix)) {
                        row["running"] = json!(false);
                        *line = row.to_string();
                    }
                }
            }
            e.jobs.remove(&id);
            "{}".into()
        }
    };
    task_menu::queue_log(task, log);
    rt.task_log_refresh();
    result
}
enum Frame {
    Compare(i32, Vec<String>, usize, usize, bool),
    Call(i32, Box<Run>),
    Join {
        card: i32,
        ids: Vec<u64>,
        need: usize,
        start: Instant,
        timeout: i32,
        last: usize,
    },
    Each(i32, std::vec::IntoIter<(String, String)>, bool),
    Card(i32, i32),
    For(i32, i64, i64, i64),
    Wait(i32, Instant),
}
struct Run {
    config_updates: Vec<(u64, i32, i32, String)>,
    calls: tasks::Calls,
    owner: sync::Owner,
    branches: branches::Branches,
    saved: HashMap<u64, String>,
    entry: i32,
    seq: u64,
    names: HashMap<String, u64>,
    variables: HashMap<u64, String>,
    graph: Graph,
    edges: HashMap<i32, i32>,
    inputs: HashMap<i32, i32>,
    stack: Vec<Frame>,
    pins: HashMap<i32, String>,
    outputs: HashMap<i32, String>,
    log: Vec<String>,
}
impl Run {
    fn new(graph: Graph, entry: i32) -> Self {
        let mut edges = HashMap::new();
        let mut inputs = HashMap::new();
        for (mut a, mut b) in graph.pairs() {
            if graph.port(a).is_some_and(|p| !p.out) {
                std::mem::swap(&mut a, &mut b)
            }
            if graph.port(a).is_some_and(|p| p.vertical) {
                edges.insert(a, b);
            } else {
                inputs.insert(b, a);
            }
        }
        Self {
            entry,
            config_updates: Vec::new(),
            seq: 0,
            owner: Default::default(),
            calls: Default::default(),
            branches: Default::default(),
            saved: HashMap::new(),
            names: HashMap::new(),
            variables: HashMap::new(),
            graph,
            edges,
            inputs,
            stack: vec![Frame::Card(entry, INPUT)],
            pins: HashMap::new(),
            outputs: HashMap::new(),
            log: vec![],
        }
    }
    fn resolve_text(&self, text: &str) -> String {
        if !text.contains('{') {
            return text.to_owned();
        }
        static TOKENS: std::sync::LazyLock<regex::Regex> =
            std::sync::LazyLock::new(|| regex::Regex::new(r"\{([^{}]+)\}").unwrap());
        TOKENS
            .replace_all(text, |m: &regex::Captures| {
                self.names
                    .get(&m[1])
                    .and_then(|id| self.variables.get(id))
                    .cloned()
                    .unwrap_or_else(|| m[0].to_owned())
            })
            .into_owned()
    }
    fn branch(&mut self, i: i32, n: usize) {
        let a = &self.graph.cards[&i];
        let f = a
            .ports()
            .into_iter()
            .filter(|&f| a.port(f).is_some_and(|p| p.out && p.vertical))
            .nth(n);
        if let Some(&target) = f.and_then(|f| self.edges.get(&key(i, f))) {
            let (j, p) = decode(target);
            self.stack.push(Frame::Card(j, p));
        }
    }
    // 保留循环续点，执行分支可以跨过任意多次延时。
    fn advance(&mut self, env: &Value) -> Result<Option<Value>, String> {
        for _ in 0..64 {
            if self.stack.len() > 4096 {
                return Err("嵌套层数过多".into());
            }
            #[cfg(target_os = "android")]
            if let Some(id) = env["run"].as_u64() {
                if !android::core().execution.jobs.contains_key(&id) {
                    return Ok(None);
                }
            }
            let Some(frame) = self.stack.pop() else {
                return Ok(None);
            };
            // 每个执行节点前重新求值，不复用上一轮事件的中断条件。
            let start = &self.graph.cards[&self.entry];
            let interrupt = if start.manual {
                Some(0)
            } else if start.definition().start {
                start.model.as_ref().and_then(|m| {
                    m.pins
                        .iter()
                        .filter(|p| !p.out && !p.vertical && p.add.is_empty())
                        .position(|p| p.title == "中断条件")
                })
            } else {
                None
            };
            if let Some(n) = interrupt {
                if self
                    .args(self.entry, env, &mut vec![], &mut 4096)?
                    .get(n)
                    .is_some_and(|s| s == "true")
                {
                    self.branches.stop = true;
                    return Ok(None);
                }
            }
            let (i, port, wait) = match frame {
                // 稳定插入排序。比较分支可以经过延迟或子任务，回到续点后才读取比较值。
                Frame::Compare(i, mut rows, mut end, mut j, after) => {
                    if after {
                        let args = self.args(i, env, &mut vec![], &mut 4096)?;
                        if args.get(1).is_some_and(|v| number(v) > 0.) {
                            rows.swap(j - 1, j);
                            j -= 1;
                        } else {
                            j = 0;
                        }
                        if j == 0 {
                            end += 1;
                            j = end;
                        }
                    }
                    if end >= rows.len() {
                        self.write_source(i, json!(rows).to_string());
                        self.branch(i, 0);
                    } else {
                        let outputs = self.graph.cards[&i]
                            .model
                            .as_ref()
                            .unwrap()
                            .pins
                            .iter()
                            .filter(|p| p.out && !p.vertical);
                        for (p, n) in outputs.zip([j - 1, j]) {
                            self.pins
                                .insert(key(i, field(p.uid, SLOT)), rows[n].clone());
                        }
                        self.stack.push(Frame::Compare(i, rows, end, j, true));
                        self.branch(i, 1);
                    }
                    continue;
                }
                Frame::Each(i, mut rows, list) => {
                    if let Some((first, second)) = rows.next() {
                        self.put(i, if list { "对象" } else { "键" }, first);
                        self.put(i, if list { "索引" } else { "值" }, second);
                        self.stack.push(Frame::Each(i, rows, list));
                        self.branch(i, 0);
                    } else {
                        self.branch(i, 1);
                    }
                    continue;
                }
                join @ Frame::Join { .. } => {
                    if !self.join_ready(join) {
                        return Ok(Some(json!({"delay":5})));
                    }
                    continue;
                }
                Frame::Call(i, child) => {
                    if let Some(event) = self.resume_child(i, child, env)? {
                        return Ok(Some(event));
                    }
                    continue;
                }
                Frame::Card(i, p) => (i, p, None),
                Frame::Wait(i, start) => (i, INPUT, Some(start)),
                Frame::For(i, n, end, step) => {
                    if (step > 0 && n <= end) || (step < 0 && n >= end) {
                        self.outputs.insert(i, n.to_string());
                        self.stack.push(Frame::For(i, n + step, end, step));
                        self.branch(i, 0);
                    } else {
                        self.branch(i, 1);
                    }
                    continue;
                }
            };
            let a = self.graph.cards.get(&i).ok_or("动作不存在")?;
            let kind = a.definition().id.as_str();
            self.seq += 1;
            let started = Instant::now();
            let mut args = self.args(i, env, &mut vec![], &mut 4096)?;
            if matches!(kind, "STICK" | "SEND_TOAST" | "LOG") {
                if let Some(text) = args.first_mut() {
                    *text = self.resolve_text(text);
                }
            }
            if self.graph.task_menu.settings.debug && wait.is_none() {
                let pins = a
                    .model
                    .as_ref()
                    .map_or(a.definition().pins.as_slice(), |m| m.pins.as_slice());
                let values = pins
                    .iter()
                    .filter(|p| !p.out && !p.vertical && p.add.is_empty())
                    .zip(&args)
                    .map(|(p, v)| (p.title.as_str(), v))
                    .collect::<std::collections::BTreeMap<_, _>>();
                self.log.push(json!({"_ttAction":true,"uid":format!("{}:{}",env["run"],self.seq),"running":true,"execute":true,"id":i,"title":a.title(),"time":env["time"],"elapsed":started.elapsed().as_millis(),"values":values,"depth":self.stack.iter().filter(|f|matches!(f,Frame::For(..))).count()}).to_string());
            }
            let v = |n: usize| args.get(n).map(String::as_str).unwrap_or_default();
            let int = |n| number(v(n)) as i32;
            let mut branch = 0;
            let mut event = None;
            match kind {
                "LIST_SORT" => {
                    self.stack
                        .push(Frame::Compare(i, collections::list(v(0)), 1, 1, false));
                    continue;
                }
                "LIST_FOREACH" | "MAP_FOREACH"
                    if a.port(port).is_some_and(|p| p.title == "跳出循环") =>
                {
                    if let Some(pos) = self
                        .stack
                        .iter()
                        .rposition(|f| matches!(f,Frame::Each(j,..) if *j==i))
                    {
                        self.stack.truncate(pos)
                    }
                    branch = 1;
                }
                "LIST_APPEND" | "LIST_ADD" | "LIST_CLEAR" | "LIST_REMOVE"
                | "LIST_REMOVE_OBJECT" | "LIST_SET" | "LIST_REVERSE" | "LIST_FOREACH"
                | "MAP_SET" | "MAP_REMOVE" | "MAP_APPEND" | "MAP_CLEAR" | "MAP_FOREACH" => {
                    self.collection(i, kind, &args)?;
                    continue;
                }
                "GET_OR_SET_VARIABLE" => {
                    let id = a.reference.ok_or("变量不存在")?;
                    if v(0) == "true" {
                        if v(2) == "true" {
                            self.saved.insert(id, v(1).into());
                        }
                        if self.variables.insert(id, v(1).into()).as_deref() != Some(v(1)) {
                            event = Some(json!({"variable":{"id":id.to_string(),"value":v(1)}}));
                        }
                    }
                    let value = self.variables.get(&id).cloned().unwrap_or_default();
                    if let Some(pin) = a
                        .model
                        .as_ref()
                        .and_then(|m| m.pins.iter().find(|p| p.out && !p.vertical))
                    {
                        self.pins.insert(key(i, field(pin.uid, SLOT)), value);
                    }
                }
                "CREATE_FILE" | "WRITE_FILE" | "WRITE_FILE_LINE" | "DELETE_FILE" | "COPY_FILE" => {
                    // test 文件卡在平台拒绝时照常沿执行针脚继续。
                    let _ = files::write(kind, &args);
                }
                "STRING_REGEX" => {
                    let mut results = vec![];
                    let mut captures = vec![];
                    if let Ok(re) = regex::Regex::new(v(1)) {
                        for m in re.captures_iter(v(0)).take(65536) {
                            results.push(m.get(0).unwrap().as_str());
                            captures.extend(m.iter().skip(1).map(|p| p.map_or("", |x| x.as_str())));
                        }
                    }
                    branch = usize::from(results.is_empty());
                    self.put(i, "匹配结果", json!(results).to_string());
                    self.put(i, "捕获结果", json!(captures).to_string());
                }
                "WS_CONNECT"
                | "WS_SEND"
                | "WS_RECEIVE"
                | "WS_CLOSE"
                | "WAIT_IN_APPLICATION"
                | "SENSOR_WATCH"
                | "SWITCH_SCREEN"
                | "SCREEN_OFF"
                | "SYSTEM_SETTING"
                | "TOUCH_IMAGE"
                | "TOUCH_COLOR"
                | "READ_SCREEN_TEXT"
                | "WAIT_SCREEN_CHANGE"
                | "SWITCH_CAPTURE"
                | "CHECK_CAPTURE_READY"
                | "NOTIFICATION_REPLY"
                | "NOTIFICATION_BUTTON"
                | "NOTIFICATION_CLEAR"
                | "OPEN_SHORTCUT"
                | "CONNECT_WIFI"
                | "CONNECT_BLUETOOTH"
                | "LLM_QUERY"
                | "SHELL"
                | "SEND_GAMEPAD_INPUT"
                | "SPEECH_RECOGNIZE"
                | "PICK_AREA"
                | "PICK_NODE"
                | "MARK_AREA"
                | "MOVE_APP_DISPLAY"
                | "WAIT_FREEFORM"
                | "CAST_APP"
                | "HOME_TAKEOVER"
                | "GET_WINDOWS"
                | "GET_VIEW_TEXT"
                | "EXPORT_UI_TREE"
                | "WAIT_NODE"
                | "NODE_TOUCH"
                | "FIND_NODE"
                | "IS_NODE_EXIST"
                | "GET_NODE_INFO"
                | "GET_NODE_CHILDREN"
                | "GET_NODE_PARENT"
                | "CHECK_NODE_VALID"
                | "TOUCH_NODE_FIND"
                | "EDITTEXT_INPUT"
                | "EDITTEXT_PASTE"
                | "SCROLL_CONTAINER"
                | "CHOICE_LOGIC"
                | "LIST_CHOICE"
                | "SELECTION_DIALOG"
                | "STICK"
                | "CLOSE_STICK"
                | "INPUT_CONFIG"
                | "READ_FROM_CLIPBOARD"
                | "SET_VOLUME"
                | "VIBRATE"
                | "SYSTEM_KEY"
                | "OPEN_URI_SCHEME"
                | "OPEN_APP"
                | "SEND_BROADCAST"
                | "SCRIPT"
                | "ZIP_ARCHIVE"
                | "HTTP_SERVER_RESPONSE"
                | "HTTP_REQUEST"
                | "UDP_SEND"
                | "CREATE_QRCODE"
                | "PARSE_QRCODE"
                | "PARSE_BARCODE"
                | "CROP_IMAGE"
                | "RESIZE_IMAGE"
                | "GET_IMAGE"
                | "SAVE_IMAGE"
                | "FIND_IMAGE"
                | "FIND_IMAGES"
                | "FIND_IMAGE_BATCH"
                | "FIND_COLORS"
                | "FIND_MULTI_COLORS"
                | "GET_OCR_TEXT"
                | "FIND_OCR_TEXT"
                | "YOLO_DETECT"
                | "SHARE_TO"
                | "PLAY_RINGTONE"
                | "STOP_RINGTONE"
                | "SEND_NOTIFICATION"
                | "TEXT_TO_SPEECH"
                | "TOUCH"
                | "TOUCH_POINT"
                | "GESTURE"
                | "MULTI_TOUCH_GESTURE" => {
                    let reply = platform::call(a, &args, env)?;
                    if a.definition().id == "INPUT_CONFIG" && reply["branch"] == 0 {
                        if let (Some(m), Some(rows)) = (&a.model, reply["_inputs"].as_array()) {
                            let inputs = m
                                .pins
                                .iter()
                                .filter(|p| !p.out && !p.vertical && p.add.is_empty());
                            if inputs.clone().zip(&args).any(|(p, v)| {
                                p.title == "保存运行参数"
                                    && matches!(v.as_str(), "true" | "1" | "是")
                            }) {
                                for (p, row) in inputs.filter(|p| p.dynamic).zip(rows) {
                                    self.config_updates.push((
                                        self.graph.task_id,
                                        i,
                                        p.uid,
                                        platform::text(row),
                                    ));
                                }
                            }
                        }
                    }
                    if let Some(hint) = reply["hint"].as_str() {
                        event = Some(json!({"toast":hint}));
                    }
                    if let Some(message) = reply["warning"].as_str() {
                        self.log.push(
                            json!({"_ttNormal":true,"text":message,"time":env["time"]}).to_string(),
                        );
                    }
                    branch = reply["branch"].as_u64().unwrap_or(0) as usize;
                    if let Some(m) = &a.model {
                        for p in m.pins.iter().filter(|p| p.out && !p.vertical) {
                            self.pins.insert(
                                key(i, field(p.uid, SLOT)),
                                platform::text(&reply[&p.title]),
                            );
                        }
                    }
                }
                "ATOMIC_ADD" => self.put(i, "结果", self.owner.add(v(0), number(v(1))).to_string()),
                "MUTEX_UNLOCK" => {
                    self.owner.lock(v(0), self.branches.active, true);
                }
                "MUTEX_LOCK" => {
                    let locked = self.owner.lock(v(0), self.branches.active, false);
                    let since = wait.unwrap_or_else(Instant::now);
                    if !locked && (int(1) <= 0 || since.elapsed().as_millis() < int(1) as u128) {
                        self.stack.push(Frame::Wait(i, since));
                        return Ok(Some(json!({"delay":10})));
                    }
                    self.put(i, "是否拿到锁", locked.to_string());
                    branch = usize::from(!locked);
                }
                "PARALLEL_LOGIC" => {
                    self.parallel(i, int(0), int(1))?;
                    return Ok(Some(json!({"delay":0})));
                }
                "ASYNC" | "AWAIT_ASYNC" | "CANCEL_ASYNC" => {
                    if self.asynchronous(i, kind, v(0), int(1))? {
                        continue;
                    }
                }
                "EXECUTE_TASK" => {
                    self.subtask(i, port, &args)?;
                    continue;
                }
                "CUSTOM_START" => {}
                "CUSTOM_END" => {
                    self.custom_end(i, port, args);
                    return Ok(None);
                }
                "SHOW_TEXT" => {}
                "GET_ALL_RUNNING_TASK" => self.put(i, "所有任务", env["running"].to_string()),
                "SWITCH_TASK" => {
                    if let Some(id) = a
                        .model
                        .as_ref()
                        .and_then(|m| m.pins.iter().find_map(|p| p.object_id))
                    {
                        event = Some(json!({"switch":id,"enabled":v(1)=="true"}));
                    }
                }
                "MANUAL_START" => {}
                _ if a.definition().start => {}
                "SET_VARIABLE" => {
                    let id = a.reference.ok_or("变量不存在")?;
                    if v(1) == "true" {
                        self.saved.insert(id, v(0).into());
                    }
                    if self.variables.insert(id, v(0).into()).as_deref() != Some(v(0)) {
                        event = Some(json!({"variable":{"id":id.to_string(),"value":v(0)}}));
                    }
                }
                "SEND_TOAST" => event = Some(json!({"toast":v(0),"long":v(1)=="长"||v(1)=="1"})),
                "LOG" => {
                    if v(4) == "true" {
                        self.log.push(
                            json!({"_ttNormal":true,"text":v(0),"time":env["time"]}).to_string(),
                        );
                    }
                    if v(1) == "true" {
                        event = Some(json!({"log":v(0),"align":v(2),"point":v(3)}))
                    }
                }
                "WRITE_TO_CLIPBOARD" => event = Some(json!({"clipboard":v(0)})),
                "DELAY" => {
                    let (min, max) = range(v(0));
                    event = Some(json!({"delay":random(min,max).round().max(0.) as u64}))
                }
                "IF_LOGIC" => branch = usize::from(v(0) != "true"),
                "WAIT_IF_LOGIC" if v(2) != "true" => {
                    let start = wait.unwrap_or_else(Instant::now);
                    if start.elapsed().as_millis() < int(0).max(0) as u128 {
                        self.stack.push(Frame::Wait(i, start));
                        return Ok(Some(json!({"delay":int(1).max(1)})));
                    }
                    branch = 1;
                }
                "WAIT_IF_LOGIC" => {}
                "FOR_LOGIC" | "WHILE_LOGIC"
                    if a.port(port).is_some_and(|p| p.title == "跳出循环") =>
                {
                    if let Some(pos) = self
                        .stack
                        .iter()
                        .rposition(|f| matches!(f,Frame::For(j,..)|Frame::Card(j,_) if *j==i))
                    {
                        self.stack.truncate(pos);
                    }
                    branch = 1
                }
                "FOR_LOGIC" => {
                    let (n, end) = (int(0) as i64, int(1) as i64);
                    let step = (int(2) as i64).abs().max(1);
                    self.stack
                        .push(Frame::For(i, n, end, if n > end { -step } else { step }));
                    continue;
                }
                "WHILE_LOGIC" => {
                    if v(0) == "true" {
                        self.stack.push(Frame::Card(i, INPUT))
                    } else {
                        branch = 1
                    }
                }
                "SEQUENCE_LOGIC" | "RANDOM_LOGIC" => {
                    let count = a
                        .ports()
                        .into_iter()
                        .filter(|&f| a.port(f).is_some_and(|p| p.out && p.vertical))
                        .count();
                    let mut order = (0..count).collect::<Vec<_>>();
                    if kind == "RANDOM_LOGIC" && count >= 2 {
                        let mut pool = (1..count - 1).collect::<Vec<_>>();
                        order = vec![0];
                        for _ in 0..int(0).min(4096) {
                            if pool.is_empty() {
                                break;
                            }
                            let k = random(0., pool.len() as f64) as usize;
                            order.push(pool[k]);
                            if v(1) != "true" {
                                pool.swap_remove(k);
                            }
                        }
                        order.push(count - 1);
                    }
                    for n in order.into_iter().rev() {
                        self.branch(i, n)
                    }
                    continue;
                }
                "SWITCH_LOGIC" => {
                    let pins = a
                        .model
                        .as_ref()
                        .unwrap()
                        .pins
                        .iter()
                        .filter(|p| p.out && p.vertical && p.add.is_empty())
                        .collect::<Vec<_>>();
                    branch = pins
                        .iter()
                        .position(|p| p.title == v(0))
                        .unwrap_or(pins.len().saturating_sub(1));
                }
                "STOP_TASK" if v(0) == "true" || !v(1).is_empty() => {
                    let target = a
                        .model
                        .as_ref()
                        .and_then(|m| m.pins.iter().find_map(|p| p.object_id));
                    event = Some(json!({"stopOthers":v(0)=="true","target":target}));
                }
                "STOP_TASK" => {
                    self.branches.stop = true;
                    return Ok(None);
                }
                _ => return Err(format!("未支持的动作：{}", a.title())),
            }
            if self.graph.task_menu.settings.debug && wait.is_none() {
                if let Some(index) = self
                    .log
                    .iter()
                    .rposition(|line| line.contains("\"_ttAction\":true"))
                {
                    let mut row: Value = serde_json::from_str(&self.log[index]).unwrap_or_default();
                    row["running"] = json!(false);
                    row["elapsed"] = json!(started.elapsed().as_millis());
                    if let Some(m) = &self.graph.cards[&i].model {
                        for p in m.pins.iter().filter(|p| p.out && !p.vertical) {
                            if let Some(v) = self.pins.get(&key(i, field(p.uid, SLOT))) {
                                row["values"][&p.title] = json!(v)
                            }
                        }
                    }
                    self.log[index] = row.to_string();
                }
            }
            self.branch(i, branch);
            if event.is_some() {
                return Ok(event);
            }
        }
        Ok(Some(json!({"delay":1})))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn action(kind: &str) -> Action {
        Action::from_def(index(kind))
    }
    fn slot(i: i32, n: i32) -> i32 {
        key(i, field(n, SLOT))
    }
    fn chain(kind: &str) -> Graph {
        let mut g = Graph::sample();
        g.cards.get_mut(&0).unwrap().next = None;
        g.cards.insert(2, action(kind));
        g.connect(key(0, OUTPUT), slot(2, 0));
        g.connect(slot(2, 1), key(1, INPUT));
        assert_eq!(g.pairs().len(), 2);
        g
    }
    #[test]
    fn service_guard_trigger_and_stop() {
        let mut r = Runtime::default();
        r.attach(ABI, 0, 0);
        assert!(r.toggle_task(false)["hint"]
            .as_str()
            .unwrap()
            .contains("无障碍"));
        assert_eq!(r.toggle_task(true), json!({}));
        r.execution.last = None;
        let job = r.toggle_task(true);
        assert_eq!(job["run"], 1);
        assert_eq!(r.toggle_task(false)["stop"], 1);
        r.execution.last = None;
        r.demo.graph.cards.remove(&0);
        assert!(r.toggle_task(true)["hint"]
            .as_str()
            .unwrap()
            .contains("没有手动"));
        r.execution.last = None;
        let card = CAT
            .cards
            .iter()
            .position(|d| d.start && d.id != "MANUAL_START")
            .unwrap();
        r.demo.graph.cards.insert(2, Action::from_def(card));
        assert!(r.toggle_task(true)["hint"]
            .as_str()
            .unwrap()
            .contains("触发条件"));
    }
    #[test]
    fn delayed_copy_is_isolated() {
        let mut g = chain("DELAY");
        let mut run = Run::new(g.copy_document(), 0);
        g.cards.clear();
        assert_eq!(run.advance(&Value::Null).unwrap().unwrap()["delay"], 300);
        assert_eq!(
            run.advance(&Value::Null).unwrap().unwrap()["toast"],
            "运行成功"
        );
        assert!(run.advance(&Value::Null).unwrap().is_none());
    }
    #[test]
    fn conditional_and_data_links() {
        let mut g = chain("IF_LOGIC");
        assert!(Run::new(g.copy_document(), 0)
            .advance(&Value::Null)
            .unwrap()
            .is_none());
        g.cards.insert(3, action("BOOLEAN_NOT"));
        g.connect(slot(3, 1), slot(2, 2));
        g.cards.insert(4, action("STRING_APPEND"));
        let pins = &mut g.cards.get_mut(&4).unwrap().model.as_mut().unwrap().pins;
        pins[0].value = "A".into();
        pins[1].value = "B".into();
        g.connect(slot(4, 2), slot(1, 0));
        assert_eq!(
            Run::new(g, 0).advance(&Value::Null).unwrap().unwrap()["toast"],
            "AB"
        );
    }
    #[test]
    fn descending_loop_includes_last_value() {
        let mut g = chain("FOR_LOGIC");
        let p = &mut g.cards.get_mut(&2).unwrap().model.as_mut().unwrap().pins;
        p[3].value = "5".into();
        p[4].value = "1".into();
        p[5].value = "2".into();
        let mut run = Run::new(g, 0);
        for n in [5, 3, 1] {
            assert!(run.advance(&Value::Null).unwrap().is_some());
            assert_eq!(run.outputs[&2], n.to_string());
        }
        assert!(run.advance(&Value::Null).unwrap().is_none());
    }
}
