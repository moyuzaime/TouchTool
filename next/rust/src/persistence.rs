//! 独立的 Rust 任务存档。只保存确认过的对象和卡片，不保存弹窗、剪贴板、撤销或手势。
use crate::{graph::*, picker::Shared, Runtime};
use serde::{Deserialize, Serialize};
use std::{
    collections::{BTreeMap, HashMap, HashSet},
    fs::{self, File},
    io::{self, Read, Write},
    path::{Path, PathBuf},
};

#[derive(Serialize, Deserialize, Default)]
struct Document {
    serial: i32,
    cards: BTreeMap<i32, Action>,
    settings: crate::task_menu::Settings,
}
impl Document {
    fn capture(g: &Graph) -> Self {
        Self {
            serial: g.serial,
            cards: g.cards.clone(),
            settings: g.task_menu.settings.clone(),
        }
    }
    // 校验编号边界后再计算命中键，避免损坏的文件构造出无效索引。
    fn valid(&self) -> bool {
        if !(0..=14000).contains(&self.serial) {
            return false;
        }
        for (&id, a) in &self.cards {
            if !(0..self.serial).contains(&id)
                || a.level > 2
                || a.next
                    .is_some_and(|target| !self.cards.contains_key(&target))
                || a.wires.iter().any(|&(from, to)| {
                    !crate::catalog::is_slot(from)
                        || to < BASE
                        || !self.cards.contains_key(&decode(to).0)
                        || !crate::catalog::is_slot(decode(to).1)
                })
            {
                return false;
            }
            if let Some(m) = &a.model {
                let mut seen = HashSet::new();
                if !(0..=8184).contains(&m.serial)
                    || m.pins
                        .iter()
                        .any(|p| !(0..8184).contains(&p.uid) || !seen.insert(p.uid))
                {
                    return false;
                }
            }
        }
        true
    }
    fn restore(self, id: u64) -> Graph {
        let mut g = Graph::default();
        g.task_id = id;
        g.serial = self.serial;
        g.cards = self.cards;
        g.task_menu.settings = self.settings;
        g.rebuild_links();
        g
    }
}
#[derive(Serialize, Deserialize)]
struct Archive {
    #[serde(default)]
    values: HashMap<u64, String>,
    format: u32,
    tasks: Vec<(String, bool)>,
    current: usize,
    index: Shared,
    docs: BTreeMap<u64, Document>,
}
impl Archive {
    // 活动文档、编辑栈上的父任务、未打开的任务都使用相同稳定编号。
    fn capture(r: &mut Runtime) -> Self {
        r.sync_roots();
        let index = r.picker_shared.durable();
        let docs = index
            .task_ids()
            .map(|id| {
                (
                    id,
                    r.document(id).map(Document::capture).unwrap_or_default(),
                )
            })
            .collect();
        Self {
            values: r.execution.saved.clone(),
            format: 1,
            tasks: r.tasks.clone(),
            current: r.current,
            index,
            docs,
        }
    }
    fn valid(&self) -> bool {
        self.format == 1
            && self.current < self.tasks.len().max(1)
            && self.index.valid_index(&self.tasks)
            && self.docs.len() == self.index.task_ids().count()
            && self
                .index
                .task_ids()
                .all(|id| self.docs.get(&id).is_some_and(Document::valid))
    }
    fn apply(self, r: &mut Runtime) {
        let mut docs: HashMap<_, _> = self
            .docs
            .into_iter()
            .map(|(id, d)| (id, d.restore(id)))
            .collect();
        r.execution.saved = self.values;
        r.current = self.current;
        r.tasks = self.tasks;
        r.picker_shared = self.index;
        r.documents.clear();
        r.demo.graph = Graph::default();
        for (i, id) in r.picker_shared.roots().iter().enumerate() {
            let g = docs.remove(id).expect("已校验文档");
            if i == r.current {
                r.demo.graph = g;
            } else {
                r.documents.insert(i, g);
            }
        }
        r.picker_shared.restore_children(docs);
        r.sync_roots();
        // 按实际扫描到的 OCR 模型刷新下拉项，避免扫描未完成时覆盖已保存的选项。
        if r.model_options.iter().any(|v| !v.is_empty()) {
            r.demo.graph.set_model_options(&r.model_options)
        }
    }
}
#[derive(Clone)]
struct Store(PathBuf);
impl Store {
    fn file(&self, name: &str) -> PathBuf {
        self.0.join(name)
    }
    fn read(path: &Path) -> io::Result<Archive> {
        let archive: Archive = serde_json::from_slice(&fs::read(path)?)?;
        if !archive.valid() {
            return Err(io::ErrorKind::InvalidData.into());
        }
        Ok(archive)
    }
    // 若写入过程中中断，优先使用完整新文件，退回到最后一次可验证的存档。
    fn load(&self) -> io::Result<Option<Archive>> {
        let current = self.file("tasks.json");
        let old = self.file("tasks.previous");
        match Self::read(&current) {
            Ok(data) => Ok(Some(data)),
            Err(first) => match Self::read(&old) {
                Ok(data) => {
                    fs::rename(old, current)?;
                    Ok(Some(data))
                }
                Err(second)
                    if first.kind() == io::ErrorKind::NotFound
                        && second.kind() == io::ErrorKind::NotFound =>
                {
                    Ok(None)
                }
                Err(_) => Err(first),
            },
        }
    }
    fn same(path: &Path, data: &[u8]) -> bool {
        let Ok(mut f) = File::open(path) else {
            return false;
        };
        if f.metadata().map_or(true, |m| m.len() != data.len() as u64) {
            return false;
        }
        let mut buf = [0; 32768];
        for chunk in data.chunks(buf.len()) {
            let part = &mut buf[..chunk.len()];
            if f.read_exact(part).is_err() || part != chunk {
                return false;
            }
        }
        true
    }
    // 同一目录内写完并同步临时文件后再替换，保留上一代用于损坏恢复。
    fn save(&self, data: &Archive) -> io::Result<()> {
        if !data.valid() {
            return Err(io::ErrorKind::InvalidData.into());
        }
        let bytes = serde_json::to_vec(data)?;
        let current = self.file("tasks.json");
        if Self::same(&current, &bytes) {
            return Ok(());
        }
        fs::create_dir_all(&self.0)?;
        let tmp = self.file("tasks.pending");
        let old = self.file("tasks.previous");
        let mut file = File::create(&tmp)?;
        file.write_all(&bytes)?;
        file.sync_all()?;
        drop(file);
        if current.try_exists()? {
            #[cfg(windows)]
            if old.try_exists()? {
                fs::remove_file(&old)?
            }
            fs::rename(&current, &old)?;
        }
        if let Err(error) = fs::rename(tmp, &current) {
            let _ = fs::rename(old, current);
            return Err(error);
        }
        #[cfg(unix)]
        File::open(&self.0)?.sync_all()?;
        Ok(())
    }
}
impl Runtime {
    // 首次创建时使用原有示例。已有空列表不能重新插入示例。
    pub(crate) fn restore_tasks(&mut self) {
        #[cfg(target_os = "android")]
        if let Some(store) = platform::STORE.get() {
            match store.load() {
                Ok(Some(data)) => {
                    data.apply(self);
                    return;
                }
                Ok(None) => {}
                Err(_) => {
                    platform::disable();
                    return;
                }
            }
        }
        self.demo.graph = Graph::sample();
        self.demo.graph.set_model_options(&self.model_options);
        self.tasks.push(("计时示例".into(), true));
    }
}

