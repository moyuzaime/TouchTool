//! JNI 边界。UI 线程修改短状态，渲染线程持有原生窗口和图形设备。
use super::{gpu::Gpu, scene::Item, *};
use jni::{
    objects::{JByteArray, JObject, JString, JValue},
    sys::{jlong, jstring},
    JNIEnv,
};
use std::{
    cell::RefCell,
    ffi::c_void,
    ptr::NonNull,
    sync::{LazyLock, Mutex, MutexGuard},
};

// 在释放运行时锁后通知后台保存线程，绘制与移动事件不入队。
struct Changed(bool);
impl Drop for Changed {
    fn drop(&mut self) {
        if self.0 {
            persistence::changed();
        }
    }
}
static CORE: LazyLock<Mutex<Runtime>> = LazyLock::new(Default::default);
pub(crate) fn core() -> MutexGuard<'static, Runtime> {
    CORE.lock().unwrap_or_else(|e| e.into_inner())
}
thread_local! {static OUTPUT:RefCell<HashMap<u64,Output>>=RefCell::new(HashMap::new());}

#[link(name = "android")]
extern "C" {
    fn ANativeWindow_fromSurface(
        env: *mut jni::sys::JNIEnv,
        surface: jni::sys::jobject,
    ) -> *mut c_void;
    fn ANativeWindow_release(window: *mut c_void);
    fn ANativeWindow_setBuffersGeometry(window: *mut c_void, w: i32, h: i32, format: i32) -> i32;
    fn ANativeWindow_lock(window: *mut c_void, out: *mut Buffer, dirty: *mut c_void) -> i32;
    fn ANativeWindow_unlockAndPost(window: *mut c_void) -> i32;
}
#[repr(C)]
#[derive(Default)]
struct Buffer {
    width: i32,
    height: i32,
    stride: i32,
    format: i32,
    bits: *mut u8,
    reserved: [u32; 6],
}
struct Native(NonNull<c_void>);
impl Drop for Native {
    fn drop(&mut self) {
        // fromSurface 成功时恰好增加一个强引用。
        unsafe { ANativeWindow_release(self.0.as_ptr()) }
    }
}
struct Output {
    gpu: Option<Gpu>,
    window: Native,
    requested: bool,
    size: (u32, u32),
}
// 保留原有单通道字形图集，照片与应用图标单独按实际占用行上传。
pub const ATLAS_WIDTH: usize = 2048;
#[derive(Default)]
struct Cursor {
    x: usize,
    y: usize,
    row: usize,
}
pub struct Quad {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
    pub r: f32,
    pub rgb: u32,
    pub u: usize,
    pub v: usize,
    pub text: bool,
    pub rgba: bool,
}
pub struct Batch {
    pub items: Vec<Quad>,
    pub alpha: Vec<u8>,
    pub rgba: Vec<u8>,
}

