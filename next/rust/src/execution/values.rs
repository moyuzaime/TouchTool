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
            if let Some(&wire) = self.inputs.get(&key(i, f)) {
                let (j, slot) = decode(wire);
                let src = self.graph.cards.get(&j).ok_or("数据动作不存在")?;
                let pin = src.port(slot).ok_or("数据针脚不存在")?;
                value = if src.definition().id == "GET_VARIABLE" {
                    self.variables
                        .get(&src.reference.ok_or("变量不存在")?)
                        .cloned()
                        .unwrap_or_else(|| pin.value.clone())
                } else if let Some(v) = self.outputs.get(&j) {
                    v.clone()
                } else {
                    let params = self.args(j, env, path, budget)?;
                    calculate(src.definition().id.as_str(), &pin.title, &params, env)?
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
    let vec = || serde_json::from_str::<Vec<String>>(a).unwrap_or_default();
    let re = || regex::Regex::new(b).map_err(|e| e.to_string());
    Ok(match kind {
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
            let item = s.get(position(y as i32, s.len()));
            if out == "结果" {
                item.is_some().to_string()
            } else {
                item.cloned().unwrap_or_default()
            }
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