#[cfg(target_os = "android")]
pub(crate) use platform::changed;
#[cfg(target_os = "android")]
mod platform {
    use super::*;
    use crate::android::core;
    use jni::{
        objects::{JObject, JString},
        sys::jboolean,
        JNIEnv,
    };
    use std::{
        sync::{
            atomic::{AtomicBool, Ordering},
            mpsc, OnceLock,
        },
        time::{Duration, Instant},
    };
    pub(super) static STORE: OnceLock<Store> = OnceLock::new();
    static DISABLED: AtomicBool = AtomicBool::new(false);
    static QUEUE: OnceLock<mpsc::Sender<Event>> = OnceLock::new();
    enum Event {
        Checkpoint,
        Change,
        Flush(mpsc::Sender<bool>),
    }
    pub(super) fn disable() {
        DISABLED.store(true, Ordering::Release)
    }
    pub(crate) fn changed() {
        if let Some(tx) = QUEUE.get() {
            let _ = tx.send(Event::Change);
        }
    }
    fn save() -> bool {
        let Some(store) = STORE.get() else {
            return false;
        };
        let data = {
            let mut r = core();
            if DISABLED.load(Ordering::Acquire) {
                return false;
            }
            if r.serial == 0 {
                return true;
            }
            Archive::capture(&mut r)
        };
        store.save(&data).is_ok()
    }
    // 只在复制快照时持有核心锁。连续输入合并写入，显式保存和退后台等待磁盘完成。
    fn worker(rx: mpsc::Receiver<Event>) {
        while let Ok(mut event) = rx.recv() {
            let deadline = Instant::now() + Duration::from_secs(2);
            while matches!(event, Event::Change) && Instant::now() < deadline {
                match rx.recv_timeout(Duration::from_millis(250)) {
                    Ok(e) => event = e,
                    Err(_) => break,
                }
            }
            let success = std::panic::catch_unwind(save).unwrap_or(false);
            if let Event::Flush(tx) = event {
                let _ = tx.send(success);
            }
        }
    }
    #[no_mangle]
    extern "system" fn Java_org_touchtool_next_TaskStore_open(
        mut env: JNIEnv,
        _: JObject,
        path: JString,
    ) -> jboolean {
        let Ok(dir) = env.get_string(&path) else {
            return 0;
        };
        let store = Store(PathBuf::from(String::from(dir)));
        if !store.0.is_absolute() || fs::create_dir_all(&store.0).is_err() {
            return 0;
        }
        if let Some(current) = STORE.get() {
            return (current.0 == store.0 && QUEUE.get().is_some()).into();
        }
        let (tx, rx) = mpsc::channel();
        if std::thread::Builder::new()
            .name("task-store".into())
            .spawn(move || worker(rx))
            .is_err()
        {
            return 0;
        }
        crate::task_menu::open_log_store(&store.0);
        (STORE.set(store).is_ok() && QUEUE.set(tx).is_ok()).into()
    }
    // 从磁盘构造独立运行时，不读取或覆盖活动编辑器中的图。
    #[no_mangle]
    extern "system" fn Java_org_touchtool_next_TaskStore_savedTask(
        env: JNIEnv,
        _: JObject,
        id: jni::sys::jlong,
    ) -> jni::sys::jstring {
        let result = std::panic::catch_unwind(|| {
            let data = Store::read(&STORE.get()?.file("tasks.json")).ok()?;
            if !data.index.task_ids().any(|v| v == id as u64) {
                return None;
            }
            let mut r = Runtime::default();
            data.apply(&mut r);
            if r.picker_shared.task_id() != id as u64 {
                r.enter_task(id as u64);
            }
            r.task_dump().ok()
        })
        .ok()
        .flatten()
        .unwrap_or_default();
        env.new_string(result)
            .map(|s| s.into_raw())
            .unwrap_or_default()
    }
    #[no_mangle]
    extern "system" fn Java_org_touchtool_next_TaskStore_checkpoint(_: JNIEnv, _: JObject) {
        if let Some(tx) = QUEUE.get() {
            let _ = tx.send(Event::Checkpoint);
        }
    }
    #[no_mangle]
    extern "system" fn Java_org_touchtool_next_TaskStore_flush(_: JNIEnv, _: JObject) -> jboolean {
        let Some(queue) = QUEUE.get() else { return 0 };
        let (tx, rx) = mpsc::channel();
        let logs = crate::task_menu::flush_logs();
        (queue.send(Event::Flush(tx)).is_ok() && rx.recv().unwrap_or(false) && logs).into()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::catalog::*;
    use serde_json::{json, Value};
    struct Scratch(Store);
    impl Scratch {
        fn new() -> Self {
            let n = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos();
            Self(Store(
                std::env::temp_dir().join(format!("tt-storage-{}-{n}", std::process::id())),
            ))
        }
    }
    impl Drop for Scratch {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0 .0);
        }
    }
    #[test]
    fn all_cards_and_pin_metadata_survive_restart() {
        let scratch = Scratch::new();
        let mut r = Runtime::default();
        r.tasks.push(("根任务".into(), true));
        let g = &mut r.demo.graph;
        for (def, d) in CAT.cards.iter().enumerate() {
            let mut a = Action::from_def(def);
            a.pos = [(def as i32) * 10, -8];
            a.note = format!("备注: {}", d.id);
            if let Some(m) = &mut a.model {
                if let Some(pin) = m.pins.iter().find(|p| !p.add.is_empty()) {
                    m.insert(field(pin.uid, PLUS));
                }
                if let Some(pin) = m.pins.last_mut() {
                    pin.range_lock = Some(true);
                    pin.caption = "标题".into();
                    pin.icon = "app:example".into();
                    pin.object_id = Some(49);
                }
            }
            g.add(a)
        }
        assert_eq!(g.cards.len(), CAT.cards.len());
        g.task_menu.settings.id = "display".into();
        g.popup = 45;
        g.selected.push(0);
        scratch.0.save(&Archive::capture(&mut r)).unwrap();
        let mut fresh = Runtime::default();
        scratch.0.load().unwrap().unwrap().apply(&mut fresh);
        assert_eq!(fresh.demo.graph.cards, r.demo.graph.cards);
        assert_eq!(
            fresh.demo.graph.task_menu.settings,
            r.demo.graph.task_menu.settings
        );
        assert_eq!(fresh.demo.graph.popup, 0);
        assert!(fresh.demo.graph.selected.is_empty());
        assert_eq!(fresh.demo.graph.serial, r.demo.graph.serial)
    }
    #[test]
    fn code_and_storage_keep_links_while_rejecting_invalid_edits() {
        let mut r = Runtime::default();
        r.restore_tasks();
        let text = r.task_dump().unwrap();
        let mut doc: Value = serde_json::from_str(&text).unwrap();
        assert_eq!(doc["actions"][0]["pins"][4]["links"]["1:0"], "1");
        doc["actions"][1]["pins"][2]["value"] = json!("已更新 ⭐");
        doc["tasks"] = json!([{"id":"8","title":"子任务","actions":[],"variables":[{"id":"9","title":"字典","form":2,"value":7}]}]);
        r.task_apply(&doc.to_string()).unwrap();
        assert_eq!(r.demo.graph.cards[&1].content, "已更新 ⭐");
        let valid = r.task_dump().unwrap();
        doc["actions"][1]["pins"][0]["links"] = json!({});
        assert!(r.task_apply(&doc.to_string()).is_err());
        assert_eq!(r.task_dump().unwrap(), valid);
        assert_eq!(r.enter_task(8), 16);
        r.demo.graph.add(Action::new(false, [3, 8]));
        let scratch = Scratch::new();
        scratch.0.save(&Archive::capture(&mut r)).unwrap();
        let mut fresh = Runtime::default();
        scratch.0.load().unwrap().unwrap().apply(&mut fresh);
        assert_eq!(
            fresh.demo.graph.pairs(),
            vec![(key(0, OUTPUT), key(1, INPUT))]
        );
        let val: Value = serde_json::from_str(&fresh.task_dump().unwrap()).unwrap();
        assert_eq!(val["tasks"][0]["variables"][0]["title"], "字典");
        assert_eq!(val["tasks"][0]["actions"][0]["pos"]["x"], 3);
        assert_eq!(fresh.enter_task(8), 16);
        assert_eq!(fresh.demo.graph.cards, r.demo.graph.cards);
        assert!(fresh.picker_return());
        assert_eq!(fresh.demo.graph.cards[&1].content, "已更新 ⭐");
    }
    #[test]
    fn empty_list_and_last_good_snapshot() {
        let scratch = Scratch::new();
        let mut r = Runtime::default();
        let store = &scratch.0;
        assert!(store.load().unwrap().is_none());
        store.save(&Archive::capture(&mut r)).unwrap();
        assert!(store.load().unwrap().unwrap().tasks.is_empty());
        r.restore_tasks();
        store.save(&Archive::capture(&mut r)).unwrap();
        store.save(&Archive::capture(&mut r)).unwrap();
        fs::write(store.file("tasks.json"), b"{").unwrap();
        assert!(store.load().unwrap().unwrap().tasks.is_empty());
        assert!(store.load().unwrap().unwrap().tasks.is_empty());
    }
    #[test]
    fn every_action_code_template_is_readable() {
        for (def, d) in CAT.cards.iter().enumerate() {
            let mut r = Runtime::default();
            r.restore_tasks();
            let mut text: Value = serde_json::from_str(&r.task_dump().unwrap()).unwrap();
            text["actions"] = json!([crate::picker::action_template(def, 0, [5, 2])]);
            if let Err(e) = r.task_apply(&text.to_string()) {
                panic!("{}: {e}", d.id)
            }
            assert_eq!(r.demo.graph.cards[&0].definition().id, d.id)
        }
    }
}