impl Batch {
    // 只向系统请求每种字形布局一次。多张卡片共享图集坐标。
    fn prepare(
        env: &mut JNIEnv,
        host: &JObject,
        items: Vec<Item>,
        d: f32,
    ) -> jni::errors::Result<Self> {
        let mut cache = HashMap::new();
        let mut result = Self {
            items: Vec::new(),
            alpha: vec![0; ATLAS_WIDTH],
            rgba: vec![],
        };
        let mut cursors = [Cursor::default(), Cursor::default()];
        for item in items {
            let b = item.bounds;
            let mut q = Quad {
                x: (b.x * d).round(),
                y: (b.y * d).round(),
                w: (b.w * d).round().max(1.),
                h: (b.h * d).round().max(1.),
                r: item.radius * d,
                rgb: item.color,
                u: 0,
                v: 0,
                text: !item.text.is_empty(),
                rgba: false,
            };
            if q.text {
                let w = (q.w as usize).min(ATLAS_WIDTH);
                let h = (q.h as usize).min(512);
                q.w = w as f32;
                q.h = h as f32;
                let key = (item.text, w, h, (item.size * d).round() as i32);
                q.rgba = key.3 < 0 && (key.0.starts_with("app:") || key.0.starts_with("photo:"));
                if let Some(&(u, v)) = cache.get(&key) {
                    q.u = u;
                    q.v = v
                } else {
                    let cursor = &mut cursors[usize::from(q.rgba)];
                    if cursor.x + w > ATLAS_WIDTH {
                        cursor.x = 0;
                        cursor.y += cursor.row;
                        cursor.row = 0;
                    }
                    let (x, y) = (cursor.x, cursor.y);
                    if y + h > 2048 {
                        continue;
                    }
                    let label = env.auto_local(env.new_string(&key.0)?);
                    let mask = env
                        .call_method(
                            host,
                            "glyphs",
                            "(Ljava/lang/String;III)[B",
                            &[
                                JValue::Object(&label),
                                JValue::Int(w as i32),
                                JValue::Int(h as i32),
                                JValue::Int(key.3),
                            ],
                        )?
                        .l()?;
                    let mask = env.auto_local(JByteArray::from(mask));
                    let bytes = env.convert_byte_array(&*mask)?;
                    let (atlas, channels) = if q.rgba {
                        (&mut result.rgba, 4)
                    } else {
                        (&mut result.alpha, 1)
                    };
                    let stride = w * channels;
                    if bytes.len() != stride * h {
                        continue;
                    }
                    cursor.row = cursor.row.max(h);
                    atlas.resize((y + cursor.row) * ATLAS_WIDTH * channels, 0);
                    for (j, line) in bytes.chunks_exact(stride).enumerate() {
                        let p = ((y + j) * ATLAS_WIDTH + x) * channels;
                        atlas[p..p + stride].copy_from_slice(line)
                    }
                    q.u = x;
                    q.v = y;
                    cache.insert(key, (x, y));
                    cursor.x += w;
                }
            }
            result.items.push(q)
        }
        Ok(result)
    }
    // 软件路径直接画入平台提供的 RGBA8888 缓冲区，尊重行跨度。
    fn software(&self, out: &mut Output, w: u32, h: u32) -> bool {
        let win = out.window.0.as_ptr();
        let mut buf = Buffer::default();
        // 锁定期间持有独占窗口引用，无跨帧指针。
        unsafe {
            if out.size != (w, h) {
                if ANativeWindow_setBuffersGeometry(win, w as i32, h as i32, 1) != 0 {
                    return false;
                }
                out.size = (w, h)
            }
            if ANativeWindow_lock(win, &mut buf, std::ptr::null_mut()) != 0 {
                return false;
            }
        }
        struct Unlock(*mut c_void);
        impl Drop for Unlock {
            fn drop(&mut self) {
                unsafe {
                    ANativeWindow_unlockAndPost(self.0);
                }
            }
        }
        let _guard = Unlock(win);
        if buf.width != w as i32
            || buf.height != h as i32
            || buf.stride < buf.width
            || buf.stride > 32768
            || buf.format != 1
            || buf.bits.is_null()
        {
            return false;
        }
        // 按有效行而非整个 stride 构造切片，最后一行不读取尾部填充。
        for y in 0..h as usize {
            unsafe {
                std::ptr::write_bytes(buf.bits.add(y * buf.stride as usize * 4), 0, w as usize * 4)
            }
        }
        for q in &self.items {
            let width = q.w as usize;
            let height = q.h as usize;
            let x = q.x as i32;
            let y = q.y as i32;
            let r = q.r.min(q.w.min(q.h) * 0.5);
            let rgb = [(q.rgb >> 16) as u8, (q.rgb >> 8) as u8, q.rgb as u8, 255];
            for j in 0..height {
                let py = y + j as i32;
                if !(0..h as i32).contains(&py) {
                    continue;
                }
                // 已验证行号、格式和跨度，行借用不会超出本次锁定。
                let line = unsafe {
                    std::slice::from_raw_parts_mut(
                        buf.bits
                            .add(py as usize * buf.stride as usize * 4)
                            .cast::<[u8; 4]>(),
                        w as usize,
                    )
                };
                let start = (-x).max(0) as usize;
                let end = width.min((w as i32 - x).max(0) as usize);
                if start >= end {
                    continue;
                }
                let dy = (r - j.min(height - 1 - j) as f32 - 0.5).max(0.);
                let inset = (r - (r * r - dy * dy).max(0.).sqrt()).round() as usize;
                if !q.text {
                    let a = start.max(inset);
                    let b = end.min(width.saturating_sub(inset));
                    if a < b {
                        line[(x + a as i32) as usize..(x + b as i32) as usize].fill(rgb)
                    }
                } else if q.rgba {
                    // Android ARGB_8888 的原生缓冲区为预乘 RGBA，源颜色不能再次乘透明度。
                    let p = ((q.v + j) * ATLAS_WIDTH + q.u + start) * 4;
                    let src = &self.rgba[p..p + (end - start) * 4];
                    let left = (x + start as i32) as usize;
                    for (pixel, rgba) in line[left..].iter_mut().zip(src.chunks_exact(4)) {
                        let inverse = 255 - u32::from(rgba[3]);
                        for c in 0..4 {
                            let dst = (u32::from(pixel[c]) * inverse + 127) / 255;
                            pixel[c] = rgba[c].saturating_add(dst as u8)
                        }
                    }
                } else {
                    for i in start..end {
                        let alpha = self.alpha[(q.v + j) * ATLAS_WIDTH + q.u + i] as u32;
                        if alpha == 0 {
                            continue;
                        }
                        let pixel = &mut line[(x + i as i32) as usize];
                        for c in 0..4 {
                            pixel[c] = ((rgb[c] as u32 * alpha + pixel[c] as u32 * (255 - alpha))
                                / 255) as u8
                        }
                    }
                }
            }
        }
        true
    }
}

