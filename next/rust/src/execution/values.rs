//! 值针脚按需计算，递归路径与每个动作的求值次数都有上限。
use super::*;
pub(super) fn number(v: &str) -> f64 {
    v.parse().unwrap_or_default()
}
pub(super) fn range(v: &str) -> (f64, f64) {
    let (a, b) = v.split_once(',').unwrap_or((v, v));
    (number(a), number(b))
}
pub(super) fn random(a: f64, b: f64) -> f64 {
    use std::hash::{BuildHasher, RandomState};
    let x = RandomState::new().hash_one(()) >> 11;
    a + (b - a) * (x as f64 / 9007199254740992.)
}
fn position(i: i32, n: usize) -> usize {
    if i < 0 {
        n.saturating_sub(i.unsigned_abs() as usize)
    } else {
        (i as usize).clamp(1, n.max(1)) - 1
    }
}
fn tuple(s: &str) -> Vec<i32> {
    s.rsplit('(')
        .next()
        .unwrap_or_default()
        .trim_end_matches(')')
        .split(',')
        .map(|x| number(x.trim()) as i32)
        .chain(std::iter::repeat(0))
        .take(4)
        .collect()
}
impl Run {
    pub(super) fn args(
        &self,
        i: i32,
        env: &Value,
        path: &mut Vec<i32>,
        budget: &mut usize,
    ) -> Result<Vec<String>, String> {
        if path.contains(&i) || path.len() >= 64 || *budget == 0 {
            return Err("数据连线循环或嵌套过深".into());
        }
        *budget -= 1;
        path.push(i);
        let a = &self.graph.cards[&i];
        let mut args = vec![];
        let mut size = 0;
        let pins = if let Some(m) = &a.model {
            m.pins
                .iter()
                .filter(|p| !p.out && !p.vertical && p.add.is_empty())
                .map(|p| {
                    (
                        field(p.uid, SLOT),
                        if p.options.is_empty() {
                            p.value.clone()
                        } else {
                            p.show().into()
                        },
                    )
                })
                .collect::<Vec<_>>()
        } else if a.manual {
            vec![(
                field(2, SLOT),
                (a.values[INTERRUPT as usize] != 0).to_string(),
            )]
        } else {
            vec![
                (field(0, SLOT), a.content.clone()),
                (field(1, SLOT), a.values[LENGTH as usize].to_string()),
            ]
        };
        for (f, mut value) in pins {
            if let Some(val) = self.pins.get(&key(i, f)) {
                value = val.clone()
            } else if let Some(&wire) = self.inputs.get(&key(i, f)) {
                let (j, slot) = decode(wire);
                let src = self.graph.cards.get(&j).ok_or("数据动作不存在")?;
                let pin = src.port(slot).ok_or("数据针脚不存在")?;
                value = if let Some(v) = self.pins.get(&wire) {
                    v.clone()
                } else if src.definition().id == "GET_VARIABLE" {
                    self.variables
                        .get(&src.reference.ok_or("变量不存在")?)
                        .cloned()
                        .unwrap_or_else(|| pin.value.clone())
                } else if let Some(v) = self.outputs.get(&j) {
                    v.clone()
                } else {
                    let params = self.args(j, env, path, budget)?;
                    match src.definition().id.as_str() {
                        "INVERT_STATE"
                        | "CHECK_CAPTURE_READY"
                        | "GET_WINDOWS"
                        | "GET_VIEW_TEXT"
                        | "EXPORT_UI_TREE"
                        | "FIND_NODE"
                        | "IS_NODE_EXIST"
                        | "GET_NODE_INFO"
                        | "GET_NODE_CHILDREN"
                        | "GET_NODE_PARENT"
                        | "CHECK_NODE_VALID"
                        | "GET_VOLUME"
                        | "GET_NETWORK_STATUS"
                        | "GET_WIFI_INFO"
                        | "GET_BLUETOOTH_DEVICES"
                        | "STRING_ENCODE"
                        | "STRING_DECODE"
                        | "STRING_ENCRYPT"
                        | "CRYPTO"
                        | "MATH_EXPRESSION"
                        | "GET_CURRENT_APPLICATION"
                        | "CHECK_IN_APPLICATION"
                        | "STRING_TO_APP"
                        | "LOAD_IMAGE"
                        | "GET_COLOR"
                        | "COLOR_EQUAL"
                        | "IS_IMAGE_EXIST"
                        | "IS_COLOR_EXIST"
                        | "IS_OCR_TEXT_EXIST" => {
                            platform::text(&platform::call(src, &params, env)?[&pin.title])
                        }
                        "GET_CURRENT_TIME" | "GET_CURRENT_DATE"
                            if params.first().is_some_and(|x| number(x) != 0.) =>
                        {
                            platform::text(&platform::call(src, &params, env)?[&pin.title])
                        }
                        _ => calculate(src.definition().id.as_str(), &pin.title, &params, env)?,
                    }
                };
            }
            size += value.len();
            if size > 4_194_304 {
                return Err("数据超出限制".into());
            }
            args.push(value);
        }
        path.pop();
        Ok(args)
    }
}
fn calculate(kind: &str, out: &str, args: &[String], env: &Value) -> Result<String, String> {
    let v = |i: usize| args.get(i).map(String::as_str).unwrap_or_default();
    let (a, b, c) = (v(0), v(1), v(2));
    let (x, y) = (number(a), number(b));
    let vec = || collections::list(a);
    let re = || regex::Regex::new(b).map_err(|e| e.to_string());
    Ok(match kind {
        "READ_FILE" | "READ_FILE_LINE" | "READ_ALL_FILE_LINES" | "FILE_EXISTS" | "LIST_DIR" => {
            files::read(kind, a, b)
        }
        "IS_TASK_RUNNING" => env["running"]
            .as_array()
            .is_some_and(|rows| rows.iter().any(|s| s == a))
            .to_string(),
        "NUMBER_ADD" => args.iter().map(|n| number(n)).sum::<f64>().to_string(),
        "NUMBER_MUL" => args.iter().map(|n| number(n)).product::<f64>().to_string(),
        "NUMBER_SUB" => (x - y).to_string(),
        "NUMBER_DIV" => (x / y).to_string(),
        "NUMBER_MOD" => (x % y).to_string(),
        "NUMBER_ABS" => x.abs().to_string(),
        "NUMBER_TO_INT" => (match b {
            "向上取整" => x.ceil(),
            "向下取整" => x.floor(),
            _ => (x + 0.5).floor(),
        } as i32)
            .to_string(),
        "NUMBER_RANDOM" => {
            let p = number(c);
            let n = random(x, y);
            if p > 0. {
                ((n / p).round() * p).to_string()
            } else {
                n.to_string()
            }
        }
        "NUMBER_GREATER" => match c {
            "小于" => x < y,
            "等于" => x == y,
            "大于等于" => x >= y,
            "小于等于" => x <= y,
            "不等于" => x != y,
            _ => x > y,
        }
        .to_string(),
        "NUMBER_TO_VALUE_AREA" => format!("{x},{y}"),
        "CHECK_NUMBER_IN_VALUE_AREA" => {
            let (l, r) = range(a);
            (l.min(r)..=r.max(l)).contains(&y).to_string()
        }
        "BOOLEAN_NOT" => (a != "true").to_string(),
        "BOOLEAN_AND" => {
            let cond = &args[..args.len().saturating_sub(2)];
            if v(cond.len()).contains('或') {
                cond.iter().any(|p| p == "true")
            } else {
                cond.iter().all(|p| p == "true")
            }
            .to_string()
        }
        "STRING_APPEND" => args.concat(),
        "STRING_EQUAL" => {
            let (s, t) = if c == "true" {
                (a.to_lowercase(), b.to_lowercase())
            } else {
                (a.into(), b.into())
            };
            if out == "比较值" {
                (s.cmp(&t) as i8).to_string()
            } else if v(3) == "true" {
                re()?.is_match(a).to_string()
            } else {
                (s == t).to_string()
            }
        }
        "STRING_FROM_OBJECT" => a.into(),
        "STRING_TO_NUMBER" => {
            let nums = regex::Regex::new(r"[-+]?d+.?d*")
                .unwrap()
                .find_iter(a)
                .take(65536)
                .map(|m| m.as_str())
                .collect::<Vec<_>>();
            if out == "数值列表" {
                json!(nums).to_string()
            } else {
                nums.first().unwrap_or(&"0").to_string()
            }
        }
        "STRING_SUBSTRING" if a.is_empty() => String::new(),
        "STRING_SUBSTRING" => {
            let s = a.encode_utf16().collect::<Vec<_>>();
            let (i, j) = (
                position(y as i32, s.len()),
                position(number(c) as i32, s.len()),
            );
            String::from_utf16_lossy(&s[i.min(j)..=i.max(j)])
        }
        "STRING_REPLACE" => {
            if (a.len() + 1).saturating_mul(c.len() + 1) > 8_388_608 {
                return Err("替换文本过长".into());
            }
            if v(3) == "true" {
                re()?.replace_all(a, c).into_owned()
            } else {
                a.replace(b, c)
            }
        }
        "STRING_SPLIT" => {
            let mut parts = if v(3) == "true" {
                re()?.split(a).take(65536).collect::<Vec<_>>()
            } else {
                a.split(b).take(65536).collect()
            };
            if c == "true" {
                parts.retain(|s| !s.is_empty())
            }
            json!(parts).to_string()
        }
        "LIST_INDEX_OF" => vec()
            .iter()
            .position(|s| s == b)
            .map_or(0, |n| n + 1)
            .to_string(),
        "LIST_SUBLIST" => {
            let list = vec();
            if list.is_empty() {
                "[]".into()
            } else {
                let l = position(y as i32, list.len());
                let r = position(number(c) as i32, list.len());
                json!(list[l.min(r)..=l.max(r)]).to_string()
            }
        }
        "MAP_MAKE" => json!(args
            .chunks_exact(2)
            .map(|p| (&p[0], &p[1]))
            .collect::<std::collections::BTreeMap<_, _>>())
        .to_string(),
        "MAP_GET" => {
            let data = collections::map(a);
            if out == "结果" {
                data.contains_key(b).to_string()
            } else {
                data.get(b).cloned().unwrap_or_default()
            }
        }
        "MAP_SIZE" => collections::map(a).len().to_string(),
        "MAP_IS_EMPTY" => collections::map(a).is_empty().to_string(),
        "MAP_KEYS" => json!(collections::map(a).keys().collect::<Vec<_>>()).to_string(),
        "MAP_VALUES" => json!(collections::map(a).values().collect::<Vec<_>>()).to_string(),
        "MAP_CONTAIN_KEY" => collections::map(a).contains_key(b).to_string(),
        "MAP_CONTAIN_VALUE" => collections::map(a).values().any(|v| v == b).to_string(),
        "PARSE_JSON" => serde_json::from_str::<Value>(a)
            .map(|v| v.to_string())
            .unwrap_or_default(),
        "STRING_TO_SINGLE_SELECT" => b.to_owned(),
        "POINT_OFFSET" | "AREA_OFFSET" => {
            let p = tuple(a);
            let q = tuple(b);
            let l = p[0].wrapping_add(q[0]);
            let t = p[1].wrapping_add(q[1]);
            if kind == "POINT_OFFSET" {
                format!("({l},{t})")
            } else {
                format!(
                    "{}({l},{t},{},{})",
                    a.split('(').next().unwrap_or_default(),
                    p[2].wrapping_add(q[0]),
                    p[3].wrapping_add(q[1])
                )
            }
        }
        "GET_AREA_RANDOM" => {
            let p = tuple(a);
            format!(
                "({},{})",
                random(p[0] as f64, p[2] as f64).floor(),
                random(p[1] as f64, p[3] as f64).floor()
            )
        }
        "CHECK_AREA_RELATION" | "GET_AREA_INTERSECTION" => {
            let p = tuple(a);
            let q = tuple(b);
            let l = p[0].max(q[0]);
            let t = p[1].max(q[1]);
            let r = p[2].min(q[2]);
            let d = p[3].min(q[3]);
            if kind == "CHECK_AREA_RELATION" {
                if l >= r || t >= d {
                    "不相交"
                } else if [l, t, r, d] == q.as_slice() {
                    "包含"
                } else {
                    "相交"
                }
                .into()
            } else if l >= r || t >= d {
                "(0,0,0,0)".into()
            } else {
                format!(
                    "{}({l},{t},{r},{d})",
                    a.split('(').next().unwrap_or_default()
                )
            }
        }
        "LIST_MAKE" => json!(args).to_string(),
        "LIST_SIZE" => vec().len().to_string(),
        "LIST_IS_EMPTY" => vec().is_empty().to_string(),
        "LIST_REVERSE" => {
            let mut s = vec();
            s.reverse();
            json!(s).to_string()
        }
        "LIST_CONTAIN" => vec().iter().any(|s| s == b).to_string(),
        "LIST_GET" => {
            let s = vec();
            let item = collections::index_of(s.len(), b).and_then(|i| s.get(i));
            if out == "结果" {
                item.is_some().to_string()
            } else {
                item.cloned().unwrap_or_default()
            }
        }
        "POINT_TO_TOUCH" | "POINTS_TO_TOUCH" => {
            let items = if kind == "POINTS_TO_TOUCH" {
                collections::list(a)
            } else {
                args.chunks_exact(2).map(|p| p[0].clone()).collect()
            };
            let mut points = vec![];
            let mut t = 0i64;
            for (i, item) in items.iter().enumerate() {
                let pos = tuple(item);
                let duration = if kind == "POINTS_TO_TOUCH" {
                    if i == 0 && items.len() > 1 {
                        0
                    } else {
                        (y as i64) / items.len().saturating_sub(1).max(1) as i64
                    }
                } else {
                    number(&args[2 * i + 1]) as i64
                };
                if i == 0 && duration != 0 {
                    points.push(json!([0, 0, pos[0], pos[1], 0]))
                }
                t = t.saturating_add(duration.max(if i == 0 && items.len() > 1 { 0 } else { 1 }));
                points.push(json!([
                    t,
                    0,
                    pos[0],
                    pos[1],
                    i32::from(i + 1 == items.len())
                ]));
            }
            json!({"points":points,"width":env["width"],"height":env["height"]}).to_string()
        }
        "POINT_FROM_INT" => format!("({a},{b})"),
        "AREA_FROM_INT" => format!(
            "{}({a},{b},{c},{})",
            env["width"].as_i64().unwrap_or(1080),
            v(3)
        ),
        "AREA_TO_INT" | "POINT_TO_INT" => tuple(a)[match out {
            "上" | "Y" => 1,
            "右" => 2,
            "下" => 3,
            _ => 0,
        }]
        .to_string(),
        "GET_AREA_CENTER" => {
            let p = tuple(a);
            format!("({},{})", p[0].midpoint(p[2]), p[1].midpoint(p[3]))
        }
        "CHECK_AREA_CONTAIN_POS" => {
            let p = tuple(a);
            let q = tuple(b);
            ((p[0]..p[2]).contains(&q[0]) && (p[1]..p[3]).contains(&q[1])).to_string()
        }
        "GET_CURRENT_TIME" | "GET_CURRENT_DATE" if x == 0. => {
            env[out].as_i64().unwrap_or_default().to_string()
        }
        "GET_BATTERY_STATUS" | "GET_SCREEN_STATUS" | "READ_FROM_CLIPBOARD" => {
            env[out].as_str().ok_or("系统数据不可用")?.into()
        }
        _ => return Err(format!("未支持的数据动作：{kind}")),
    })
}
