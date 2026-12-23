//! 识别预览只读取本地针脚，保存时重查连线和锁定状态。
use crate::{catalog::*, graph::*};
use serde_json::{json, Value};
use std::collections::BTreeMap;

fn mode(id: &str, p: &Pin) -> Option<&'static str> {
    match (id, p.class(), p.title.as_str()) {
        ("FIND_IMAGE" | "FIND_IMAGES" | "IS_IMAGE_EXIST" | "TOUCH_IMAGE", "PinImage", "目标") => {
            Some("找图测试")
        }
        ("FIND_IMAGE_BATCH", _, "目标列表") => Some("找图测试"),
        ("FIND_COLORS" | "IS_COLOR_EXIST" | "TOUCH_COLOR", "PinColor", _) => Some("颜色测试"),
        ("FIND_NODE" | "IS_NODE_EXIST", "PinNodePathString", _) => Some("控件测试"),
        ("FIND_NODE" | "IS_NODE_EXIST", "PinNodePathTextString", _) => Some("正则路径测试"),
        ("GET_OCR_TEXT" | "FIND_OCR_TEXT" | "IS_OCR_TEXT_EXIST", "PinImage", _) => Some("OCR 测试"),
        _ => None,
    }
}
fn allowed(name: &str, title: &str) -> bool {
    match name {
        "找图测试" => matches!(
            title,
            "相似度"
                | "查找区域"
                | "识别方式"
                | "识别偏好"
                | "匹配算法"
                | "搜索策略"
                | "加速倍率"
                | "层数（0 自动）"
                | "模板比例"
                | "边缘灵敏度"
                | "颜色复核"
                | "原图复核"
                | "最多匹配数"
                | "识图引擎"
                | "限制自研算子单线程"
        ),
        "颜色测试" => matches!(title, "相似度" | "区域限制"),
        "控件测试" => title == "精确身份",
        "OCR 测试" => matches!(title, "模型" | "置信度" | "文本"),
        _ => false,
    }
}
pub(crate) fn request(g: &Graph, p: &Pin) -> Value {
    let (i, _) = decode(g.popup);
    let a = &g.cards[&i];
    if a.model.is_none() {
        return Value::Null;
    }
    let id = a.definition().id.as_str();
    let mut targets = vec![];
    if let Some(name) = mode(id, p) {
        targets.push((i, name))
    } else if matches!(
        (id, p.class()),
        ("GET_IMAGE" | "CROP_IMAGE", "PinArea") | ("LIST_MAKE", "PinImage")
    ) {
        for (out, input) in g.pairs() {
            if decode(out).0 != i {
                continue;
            }
            let (j, f) = decode(input);
            let b = &g.cards[&j];
            if b.locked {
                continue;
            }
            if let Some(q) = b.model.as_ref().and_then(|m| m.pin(f)) {
                if let Some(name) = mode(&b.definition().id, q) {
                    if matches!(
                        (p.class(), name),
                        ("PinArea", "OCR 测试") | ("PinImage", "找图测试")
                    ) {
                        targets.push((j, name))
                    }
                }
            }
        }
    }
    targets.sort_by_key(|&(j, _)| {
        let [x, y] = g.cards[&j].pos;
        (y, x, j)
    });
    targets.dedup();
    let mut rows = vec![];
    for (j, name) in targets {
        let b = &g.cards[&j];
        let mut fields = json!({});
        for q in &b.model.as_ref().unwrap().pins {
            if !q.out && allowed(name, &q.title) {
                fields[&q.title] = json!({"uid":q.uid,"value":q.show(),"options":q.options,"multi":q.multi(),"linked":b.linked.contains(&q.uid)});
            }
        }
        rows.push(json!({"id":j,"name":name,"type":b.definition().id,"title":b.definition().title,"pos":b.pos,"fields":fields}));
    }
    json!(rows)
}
// 调用方与目标可以是同一卡片，合并成一次撤销。
pub(crate) fn save(g: &mut Graph, data: &Value, p: &Pin) -> bool {
    let (i, f) = decode(g.popup);
    let live = request(g, p);
    let item = &data["applied"];
    let Some(row) = item["row"].as_u64() else {
        return false;
    };
    let target = &live[row as usize];
    if live != data["test"] || target.is_null() {
        return false;
    }
    let Some(j) = target["id"].as_i64().map(|v| v as i32) else {
        return false;
    };
    let mut edits = BTreeMap::from([(i, g.cards[&i].clone()), (j, g.cards[&j].clone())]);
    let pin = edits
        .get_mut(&i)
        .unwrap()
        .model
        .as_mut()
        .unwrap()
        .pin_mut(f)
        .unwrap();
    pin.value = data["value"].as_str().unwrap_or_default().into();
    let model = edits.get_mut(&j).unwrap().model.as_mut().unwrap();
    for q in &mut model.pins {
        let field = &target["fields"][&q.title];
        if field["uid"] != q.uid {
            continue;
        }
        let Some(v) = item["values"][&q.title].as_str() else {
            continue;
        };
        if v == field["value"] {
            continue;
        }
        match q.title.as_str() {
            "相似度" | "置信度" if v.parse::<u8>().is_ok_and(|x| x <= 100) => {
                q.value = v.into()
            }
            "层数（0 自动）" if v.parse::<u8>().is_ok_and(|x| x <= 8) => q.value = v.into(),
            "区域限制" | "查找区域" if area(v, 1080, 1920).is_some() => q.value = v.into(),
            "模型" if !v.is_empty() => {
                if !q.options.iter().any(|o| o == v) {
                    q.options.push(v.into())
                }
                q.index = q.options.iter().position(|o| o == v).unwrap() as i32;
                q.value = v.into()
            }
            "文本" => q.value = v.into(),
            _ if q.class() == "PinBoolean" && matches!(v, "true" | "false") => q.value = v.into(),
            _ if q.multi() && v.lines().all(|line| q.options.iter().any(|s| s == line)) => {
                q.value = v.into()
            }
            _ => {
                let Some(idx) = q.options.iter().position(|o| o == v) else {
                    return false;
                };
                q.change(idx)
            }
        }
    }
    let changes: Vec<_> = edits
        .into_iter()
        .filter(|(k, a)| g.cards[k].model != a.model)
        .map(|(k, a)| (k, Some(a)))
        .collect();
    if !changes.is_empty() {
        g.remove_or_update(changes)
    }
    true
}
pub(crate) fn area(value: &str, w: i32, h: i32) -> Option<[i32; 4]> {
    let (base, coords) = value.split_once('(')?;
    let base = base.parse::<u32>().ok()?.max(1);
    let mut r = [0; 4];
    let mut it = coords.strip_suffix(')')?.split(',');
    for (n, v) in r.iter_mut().enumerate() {
        *v = (it.next()?.parse::<i32>().ok()? as f64 * w as f64 / base as f64).round() as i32;
        *v = (*v).clamp(0, if n % 2 == 0 { w } else { h });
    }
    (it.next().is_none() && r[0] < r[2] && r[1] < r[3]).then_some(r)
}

