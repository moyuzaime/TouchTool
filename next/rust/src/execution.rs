//! 蓝图运行副本。每次只让工作线程推进一小段，等待时不持有 UI 锁。
use super::*;
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use std::time::Duration;
mod values;
use values::*;
#[derive(Default)]
pub(crate) struct Execution {
    serial: u64,
    last: Option<Instant>,
    jobs: HashMap<u64, Job>,
    logs: HashMap<u64, Vec<String>>,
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
            .unwrap_or_default()
    }
    pub(crate) fn clear_task_log(&mut self, index: usize) {
        self.execution.logs.remove(&self.log_id(index));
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
        let settings = &g.task_menu.settings;
        e.serial += 1;
        let id = e.serial;
        e.jobs.insert(
            id,
            Job {
                task,
                start: Instant::now(),
                run: Arc::new(Mutex::new(Run::new(g.copy_document(), entry))),
            },
        );
        e.logs.remove(&task);
        json!({"run":id,"mode":settings.mode,"display":settings.id,"profile":settings.profile,"life":settings.life,"minutes":settings.minutes,"preview":settings.preview})
    }
}
#[cfg(target_os = "android")]
pub(super) fn step(text: &str) -> String {
    let data: Value = serde_json::from_str(text).unwrap_or_default();
    let id = data["run"].as_u64().unwrap_or_default();
    let Some((task, run)) = android::core()
        .execution
        .jobs
        .get(&id)
        .map(|j| (j.task, j.run.clone()))
    else {
        return "{}".into();
    };
    let mut run = run.lock().unwrap_or_else(|e| e.into_inner());
    let out = if let Some(err) = data["error"].as_str() {
        Err(err.into())
    } else {
        run.advance(&data)
    };
    let mut rt = android::core();
    let e = &mut rt.execution;
    if !e.jobs.contains_key(&id) {
        return "{}".into();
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
            e.jobs.remove(&id);
            "{}".into()
        }
    };
    rt.task_log_refresh();
    result
}
enum Frame {
    Card(i32, i32),
    For(i32, i64, i64, i64),
    Wait(i32, Instant),
}
struct Run {
    entry: i32,
    variables: HashMap<u64, String>,
    graph: Graph,
    edges: HashMap<i32, i32>,
    inputs: HashMap<i32, i32>,
    stack: Vec<Frame>,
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
            variables: HashMap::new(),
            graph,
            edges,
            inputs,
            stack: vec![Frame::Card(entry, INPUT)],
            outputs: HashMap::new(),
            log: vec![],
        }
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
            let Some(frame) = self.stack.pop() else {
                return Ok(None);
            };
            // 手动卡的中断条件在每个执行节点前重新求值。
            if self.graph.cards[&self.entry].manual
                && self.args(self.entry, env, &mut vec![], &mut 4096)?[0] == "true"
            {
                return Ok(None);
            }
            let (i, port, wait) = match frame {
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
            let started = Instant::now();
            let args = self.args(i, env, &mut vec![], &mut 4096)?;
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
                self.log.push(json!({"_ttAction":true,"id":i,"title":a.title(),"time":env["time"],"elapsed":started.elapsed().as_millis(),"values":values,"depth":self.stack.iter().filter(|f|matches!(f,Frame::For(..))).count()}).to_string());
            }
            let v = |n: usize| args.get(n).map(String::as_str).unwrap_or_default();
            let int = |n| number(v(n)) as i32;
            let mut branch = 0;
            let mut event = None;
            match kind {
                "MANUAL_START" => {}
                "SET_VARIABLE" => {
                    if v(1) == "true" {
                        return Err("变量持久化尚未接入".into());
                    }
                    self.variables
                        .insert(a.reference.ok_or("变量不存在")?, v(0).into());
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
                "STOP_TASK" if v(0) != "true" && v(1).is_empty() => return Ok(None),
                _ => return Err(format!("未支持的动作：{}", a.title())),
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
