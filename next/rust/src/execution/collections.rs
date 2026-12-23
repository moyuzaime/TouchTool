//! 集合值在任务副本中以 JSON 传递，写操作回写来源，遍历的续点独立保存。
use super::*;
use std::collections::BTreeMap;
pub(super) fn list(s: &str) -> Vec<String> {
    serde_json::from_str::<Vec<Value>>(s)
        .unwrap_or_default()
        .iter()
        .map(string)
        .collect()
}
fn string(v: &Value) -> String {
    match v {
        Value::String(x) => x.clone(),
        Value::Null => String::new(),
        _ => v.to_string(),
    }
}
pub(super) fn map(s: &str) -> BTreeMap<String, String> {
    serde_json::from_str::<BTreeMap<String, Value>>(s)
        .unwrap_or_default()
        .into_iter()
        .map(|(k, v)| (k, string(&v)))
        .collect()
}
// 0 相当于 1；负数从尾部计数，插入时 -1 是尾后位置。
pub(super) fn index_of(len: usize, s: &str) -> Option<usize> {
    let n = number(s) as i32;
    let pos = if n < 0 {
        len.checked_sub(n.unsigned_abs() as usize)?
    } else {
        n.max(1) as usize - 1
    };
    (pos < len).then_some(pos)
}
impl Run {
    pub(super) fn put(&mut self, i: i32, title: &str, value: String) {
        if let Some(m) = &self.graph.cards[&i].model {
            for p in &m.pins {
                if p.out && !p.vertical && p.title == title {
                    self.pins.insert(key(i, field(p.uid, SLOT)), value);
                    break;
                }
            }
        }
    }
    pub(super) fn write_source(&mut self, i: i32, s: String) {
        let Some(m) = &self.graph.cards[&i].model else {
            return;
        };
        let Some(p) = m.pins.iter().find(|p| !p.out && !p.vertical) else {
            return;
        };
        let input = key(i, field(p.uid, SLOT));
        if let Some(&src) = self.inputs.get(&input) {
            let a = &self.graph.cards[&decode(src).0];
            if a.definition().id == "GET_VARIABLE" {
                if let Some(id) = a.reference {
                    self.variables.insert(id, s);
                }
            } else {
                self.pins.insert(src, s);
            }
        } else {
            self.pins.insert(input, s);
        }
    }
    pub(super) fn collection(&mut self, i: i32, kind: &str, args: &[String]) -> Result<(), String> {
        let arg = |n: usize| args.get(n).map(String::as_str).unwrap_or("");
        let (a, b, c) = (arg(0), arg(1), arg(2));
        match kind {
            "LIST_APPEND" => self.put(
                i,
                "结果",
                json!(args.iter().flat_map(|v| list(v)).collect::<Vec<_>>()).to_string(),
            ),
            "MAP_APPEND" => self.put(
                i,
                "结果",
                json!(args.iter().flat_map(|v| map(v)).collect::<BTreeMap<_, _>>()).to_string(),
            ),
            "LIST_FOREACH" | "MAP_FOREACH" => {
                let rows = if kind == "LIST_FOREACH" {
                    list(a)
                        .into_iter()
                        .enumerate()
                        .map(|(n, s)| (s, (n + 1).to_string()))
                        .collect::<Vec<_>>()
                } else {
                    map(a).into_iter().collect()
                };
                self.stack
                    .push(Frame::Each(i, rows.into_iter(), kind == "LIST_FOREACH"));
                return Ok(());
            }
            "MAP_SET" | "MAP_REMOVE" | "MAP_CLEAR" => {
                let mut data = map(a);
                let old = match kind {
                    "MAP_SET" => data.insert(b.into(), c.into()),
                    "MAP_REMOVE" => data.remove(b),
                    _ => {
                        data.clear();
                        None
                    }
                };
                self.put(i, "之前的值", old.unwrap_or_default());
                self.write_source(i, json!(data).to_string());
            }
            _ => {
                let mut data = list(a);
                let mut ok = true;
                match kind {
                    "LIST_ADD" => {
                        if let Some(n) = index_of(data.len() + 1, c) {
                            data.insert(n, b.into())
                        } else {
                            ok = false
                        }
                    }
                    "LIST_SET" => self.put(
                        i,
                        "之前的对象",
                        index_of(data.len(), b)
                            .map(|n| std::mem::replace(&mut data[n], c.into()))
                            .unwrap_or_default(),
                    ),
                    "LIST_REMOVE" => {
                        let item = index_of(data.len(), b).map(|n| data.remove(n));
                        ok = item.is_some();
                        self.put(i, "对象", item.unwrap_or_default())
                    }
                    "LIST_REMOVE_OBJECT" => {
                        if let Some(n) = data.iter().position(|x| x == b) {
                            data.remove(n);
                        } else {
                            ok = false
                        }
                    }
                    "LIST_REVERSE" => data.reverse(),
                    "LIST_CLEAR" => data.clear(),
                    _ => return Err(format!("未知集合动作 {kind}")),
                }
                self.put(i, "结果", ok.to_string());
                self.write_source(i, json!(data).to_string());
            }
        }
        self.branch(i, 0);
        Ok(())
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn negative_insert_and_mutate() {
        let mut g = Graph::sample();
        let mut a = Action::from_def(index("LIST_ADD"));
        let p = &mut a.model.as_mut().unwrap().pins;
        p.iter_mut().find(|p| p.title == "对象").unwrap().value = "末项".into();
        g.cards.insert(2, a);
        let mut run = Run::new(g, 2);
        run.advance(&Value::Null).unwrap();
        let args = run.args(2, &Value::Null, &mut vec![], &mut 128).unwrap();
        assert_eq!(list(&args[0]), ["末项"]);
        assert_eq!(index_of(1, "0"), Some(0));
        assert_eq!(index_of(1, "-2"), None);
    }
}