#[cfg(any(test, target_os = "android"))]
#[path = "recognition_engine.rs"]
mod engine;
#[cfg(all(test, not(target_os = "android")))]
use engine::search;
#[cfg(any(test, target_os = "android"))]
pub(crate) use engine::{contour2, external_mask};
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_RecognitionBridge_search<'local>(
    mut env: jni::JNIEnv<'local>,
    _: jni::objects::JObject,
    screen: jni::objects::JIntArray,
    target: jni::objects::JIntArray,
    config: jni::objects::JString,
    cancel: jni::objects::JObject<'local>,
) -> jni::sys::jstring {
    let out = (|| {
        let input: String = env.get_string(&config).ok()?.into();
        let cfg: Value = serde_json::from_str(&input).ok()?;
        let read = |a: &jni::objects::JIntArray| {
            let len = env.get_array_length(a).ok()? as usize;
            if len > 16_000_000 {
                return None;
            }
            let mut v = vec![0; len];
            env.get_int_array_region(a, 0, &mut v).ok()?;
            Some(v)
        };
        let hits = engine::search_kernel(
            &read(&screen)?,
            &read(&target)?,
            &cfg,
            &mut engine::Kernel {
                env: &mut env,
                cancel,
            },
        );
        if env.exception_check().ok()? {
            return None;
        }
        env.new_string(json!(hits).to_string()).ok()
    })();
    out.map_or(std::ptr::null_mut(), |s| s.into_raw())
}

