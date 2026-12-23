//! 启动卡事件只在启用的根任务中匹配。Android 按配置注册系统回调，事件值随本次执行副本传递。
use crate::{
    catalog::{field, Pin, SLOT},
    graph::{key, Action},
    Runtime,
};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::time::Instant;

#[derive(Default)]
pub(crate) struct Triggers {
    last: HashMap<String, Instant>,
    ssid: HashMap<(u64, i32), String>,
}

// 与 TaskInfoSummary 一致，通知走独立通道，不能合并两条连续通知。
impl Triggers {
    fn accept(&mut self, kind: &str, now: Instant) -> bool {
        if !matches!(kind, "BATTERY_START" | "NETWORK_START") {
            return true;
        }
        if self
            .last
            .get(kind)
            .is_some_and(|t| now.saturating_duration_since(*t).as_millis() < 300)
        {
            return false;
        }
        self.last.insert(kind.into(), now);
        true
    }
}

fn values(a: &Action) -> Option<&[Pin]> {
    if !a.definition().start || a.manual {
        return None;
    }
    let pins = &a.model.as_ref()?.pins;
    (pins.len() >= a.definition().pins.len() && pins.first()?.value == "true").then_some(pins)
}
fn ssid(text: &str) -> &str {
    let s = text.trim().trim_matches('"');
    if s.eq_ignore_ascii_case("<unknown ssid>") {
        ""
    } else {
        s
    }
}
fn int(p: &Pin) -> i64 {
    p.value.parse().unwrap_or(0)
}
// 通用项将指定包和界面反转为排除项，按包触发时不能误用单个界面。
fn includes(p: &Pin, pkg: &str, activity: &str) -> bool {
    if pkg.is_empty() {
        return false;
    }
    if p.value.is_empty() {
        return p.widget.get(2) == Some(&120.);
    }
    let Ok(list) = serde_json::from_str::<Vec<Value>>(&p.value) else {
        return false;
    };
    let common = list.iter().any(|a| a["pkg"] == "top.bogey.common");
    let matched = list.iter().any(|a| {
        a["pkg"] == pkg
            && (common && activity.is_empty()
                || a["classes"].as_array().is_none_or(|classes| {
                    classes.is_empty() || classes.iter().any(|v| v == activity)
                }))
    });
    common != matched
}

