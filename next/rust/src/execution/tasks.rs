//! 自定义子任务在独立图副本执行，使用调用卡同次生成的参数顺序。
use super::*;
#[derive(Default)]
pub(super) struct Calls {
    pub(super) docs: HashMap<u64, Graph>,
    depth: usize,
    returned: Option<(usize, Vec<String>)>,
}
impl Runtime {
    pub(super) fn callees(&self, graph: &Graph) -> HashMap<u64, Graph> {
        let targets = |g: &Graph| {
            g.cards
                .values()
                .filter(|a| a.definition().id == "EXECUTE_TASK")
                .filter_map(|a| a.reference)
                .collect::<Vec<_>>()
        };
        let mut queue = targets(graph);
        let mut docs = HashMap::new();
        while let Some(id) = queue.pop() {
            if docs.contains_key(&id) {
                continue;
            }
            if let Some(g) = self.document(id) {
                queue.extend(targets(g));
                docs.insert(id, g.copy_document());
            }
        }
        docs
    }
    pub(super) fn update_task_state(&mut self, target: u64, on: bool) -> bool {
        let Some(index) = self
            .picker_shared
            .roots()
            .iter()
            .position(|&id| id == target)
        else {
            return false;
        };
        let Some(g) = self.document_mut(target) else {
            return false;
        };
        for a in g.cards.values_mut().filter(|a| a.definition().start) {
            if a.manual {
                a.values[ENABLE as usize] = usize::from(on)
            } else if let Some(p) = a
                .model
                .as_mut()
                .and_then(|m| m.pins.iter_mut().find(|p| p.title == "启用"))
            {
                p.value = on.to_string();
            }
        }
        self.tasks[index].1 = on;
        true
    }
}
impl Run {
    pub(super) fn subtask(&mut self, i: i32, port: i32, args: &[String]) -> Result<(), String> {
        let a = &self.graph.cards[&i];
        if self.calls.depth >= 32 {
            return Err("子任务嵌套过深".into());
        }
        let id = a.reference.ok_or("未指定子任务")?;
        let graph = self
            .calls
            .docs
            .get(&id)
            .ok_or("子任务不存在")?
            .copy_document();
        let (&start, entry) = graph
            .cards
            .iter()
            .find(|(_, a)| a.definition().id == "CUSTOM_START")
            .ok_or("子任务没有自定义开始")?;
        let mut outputs = HashMap::new();
        let mut input = args.iter().skip(1);
        for p in &entry.model.as_ref().unwrap().pins {
            if !p.vertical && p.out && p.add.is_empty() {
                outputs.insert(
                    key(start, field(p.uid, SLOT)),
                    input.next().cloned().unwrap_or_else(|| p.value.clone()),
                );
            }
        }
        let branch = a
            .ports()
            .iter()
            .filter(|&&f| a.port(f).is_some_and(|p| p.vertical && !p.out))
            .position(|&f| f == port)
            .unwrap_or(0);
        let mut child = Run::new(graph, start);
        child.graph.task_id = id;
        child.calls.depth = self.calls.depth + 1;
        child.pins = outputs;
        child.stack.clear();
        child.branch(start, branch);
        self.stack.push(Frame::Call(i, Box::new(child)));
        Ok(())
    }
    pub(super) fn resume_child(
        &mut self,
        i: i32,
        mut child: Box<Run>,
        env: &Value,
    ) -> Result<Option<Value>, String> {
        child.calls.docs = std::mem::take(&mut self.calls.docs);
        child.variables = std::mem::take(&mut self.variables);
        child.seq = self.seq;
        let result = child.scheduled(env);
        self.seq = child.seq;
        self.calls.docs = std::mem::take(&mut child.calls.docs);
        self.variables = std::mem::take(&mut child.variables);
        self.config_updates.append(&mut child.config_updates);
        self.saved.extend(child.saved.drain());
        self.log.append(&mut child.log);
        if let Some(event) = result? {
            self.stack.push(Frame::Call(i, child));
            return Ok(Some(event));
        }
        if let Some((branch, values)) = child.calls.returned.take() {
            let pins = &self.graph.cards[&i].model.as_ref().unwrap().pins;
            for (p, v) in pins
                .iter()
                .filter(|p| p.out && !p.vertical && p.add.is_empty())
                .zip(values)
            {
                self.pins.insert(key(i, field(p.uid, SLOT)), v);
            }
            self.branch(i, branch);
        }
        Ok(None)
    }
    pub(super) fn custom_end(&mut self, i: i32, port: i32, args: Vec<String>) {
        let a = &self.graph.cards[&i];
        let branch = a
            .ports()
            .iter()
            .filter(|&&f| a.port(f).is_some_and(|p| p.vertical && !p.out))
            .position(|&f| f == port)
            .unwrap_or(0);
        let values = a
            .model
            .as_ref()
            .unwrap()
            .pins
            .iter()
            .filter(|p| !p.vertical && !p.out && p.add.is_empty())
            .zip(args)
            .filter_map(|(p, v)| (p.title != "实时模式").then_some(v))
            .collect();
        self.calls.returned = Some((branch, values));
        self.branches.stop = true;
    }
}