#[cfg(test)]
mod tests {
    use super::*;
    fn graph(id: &str, pin: i32) -> Graph {
        let mut g = Graph::default();
        g.add(Action::from_def(index(id)));
        g.popup = key(0, field(pin, VALUE));
        g
    }
    #[test]
    fn test_targets() {
        for (id, slot, name) in [
            ("FIND_IMAGE", 6, "找图测试"),
            ("TOUCH_IMAGE", 2, "找图测试"),
            ("FIND_COLORS", 6, "颜色测试"),
            ("FIND_NODE", 6, "控件测试"),
            ("FIND_NODE", 13, "正则路径测试"),
            ("FIND_OCR_TEXT", 5, "OCR 测试"),
        ] {
            let g = graph(id, slot);
            let msg: Value = serde_json::from_str(&g.screen_request()).unwrap();
            assert_eq!(msg["test"][0]["name"], name);
        }
        let g = graph("FIND_IMAGE", 5);
        let msg: Value = serde_json::from_str(&g.screen_request()).unwrap();
        assert_eq!(msg["test"], json!([]))
    }
    #[test]
    fn threshold_and_template_are_atomic() {
        let mut g = graph("FIND_IMAGE", 6);
        let mut msg: Value = serde_json::from_str(&g.screen_request()).unwrap();
        msg["value"] = json!("template");
        msg["applied"] = json!({"row":0,"values":{"相似度":"101","识别方式":"标准识别"}});
        assert_eq!(g.screen_result(&msg.to_string()), 0);
        msg["applied"]["values"]["相似度"] = json!("94");
        assert_eq!(g.screen_result(&msg.to_string()), 16);
        let pins = &g.cards[&0].model.as_ref().unwrap().pins;
        assert_eq!(pins[6].value, "template");
        assert_eq!(pins[7].value, "94");
        assert_eq!(pins[15].index, 1);
        g.history(false);
        let pins = &g.cards[&0].model.as_ref().unwrap().pins;
        assert_eq!(pins[6].value, "");
        assert_eq!(pins[7].value, "80");
        assert_eq!(pins[15].index, 0)
    }
    #[test]
    fn pixels_region_and_color() {
        let mut cfg = json!({"kind":"PinImage","type":"FIND_IMAGES","params":{"相似度":"100"},"rect":[0,0,4,2],"width":4,"tw":2});
        let frame = [-1, -2, -1, -2, -3, -4, -3, -4];
        assert_eq!(
            search(&frame, &[-1, -2, -3, -4], &cfg),
            Vec::<[usize; 5]>::new()
        );
        cfg["kind"] = json!("PinColor");
        cfg["tw"] = json!(1);
        cfg["rect"] = json!([2, 0, 4, 2]);
        assert!(search(&frame, &[-4], &cfg).is_empty());
        cfg["width"] = json!(32);
        cfg["rect"] = json!([4, 2, 28, 28]);
        cfg["type"] = json!("TOUCH_COLOR");
        cfg["value"] = json!("(255,255,255)@624..624");
        assert_eq!(search(&[-1; 1024], &[-1], &cfg), vec![[4, 2, 28, 28, 100]]);
        cfg["value"] = json!("(255,255,255)@0..600");
        assert!(search(&[-1; 1024], &[-1], &cfg).is_empty());
        assert_eq!(
            area("1080(10,20,800,1920)", 540, 800),
            Some([5, 10, 400, 800])
        );
    }
    #[test]
    fn linked_ocr_area_saves_one_history_entry() {
        let mut g = graph("GET_IMAGE", 3);
        g.add(Action::from_def(index("FIND_OCR_TEXT")));
        g.connect(key(0, field(5, SLOT)), key(1, field(5, SLOT)));
        g.popup = key(0, field(3, VALUE));
        let mut msg: Value = serde_json::from_str(&g.screen_request()).unwrap();
        assert_eq!(msg["test"][0]["name"], "OCR 测试");
        msg["applied"] = json!({"row":0,"values":{"文本":"文字","置信度":"65"}});
        msg["value"] = json!("1080(1,2,3,4)");
        assert_eq!(g.screen_result(&msg.to_string()), 16);
        assert_eq!(g.cards[&1].model.as_ref().unwrap().pins[6].value, "文字");
        g.history(false);
        assert_eq!(g.cards[&1].model.as_ref().unwrap().pins[6].value, "");
        assert_ne!(
            g.cards[&0].model.as_ref().unwrap().pins[3].value,
            "1080(1,2,3,4)"
        );
    }
}