impl Runtime {
    // 订阅只发出系统侧调度需要的参数，鉴权令牌、应用选择和变量内容始终留在 Rust。
    pub(crate) fn trigger_config(&mut self) -> Value {
        self.sync_roots();
        let mut plans = Vec::new();
        let mut networks = HashSet::new();
        let mut kinds = HashSet::new();
        for (row, &task) in self.picker_shared.roots().iter().enumerate() {
            let Some(g) = self.document(task) else {
                continue;
            };
            for (&entry, a) in &g.cards {
                let Some(p) = values(a) else {
                    continue;
                };
                let kind = a.definition().id.as_str();
                let mut plan = json!({"task":task,"entry":entry,"kind":kind});
                match kind {
                    "BROADCAST_START" => {
                        if p[5].value.is_empty() {
                            continue;
                        }
                        plan["action"] = json!(p[5].value);
                    }
                    "NETWORK_START" => {
                        let target = ssid(&p[6].value);
                        plan["filtered"] = json!(!target.is_empty());
                        if !target.is_empty() {
                            networks.insert((task, entry));
                        }
                    }

                    "CRON_TRIGGER" => {
                        if p[5].value.trim().is_empty() {
                            continue;
                        }
                        plan["cron"] = json!(p[5].value);
                        plan["utc"] = json!(p[6].index == 1);
                        plan["catchUp"] = json!(p[7].index == 1);
                    }
                    "RECEIVED_SHARE_START" | "OUT_CALL_START" => {
                        plan["title"] = json!(self
                            .tasks
                            .get(row)
                            .map(|t| t.0.as_str())
                            .unwrap_or_default());
                        let formats = p
                            .iter()
                            .filter(|pin| pin.out && pin.dynamic && !pin.vertical)
                            .map(|pin| pin.class())
                            .collect::<Vec<_>>();
                        if kind == "RECEIVED_SHARE_START"
                            && !formats
                                .iter()
                                .any(|k| matches!(*k, "PinString" | "PinImage"))
                        {
                            continue;
                        }
                        plan["formats"] = json!(formats);
                    }
                    "TIME_START" => {
                        plan["date"] = json!(int(&p[6]));
                        plan["time"] = json!(int(&p[7]));
                        plan["period"] = json!(int(&p[8]));
                    }
                    "COUNTDOWN_START" => {
                        if int(&p[5]) <= 0 {
                            continue;
                        }
                        plan["duration"] = json!(int(&p[5]));
                    }
                    "SENSOR_START" => plan["sensor"] = json!(p[5].index),
                    "INVERT_START" => {
                        plan["angle"] = json!(p[5].index);
                        plan["wake"] = json!(p[7].value == "true");
                        plan["limits"] = json!(p[8..14].iter().map(int).collect::<Vec<_>>());
                    }
                    "GAMEPAD_START" => {
                        if p[5].value.is_empty() {
                            continue;
                        }
                        plan["button"] = json!(p[5].value);
                        plan["mode"] = json!(p[6].index);
                        plan["threshold"] = json!(threshold(&p[7]));
                    }
                    "SUNRISE_SUNSET_START" => {
                        plan["type"] = json!(p[5].index);
                        plan["offset"] = json!(int(&p[6]));
                    }
                    "UDP_RECEIVE_START" | "HTTP_SERVER_START" => {
                        plan["port"] = json!(int(&p[5]));
                        // 不向系统订阅表传递令牌，仅通知是否允许绑定非本地地址。
                        plan["lan"] = json!(network_configured(kind, p));
                    }
                    _ => {}
                }
                kinds.insert(kind);
                plans.push(plan);
            }
        }
        self.triggers.ssid.retain(|k, _| networks.contains(k));
        self.triggers.last.retain(|k, _| kinds.contains(k.as_str()));
        Value::Array(plans)
    }

    // 再次核验当前卡片，已移除或已禁用的旧订阅即使回调在途也不能执行。
    pub(crate) fn trigger_events(&mut self, text: &str) -> Value {
        let Ok(e) = serde_json::from_str::<Value>(text) else {
            return json!([]);
        };
        let Some(kind) = e["kind"].as_str() else {
            return json!([]);
        };
        if kind == "RESET" {
            self.triggers = Triggers::default();
            return json!([]);
        }
        if !self.triggers.accept(kind, Instant::now()) {
            return json!([]);
        }
        let mut state = std::mem::take(&mut self.triggers);
        let mut ready = Vec::new();
        for &task in self.picker_shared.roots() {
            if e["task"].as_u64().is_some_and(|id| id != task) {
                continue;
            }
            let Some(g) = self.document(task) else {
                continue;
            };
            for (&entry, a) in &g.cards {
                if a.definition().id != kind
                    || e["entry"].as_i64().is_some_and(|n| n != entry as i64)
                {
                    continue;
                }
                let Some(p) = values(a) else {
                    continue;
                };
                if let Some(v) = state.check((task, entry), kind, p, &e) {
                    ready.push((task, entry, p[1].index, v));
                }
            }
        }
        self.triggers = state;
        Value::Array(
            ready
                .into_iter()
                .map(|(t, i, r, v)| self.start_trigger(t, i, r, v))
                .collect(),
        )
    }
}

// 共用端口时也要逐卡复核，不能让其他卡的监听范围扩大空令牌卡的权限。
fn network_configured(kind: &str, pins: &[Pin]) -> bool {
    let field = if kind == "HTTP_SERVER_START" { 7 } else { 6 };
    !pins[field].value.trim().is_empty()
}

fn threshold(p: &Pin) -> i64 {
    let t = int(p);
    if t > 0 {
        t
    } else {
        500
    }
}

