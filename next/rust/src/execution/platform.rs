//! 主动调用平台动作时使用当前 JNI 工作线程，阻塞期间不占用页面锁。
use super::*;
#[cfg(target_os = "android")]
pub static VM: std::sync::OnceLock<jni::JavaVM> = std::sync::OnceLock::new();
#[cfg(target_os = "android")]
fn invoke(request: &str) -> Result<Value, String> {
    use jni::objects::{JString, JValue};
    let mut env = VM
        .get()
        .ok_or("运行环境未就绪")?
        .get_env()
        .map_err(|_| "执行线程未绑定")?;
    let raw = env
        .with_local_frame(12, |e| -> jni::errors::Result<String> {
            let s = e.new_string(request)?;
            let result = JString::from(
                e.call_static_method(
                    "org/touchtool/next/TaskEffects",
                    "invoke",
                    "(Ljava/lang/String;)Ljava/lang/String;",
                    &[JValue::Object(s.as_ref())],
                )?
                .l()?,
            );
            let text = e.get_string(&result)?;
            Ok(text.into())
        })
        .map_err(|_| {
            let _ = env.exception_clear();
            "平台执行失败"
        })?;
    serde_json::from_str(&raw).map_err(|_| "动作输出格式错误".into())
}
#[cfg(not(target_os = "android"))]
fn invoke(_request: &str) -> Result<Value, String> {
    Err("需要 Android 执行环境".into())
}
pub(super) fn call(a: &Action, args: &[String], env: &Value) -> Result<Value, String> {
    let params = a
        .model
        .as_ref()
        .into_iter()
        .flat_map(|m| m.pins.iter())
        .filter(|p| !p.out && !p.vertical && p.add.is_empty())
        .zip(args)
        .map(|(p, v)| (p.title.as_str(), v))
        .collect::<std::collections::BTreeMap<_, _>>();
    let mut params = json!(params);
    params["_title"] = json!(if a.note.is_empty() {
        a.title()
    } else {
        &a.note
    });
    if let Some(m) = &a.model {
        let branches = m
            .pins
            .iter()
            .filter(|p| p.vertical && p.out && p.add.is_empty())
            .enumerate()
            .filter(|(_, p)| {
                p.title != "默认" && a.wires.iter().any(|(f, _)| *f == field(p.uid, SLOT))
            })
            .map(|(index, p)| json!({"branch":index,"title":p.value,"icon":p.icon}))
            .collect::<Vec<_>>();
        params["_default"] = json!(m
            .pins
            .iter()
            .filter(|p| p.vertical && p.out && p.add.is_empty())
            .count()
            .saturating_sub(1));
        params["_choices"] = json!(branches);
        params["_inputs"]=json!(m.pins.iter().filter(|p|!p.out&&!p.vertical&&p.add.is_empty()).zip(args).filter(|(p,_)|p.dynamic).map(|(p,v)|json!({"title":p.title,"value":v,"uid":p.uid,"kind":p.kind,"options":p.options})).collect::<Vec<_>>());
    }
    let literal = a.definition().id == "SHELL"
        && a.model
            .as_ref()
            .and_then(|m| {
                m.pins
                    .iter()
                    .find(|p| !p.out && !p.vertical && p.add.is_empty())
            })
            .is_some_and(|p| {
                args.first() == Some(&p.value) && !a.linked.contains(&field(p.uid, SLOT))
            });
    let result=invoke(&json!({"_literal":literal,"kind":a.definition().id,"args":args,"params":params,"run":env["run"],"display":env["display"]}).to_string())?;
    if let Some(message) = result["error"].as_str() {
        return Err(message.into());
    }
    Ok(result)
}
pub(super) fn text(v: &Value) -> String {
    match v {
        Value::String(s) => s.clone(),
        Value::Null => String::new(),
        _ => v.to_string(),
    }
}