// 异常只返回失败码，拒绝让 Rust panic 穿过 JNI。
fn guard<T: Default>(f: impl FnOnce() -> T) -> T {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(f)).unwrap_or_default()
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_attach(
    _: JNIEnv,
    _: JObject,
    abi: i32,
    role: i32,
    display: i32,
) -> jlong {
    guard(|| core().attach(abi, role, display) as i64)
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_release(_: JNIEnv, _: JObject, id: jlong) {
    guard(|| {
        OUTPUT.with(|o| o.borrow_mut().remove(&(id as u64)));
        core().detach(id as u64);
    })
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_action(
    _: JNIEnv,
    _: JObject,
    id: jlong,
    code: i32,
    x: f32,
    y: f32,
    span: f32,
) -> i32 {
    guard(|| {
        let _changed = Changed(matches!(code, -9 | 1 | 1000..));
        let mut r = core();
        match code {
            -1 => {
                r.running(true);
                1
            }
            -2 => {
                r.running(false);
                1
            }
            -3 => {
                r.overlays = true;
                1
            }
            -4 => {
                r.overlays = false;
                1
            }
            -9 => r.back(),
            // 主窗口挂载时恢复全局手势轨迹偏好，默认关闭。
            -10 => {
                r.gesture_trace = x != 0.;
                1
            }
            -11 => r.model_link(id as u64),
            -5 => r.windows.len() as i32,
            -6 => r.runs as i32,
            -7 => r.started.is_some() as i32,
            -8 => OUTPUT.with(|o| o.borrow().len() as i32),
            1000.. => r.activate(id as u64, code - 1000),
            _ => r.pointer(id as u64, code, x, y, span),
        }
    })
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_edit(
    mut env: JNIEnv,
    _: JObject,
    id: jlong,
    value: JString,
    a: i32,
    b: i32,
    c: i32,
    e: i32,
) -> jlong {
    guard(|| {
        let _changed = Changed(true);
        let Ok(value) = env.get_string(&value) else {
            return -1;
        };
        let mut r = core();
        if !r.windows.contains_key(&(id as u64)) {
            return -1;
        }
        r.edit(value.into(), a.max(0) as usize, b.max(0) as usize, c, e);
        ((r.selection[0] as i64) << 32) | r.selection[1] as i64
    })
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_snapshot(
    env: JNIEnv,
    _: JObject,
    id: jlong,
    what: i32,
) -> jstring {
    guard(|| {
        let s = {
            let r = core();
            if what == 119 {
                overview::capture(
                    &r.demo.graph,
                    r.windows.get(&(id as u64)).is_some_and(|w| w.scene.dark),
                )
            } else if matches!(what, 106 | 112) {
                r.demo.graph.task_menu.log_text()
            } else if what == 1 && r.task_menu_editing() {
                r.task_menu_text()
            } else if what == 91 {
                r.ocr_models_request()
            } else if (88..=90).contains(&what) {
                r.icon_request()
            } else if (32..=35).contains(&what) {
                r.demo.graph.fields.request.clone()
            } else if what == 85 {
                r.demo.graph.app_request()
            } else if what == 31 {
                r.demo.graph.screen_request()
            } else if what == 1 {
                r.text.clone()
            } else if what == 2 {
                format!(
                    "{} {} {} {}",
                    r.selection[0],
                    r.selection[1],
                    r.composing.map_or(-1, |v| v[0] as i32),
                    r.composing.map_or(-1, |v| v[1] as i32)
                )
            } else if let Some(w) = r.windows.get(&(id as u64)) {
                let mut s = format!("{}\t{}\t{}", w.display, r.runs, w.scene.dark);
                for n in &w.scene.nodes {
                    use std::fmt::Write;
                    let b = n.bounds;
                    let _ = write!(
                        s,
                        "\n{}\t{}\t{}\t{}\t{}\t{}\t{}",
                        n.id, b.x, b.y, b.w, b.h, n.selected, n.title
                    );
                }
                s
            } else {
                String::new()
            }
        };
        env.new_string(s).map(|v| v.into_raw()).unwrap_or_default()
    })
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_draw(
    mut env: JNIEnv,
    host: JObject,
    id: jlong,
    surface: JObject,
    width: i32,
    height: i32,
    d: f32,
    font: f32,
    night: i32,
    accent: i32,
) -> i32 {
    guard(|| {
        if !(1..=8192).contains(&width)
            || !(1..=8192).contains(&height)
            || !(0.5..=10.).contains(&d)
            || !font.is_finite()
        {
            return 0;
        }
        let id = id as u64;
        let (items, requested) = {
            let mut r = core();
            let Some(s) = r.layout(
                id,
                width as f32 / d,
                height as f32 / d,
                font,
                night != 0,
                accent as u32,
            ) else {
                return 0;
            };
            (s.items.clone(), !r.software && r.windows[&id].role == 0)
        };
        let Ok(batch) = Batch::prepare(&mut env, &host, items, d) else {
            return 0;
        };
        let (w, h) = (width as u32, height as u32);
        OUTPUT.with(|store| {
            let mut outputs = store.borrow_mut();
            if outputs.get(&id).is_some_and(|v| v.requested != requested) {
                outputs.remove(&id);
            }
            if let std::collections::hash_map::Entry::Vacant(entry) = outputs.entry(id) {
                // surface 是本次 JNI 调用的有效局部引用，Native 持有独立的 NDK 引用。
                let Some(ptr) = NonNull::new(unsafe {
                    ANativeWindow_fromSurface(env.get_raw(), surface.as_raw())
                }) else {
                    return 0;
                };
                let window = Native(ptr);
                let gpu = if requested {
                    guard(|| unsafe { Gpu::new(ptr, w, h) })
                } else {
                    None
                };
                entry.insert(Output {
                    gpu,
                    window,
                    requested,
                    size: (0, 0),
                });
            }
            let out = outputs.get_mut(&id).unwrap();
            if let Some(gpu) = out.gpu.as_mut() {
                if guard(|| gpu.draw(&batch, w, h)) {
                    return 2;
                }
                out.gpu = None;
            }
            batch.software(out, w, h) as i32
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_appData(
    mut env: JNIEnv,
    _: JObject,
    id: jlong,
    value: JString,
) -> i32 {
    guard(|| {
        let _changed = Changed(true);
        let Ok(data) = env.get_string(&value) else {
            return 0;
        };
        let payload: String = data.into();
        let mut r = core();
        if r.page != 4 || r.windows.get(&(id as u64)).is_none_or(|w| w.role != 0) {
            return 0;
        }
        r.demo.graph.app_data(&payload)
    })
}

#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_gamepad(
    mut env: JNIEnv,
    _: JObject,
    id: jlong,
    value: JString,
) -> i32 {
    guard(|| {
        let _changed = Changed(true);
        let Ok(data) = env.get_string(&value) else {
            return 0;
        };
        let payload: String = data.into();
        let mut r = core();
        if r.page != 4 || r.windows.get(&(id as u64)).is_none_or(|w| w.role != 0) {
            return 0;
        }
        r.gamepad_event(id as u64, &payload)
    })
}

#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_screenResult(
    mut env: JNIEnv,
    _: JObject,
    _id: jlong,
    value: JString,
) -> i32 {
    guard(|| {
        let _changed = Changed(true);
        let Ok(data) = env.get_string(&value) else {
            return 0;
        };
        let payload: String = data.into();
        let mut r = core();
        if r.page != 4 {
            return 0;
        }
        r.demo.graph.screen_result(&payload)
    })
}

#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_modelResult(
    mut env: JNIEnv,
    _: JObject,
    value: JString,
) -> i32 {
    guard(|| {
        let Ok(data) = env.get_string(&value) else {
            return 0;
        };
        core().ocr_models_result(&String::from(data))
    })
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_fieldResult(
    mut env: JNIEnv,
    _: JObject,
    value: JString,
) -> i32 {
    guard(|| {
        let _changed = Changed(true);
        let Ok(data) = env.get_string(&value) else {
            return 0;
        };
        core().demo.graph.platform_value(&String::from(data))
    })
}
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_iconResult(
    mut env: JNIEnv,
    _: JObject,
    _id: jlong,
    value: JString,
) -> i32 {
    guard(|| {
        let _changed = Changed(true);
        let Ok(data) = env.get_string(&value) else {
            return 0;
        };
        core().icon_result(&String::from(data))
    })
}

// 平台只负责调度、系统能力与文档交换。
#[no_mangle]
pub extern "system" fn Java_org_touchtool_next_Bridge_task(
    mut env: JNIEnv,
    _: JObject,
    code: i32,
    value: JString,
) -> jstring {
    guard(|| {
        let Ok(v) = env.get_string(&value) else {
            return std::ptr::null_mut();
        };
        let text = String::from(v);
        let out = match code {
            1 => core().toggle_task(text == "1").to_string(),
            2 => {
                if let Ok(vm) = env.get_java_vm() {
                    let _ = execution::platform::VM.set(vm);
                }
                execution::step(&text)
            }
            11 => core().trigger_config().to_string(),
            12 => core().trigger_events(&text).to_string(),
            20 => core().task_log_float(&text),
            22 => {
                core().llm_summary = text;
                String::new()
            }
            21 => core().screen_launch(text == "1"),
            3 => core().task_dump().unwrap_or_default(),
            4 => {
                let _changed = Changed(true);
                core().task_apply(&text).err().unwrap_or_default()
            }
            5 => core()
                .demo
                .graph
                .task_menu
                .focus
                .map(|n| n.to_string())
                .unwrap_or_default(),
            6 => core().task_screen_request(),
            7 => core().task_screen_result(&text).to_string(),
            9 => {
                let id = text.parse::<i32>().unwrap_or(0);
                serde_json::Value::Array(
                    (0..CAT.cards.len())
                        .map(|n| picker::action_template(n, id, [0, 0]))
                        .collect(),
                )
                .to_string()
            }
            8 => {
                let r = core();
                r.read_task_log(r.current).join("\n")
            }
            _ => String::new(),
        };
        env.new_string(out)
            .map(|s| s.into_raw())
            .unwrap_or_default()
    })
}