impl Triggers {
    // 一次匹配生成本卡输出快照，键为完整槽位编号，多个任务的动态针脚不会互串。
    fn check(
        &mut self,
        id: (u64, i32),
        kind: &str,
        p: &[Pin],
        e: &Value,
    ) -> Option<HashMap<i32, String>> {
        let mut out = HashMap::new();
        let mut put = |n: usize, v: String| {
            out.insert(key(id.1, field(p[n].uid, SLOT)), v);
        };
        let s = |name: &str| e[name].as_str().unwrap_or_default();
        let num = |name: &str| e[name].as_i64().unwrap_or(-1);
        let yes = |name: &str| e[name].as_bool() == Some(true);
        let targeted = e["task"].as_u64() == Some(id.0) && e["entry"].as_i64() == Some(id.1 as i64);
        match kind {
            "BATTERY_START" | "SCREEN_START" => {
                put(5, p[5].options.get(num("state") as usize)?.clone());
                if kind == "BATTERY_START" {
                    put(6, e["percent"].as_i64()?.to_string());
                }
            }
            "NETWORK_START" => {
                let states = e["states"].as_array()?;
                let target = ssid(&p[6].value);
                if !target.is_empty() {
                    if !states.iter().any(|t| t == "WIFI") || ssid(s("ssid")) != target {
                        self.ssid.remove(&id);
                        return None;
                    }
                    if self.ssid.get(&id).is_some_and(|v| v == target) {
                        return None;
                    }
                    self.ssid.insert(id, target.into());
                }
                put(5, e["states"].to_string());
            }
            "BLUETOOTH_START" => {
                if p[8].value == "true" && !yes("active") {
                    return None;
                }
                let target = p[7].value.trim();
                if !target.is_empty()
                    && !target.replace('-', ":").eq_ignore_ascii_case(s("address"))
                    && target.to_lowercase() != s("name").trim().to_lowercase()
                {
                    return None;
                }
                put(5, s("name").into());
                put(6, yes("active").to_string());
            }
            "BROADCAST_START" => {
                if s("action").is_empty() || s("action") != p[5].value {
                    return None;
                }
                put(
                    6,
                    if e["extras"].is_object() {
                        e["extras"].to_string()
                    } else {
                        "{}".into()
                    },
                );
            }
            "APPLICATION_INSTALLED_START" => {
                if num("type") != p[5].index as i64 || s("pkg").is_empty() {
                    return None;
                }
                put(6, s("pkg").into());
            }
            "APPLICATION_START"
            | "APPLICATION_QUIT_START"
            | "APPLICATION_FREEFORM_START"
            | "NOTIFICATION_START" => {
                let package = s("pkg");
                let activity = if matches!(kind, "APPLICATION_START" | "APPLICATION_QUIT_START") {
                    s("activity")
                } else {
                    ""
                };
                if !includes(&p[5], package, activity) {
                    return None;
                }
                let classes: Vec<_> = (!activity.is_empty())
                    .then_some(activity)
                    .into_iter()
                    .collect();
                let app = json!([{"pkg":package,"classes":classes}]).to_string();
                if kind == "NOTIFICATION_START" {
                    if num("type") != p[6].index as i64 {
                        return None;
                    }
                    put(7, app);
                    put(8, e["text"].as_str()?.into());
                    put(9, e["details"].to_string());
                } else {
                    put(if kind == "APPLICATION_START" { 7 } else { 6 }, app);
                }
            }
            "VOLUME_KEY_START" | "MEDIA_BUTTON_START" => {
                let keys: &[i64] = if kind == "VOLUME_KEY_START" {
                    &[24, 25]
                } else {
                    &[85, 87, 88]
                };
                if num("code") != *keys.get(p[5].index as usize)? {
                    return None;
                }
            }
            "GAMEPAD_START" => {
                if p[5].value.is_empty()
                    || p[5].value != s("button")
                    || num("mode") != p[6].index as i64
                    || num("mode") == 2 && num("hold") != threshold(&p[7])
                {
                    return None;
                }
                if p[8].index != 0
                    && (if p[9].value.is_empty() {
                        p[10].value.is_empty() || p[10].value != s("name")
                    } else {
                        p[9].value != s("descriptor")
                    })
                {
                    return None;
                }
                put(11, s("label").into());
                put(12, p[12].options.get(p[6].index as usize)?.clone());
                put(13, s("name").into());
                put(14, s("button").into());
            }
            "INVERT_START" => {
                let deviation = e["value"].as_f64()?;
                let max = [30., 40., 55.].get(p[5].index as usize)?;
                if !targeted
                    || !(0.0..=*max).contains(&deviation)
                    || yes("wake") && p[7].value != "true"
                    || p[6].value == "true" && !yes("scope")
                {
                    return None;
                }
                put(14, deviation.to_string());
            }
            "SENSOR_START" => {
                let sensor = num("type");
                let value = e["value"].as_f64()?;
                if sensor != p[5].index as i64 || p[9].value == "true" && !yes("scope") {
                    return None;
                }
                let limit = p[7].value.parse::<f64>().unwrap_or_default();
                let limit = if limit > 0. {
                    limit
                } else {
                    *[20., 0., 1., 100.].get(sensor as usize)?
                };
                let signal = match sensor {
                    0 | 3 if value >= limit => value,
                    2 if value <= limit => value,
                    1 if num("direction") > 0
                        && num("direction") & *[1, 2, 4].get(p[6].index as usize)? != 0 =>
                    {
                        num("direction") as f64
                    }
                    _ => return None,
                };
                put(8, signal.to_string());
            }
            "LOGCAT_START" => {
                if p[5].value.is_empty()
                    || !s("line")
                        .to_lowercase()
                        .contains(&p[5].value.to_lowercase())
                {
                    return None;
                }
                put(6, s("line").into());
            }
            "VARIABLE_CHANGE_START" => {
                let target = p[5]
                    .object_id
                    .map(|v| v.to_string())
                    .unwrap_or_else(|| p[5].value.clone());
                if s("id").is_empty() || !target.is_empty() && target != s("id") {
                    return None;
                }
                put(6, s("value").into());
            }
            "UDP_RECEIVE_START" | "HTTP_SERVER_START" => {
                let port = int(&p[5]);
                if !(1..=65535).contains(&num("port"))
                    || port > 0 && num("port") != port
                    || !yes("loopback") && !network_configured(kind, p)
                {
                    return None;
                }
                if kind == "UDP_RECEIVE_START" {
                    if !s("content").starts_with(&p[6].value) {
                        return None;
                    }
                    put(7, s("address").into());
                    put(8, s("content").into());
                } else {
                    if !s("path").starts_with(&p[6].value)
                        || !p[7].value.is_empty() && e["headers"]["Token"] != p[7].value
                    {
                        return None;
                    }
                    put(8, s("method").into());
                    put(9, s("path").into());
                    put(10, e["headers"].to_string());
                    put(11, s("body").into());
                }
            }
            "TIME_START" | "COUNTDOWN_START" | "SUNRISE_SUNSET_START" if targeted => {}
            "CRON_TRIGGER" if targeted => {
                put(8, e["next"].as_i64()?.to_string());
            }
            "OUT_CALL_START" if targeted => {
                for (i, pin) in p
                    .iter()
                    .enumerate()
                    .filter(|(_, p)| p.dynamic && p.out && !p.vertical)
                {
                    if !pin.value.is_empty() {
                        if let Some(value) =
                            e["params"].get(pin.value.as_str()).and_then(Value::as_str)
                        {
                            put(i, value.into());
                        }
                    }
                }
            }
            "RECEIVED_SHARE_START" if targeted => {
                let class = match s("format") {
                    "PinString" => "PinString",
                    "PinImage" => "PinImage",
                    _ => return None,
                };
                let n = p.iter().position(|pin| {
                    pin.dynamic && pin.out && !pin.vertical && pin.class() == class
                })?;
                put(n, e["value"].as_str()?.into());
            }
            _ => return None,
        }
        Some(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::catalog::{index, Model, CAT};
    use std::time::Duration;

    fn pins(name: &str) -> Vec<Pin> {
        Model::new(index(name)).pins
    }

    #[test]
    fn disabled_cards_and_removed_callbacks_do_not_launch() {
        let mut r = Runtime::default();
        r.attach(1, 0, 0);
        let cards = &mut r.demo.graph.cards;
        cards.clear();
        for (i, _) in CAT.cards.iter().enumerate().filter(|(_, d)| d.start) {
            let mut card = Action::from_def(i);
            if let Some(m) = card.model.as_mut() {
                m.pins[0].value = "false".into();
            }
            cards.insert(i as i32, card);
        }
        assert_eq!(r.trigger_config(), json!([]));
        let screen = index("SCREEN_START") as i32;
        let event = r#"{"kind":"SCREEN_START","state":1}"#;
        assert_eq!(r.trigger_events(event), json!([]));
        r.demo
            .graph
            .cards
            .get_mut(&screen)
            .unwrap()
            .model
            .as_mut()
            .unwrap()
            .pins[0]
            .value = "true".into();
        assert_eq!(r.trigger_config()[0]["entry"], screen);
        assert_eq!(r.trigger_events(event)[0]["run"], 1);
        r.demo.graph.cards.remove(&screen);
        assert_eq!(r.trigger_events(event), json!([]));
        assert_eq!(r.trigger_config(), json!([]));
    }

    #[test]
    fn three_restart_modes_and_scoped_timers() {
        let mut r = Runtime::default();
        r.attach(1, 0, 0);
        r.demo.graph.cards.clear();
        let mut a = Action::from_def(index("COUNTDOWN_START"));
        a.model.as_mut().unwrap().pins[5].value = "5000".into();
        r.demo.graph.cards.insert(4, a);
        let target = r.trigger_config()[0].clone();
        assert_eq!(target["duration"], 5000);
        let event = target.to_string();
        assert_eq!(r.trigger_events(r#"{"kind":"COUNTDOWN_START"}"#), json!([]));
        assert_eq!(r.trigger_events(&event)[0]["run"], 1);
        let change = |r: &mut Runtime, value| {
            r.demo
                .graph
                .cards
                .get_mut(&4)
                .unwrap()
                .model
                .as_mut()
                .unwrap()
                .pins[1]
                .index = value
        };
        change(&mut r, 1);
        assert_eq!(r.trigger_events(&event), json!([{}]));
        change(&mut r, 2);
        let job = r.trigger_events(&event);
        assert_eq!(job[0]["run"], 2);
        assert_eq!(job[0]["stops"], json!([]));
        change(&mut r, 0);
        let job = r.trigger_events(&event);
        assert_eq!(job[0]["run"], 3);
        assert_eq!(job[0]["stops"].as_array().unwrap().len(), 2);
    }

    #[test]
    fn debounce_is_per_class_and_does_not_drop_notifications() {
        let mut state = Triggers::default();
        let t = Instant::now();
        for kind in ["BATTERY_START", "NETWORK_START"] {
            assert!(state.accept(kind, t));
            assert!(!state.accept(kind, t + Duration::from_millis(299)));
            assert!(state.accept(kind, t + Duration::from_millis(300)));
        }
        for _ in 0..2 {
            assert!(state.accept("NOTIFICATION_START", t));
            assert!(state.accept("BROADCAST_START", t));
        }
    }

    #[test]
    fn network_filter_tracks_per_card_and_resets_on_disconnect() {
        let mut state = Triggers::default();
        let mut p = pins("NETWORK_START");
        p[6].value = "  Office  ".into();
        let connected = json!({"states":["WIFI","VPN"],"ssid":format!("{}Office{}",'"','"')});
        let disconnected = json!({"states":["NONE"],"ssid":"Office"});
        let mut check = |n, e: &Value| state.check((1, n), "NETWORK_START", &p, e);
        let out = check(2, &connected).unwrap();
        assert_eq!(out[&key(2, field(5, SLOT))], r#"["WIFI","VPN"]"#);
        assert!(check(2, &connected).is_none());
        assert!(check(3, &connected).is_some());
        assert!(check(2, &disconnected).is_none());
        assert!(check(2, &connected).is_some());
    }

    #[test]
    fn event_outputs_are_snapshot_values_and_filters_match() {
        let mut state = Triggers::default();
        let battery = state
            .check(
                (1, 2),
                "BATTERY_START",
                &pins("BATTERY_START"),
                &json!({"state":1,"percent":90}),
            )
            .unwrap();
        assert_eq!(battery[&key(2, field(5, SLOT))], "充电中");
        assert_eq!(battery[&key(2, field(6, SLOT))], "90");
        let mut p = pins("BLUETOOTH_START");
        p[7].value = "aa-bb".into();
        p[8].value = "true".into();
        assert!(state
            .check(
                (1, 2),
                "BLUETOOTH_START",
                &p,
                &json!({"active":false,"address":"AA:BB"})
            )
            .is_none());
        assert!(state
            .check(
                (1, 2),
                "BLUETOOTH_START",
                &p,
                &json!({"active":true,"address":"AA:BB"})
            )
            .is_some());
        let mut p = pins("BROADCAST_START");
        p[5].value = "test.event".into();
        let result = state
            .check(
                (1, 2),
                "BROADCAST_START",
                &p,
                &json!({"action":"test.event","extras":{"n":"1"}}),
            )
            .unwrap();
        assert_eq!(result[&key(2, field(6, SLOT))], r#"{"n":"1"}"#);
        let mut p = pins("HTTP_SERVER_START");
        p[5].value = "8400".into();
        p[6].value = "/api".into();
        p[7].value = "sample".into();
        let mut req = json!({"path":"/api/test","port":8400,"headers":{}});
        assert!(state.check((1, 2), "HTTP_SERVER_START", &p, &req).is_none());
        req["headers"]["Token"] = json!("sample");
        assert!(state.check((1, 2), "HTTP_SERVER_START", &p, &req).is_some());
    }

    #[test]
    fn network_filters_are_per_action_on_shared_ports() {
        let mut state = Triggers::default();
        for kind in ["HTTP_SERVER_START", "UDP_RECEIVE_START"] {
            let mut p = pins(kind);
            p[5].value = "8900".into();
            p[6].value.clear();
            if kind == "HTTP_SERVER_START" {
                p[7].value.clear();
            }
            let mut e = json!({"port":8900,"path":"/test","content":"msg:value","headers":{}});
            assert!(!network_configured(kind, &p));
            assert!(state.check((1, 3), kind, &p, &e).is_none());
            e["loopback"] = json!(true);
            assert!(state.check((1, 3), kind, &p, &e).is_some());
            e["loopback"] = json!(false);
            if kind == "UDP_RECEIVE_START" {
                p[6].value = "msg:".into();
            } else {
                p[7].value = "secret".into();
                e["headers"]["Token"] = json!("secret");
            }
            assert!(network_configured(kind, &p));
            assert!(state.check((1, 3), kind, &p, &e).is_some());
            e["port"] = json!(8901);
            assert!(state.check((1, 3), kind, &p, &e).is_none());
            p[5].value = "0".into();
            assert!(state.check((1, 3), kind, &p, &e).is_some());
            e["content"] = json!("other");
            e["headers"]["Token"] = json!("wrong");
            assert!(state.check((1, 3), kind, &p, &e).is_none());
        }
    }

    #[test]
    fn app_classes_and_common_exclusions() {
        let mut p = pins("APPLICATION_START");
        assert!(includes(&p[5], "demo", "A"));
        p[5].value = json!([{"pkg":"demo","classes":["A"]}]).to_string();
        assert!(includes(&p[5], "demo", "A"));
        assert!(!includes(&p[5], "demo", ""));
        assert!(!includes(&p[5], "demo", "B"));
        p[5].value =
            json!([{"pkg":"top.bogey.common","classes":[]},{"pkg":"demo","classes":["A"]}])
                .to_string();
        assert!(!includes(&p[5], "demo", "A"));
        assert!(includes(&p[5], "demo", "B"));
    }

    #[test]
    fn sensor_default_thresholds_and_gamepad_device() {
        let mut state = Triggers::default();
        let mut p = pins("SENSOR_START");
        for (n, x, y) in [(0, 20., 19.), (2, 1., 2.), (3, 100., 99.)] {
            p[5].index = n;
            assert!(state
                .check((1, 1), "SENSOR_START", &p, &json!({"type":n,"value":x}))
                .is_some());
            assert!(state
                .check((1, 1), "SENSOR_START", &p, &json!({"type":n,"value":y}))
                .is_none());
        }
        let mut p = pins("GAMEPAD_START");
        p[5].value = "DPAD_UP".into();
        p[6].index = 2;
        p[8].index = 1;
        p[9].value = "pad".into();
        let mut event = json!({"mode":2,"button":"DPAD_UP","descriptor":"pad","hold":499});
        assert!(state.check((1, 1), "GAMEPAD_START", &p, &event).is_none());
        event["hold"] = json!(500);
        assert!(state.check((1, 1), "GAMEPAD_START", &p, &event).is_some());
        event["descriptor"] = json!("other");
        assert!(state.check((1, 1), "GAMEPAD_START", &p, &event).is_none());
    }

    #[test]
    fn targeted_calls_cannot_fan_out_or_write_builtin_pins() {
        let mut state = Triggers::default();
        let mut incoming = pins("OUT_CALL_START");
        incoming.push(Pin {
            uid: 17,
            value: "名称".into(),
            title: "针脚名".into(),
            kind: "PinString/STRING/NORMAL".into(),
            out: true,
            dynamic: true,
            ..Default::default()
        });
        let mut e = json!({"params":{"名称":"样例","启用":"false"}});
        assert!(state
            .check((3, 4), "OUT_CALL_START", &incoming, &e)
            .is_none());
        e["task"] = json!(3);
        e["entry"] = json!(4);
        let out = state
            .check((3, 4), "OUT_CALL_START", &incoming, &e)
            .unwrap();
        assert_eq!(out.len(), 1);
        assert_eq!(out[&key(4, field(17, SLOT))], "样例");
        assert!(state
            .check((3, 5), "OUT_CALL_START", &incoming, &e)
            .is_none());
        let mut shared = pins("RECEIVED_SHARE_START");
        e["format"] = json!("PinString");
        e["value"] = json!("文本");
        assert!(state
            .check((3, 4), "RECEIVED_SHARE_START", &shared, &e)
            .is_none());
        shared.push(incoming.pop().unwrap());
        assert!(state
            .check((3, 4), "RECEIVED_SHARE_START", &shared, &e)
            .is_some());
        e["format"] = json!("PinImage");
        assert!(state
            .check((3, 4), "RECEIVED_SHARE_START", &shared, &e)
            .is_none());
    }
    #[test]
    fn cron_and_timer_configs_are_scoped() {
        let mut r = Runtime::default();
        r.attach(1, 0, 0);
        let mut cron = Action::from_def(index("CRON_TRIGGER"));
        let pins = &mut cron.model.as_mut().unwrap().pins;
        pins[5].value = "0 9 * * 1-5".into();
        pins[6].index = 1;
        pins[7].index = 1;
        r.demo.graph.cards.clear();
        r.demo.graph.cards.insert(3, cron);
        let plan = r.trigger_config()[0].clone();
        assert_eq!(plan["cron"], "0 9 * * 1-5");
        assert_eq!(plan["utc"], true);
        assert_eq!(plan["catchUp"], true);
        assert_eq!(r.trigger_events(&plan.to_string()), json!([]));
        let mut event = plan;
        event["next"] = json!(1700000000000i64);
        assert_eq!(r.trigger_events(&event.to_string())[0]["run"], 1);
    }
}
