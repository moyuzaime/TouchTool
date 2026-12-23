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

static CORE: LazyLock<Mutex<Runtime>> = LazyLock::new(Default::default);
fn core() -> MutexGuard<'static, Runtime> {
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
}
pub struct Batch {
    pub items: Vec<Quad>,
    pub alpha: Vec<u8>,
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
            alpha: vec![0; 2048],
        };
        let (mut x, mut y, mut row) = (0, 0, 0);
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
            };
            if q.text {
                let w = (q.w as usize).min(2048);
                let h = (q.h as usize).min(512);
                q.w = w as f32;
                q.h = h as f32;
                let key = (item.text, w, h, (item.size * d).round() as i32);
                if let Some(&(u, v)) = cache.get(&key) {
                    q.u = u;
                    q.v = v
                } else {
                    if x + w > 2048 {
                        x = 0;
                        y += row;
                        row = 0;
                    }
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
                    if bytes.len() != w * h {
                        continue;
                    }
                    row = row.max(h);
                    result.alpha.resize((y + row) * 2048, 0);
                    for (j, line) in bytes.chunks_exact(w).enumerate() {
                        let p = (y + j) * 2048 + x;
                        result.alpha[p..p + w].copy_from_slice(line)
                    }
                    q.u = x;
                    q.v = y;
                    cache.insert(key, (x, y));
                    x += w;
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
                } else {
                    for i in start..end {
                        let alpha = self.alpha[(q.v + j) * 2048 + q.u + i] as u32;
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
            if what == 1 {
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
