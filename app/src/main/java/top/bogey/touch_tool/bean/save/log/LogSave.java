package top.bogey.touch_tool.bean.save.log;

import com.tencent.mmkv.MMKV;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.tree.ILazyTreeNodeData;
import top.bogey.touch_tool.utils.tree.ITreeNodeDataLoader;

public class LogSave implements ITreeNodeDataLoader {
    private final static String COUNT = "count";

    private final MMKV mmkv;
    private final String key;

    private long time = System.currentTimeMillis();

    public LogSave(String key, String path) {
        this.key = key;
        mmkv = MMKV.mmkvWithID(key, MMKV.MULTI_PROCESS_MODE, null, path);
    }

    // 只在内存标记执行中，进程重启后历史记录不会一直显示执行中。
    private final Map<String, LogInfo> running = new LinkedHashMap<>();
    private long generation;

    // 起始快照与运行时子节点分开读，界面永远不直接访问任务线程的针脚。
    public LogInfo getLog(String uid) {
        try {
            String json;
            List<String> children;
            synchronized (this) {
                json = mmkv.decodeString(uid);
                children = runningChildren(uid, 0);
            }
            LogInfo log = GsonUtil.getAsObject(json, LogInfo.class, null);
            if (log != null && children != null) log.setChildren(children);
            return log;
        } catch (Exception e) {
            return null;
        }
    }

    public int getLogCount() {
        return mmkv.decodeInt(COUNT, 0);
    }

    // 父节点已经清空时，新日志从根开始，旧节点收尾不能覆盖复用的序号。
    void append(LogInfo log, LogInfo parent, boolean executing) {
        DetailTrace trace = DetailTrace.active;
        long wait = trace == null ? 0 : System.nanoTime();
        synchronized (this) {
            if (trace != null) trace.add(trace.lock, wait);
            appendLocked(log, parent, executing, trace);
        }
    }

    // 根编号与快照在同一临界区写入，诊断时单列序列化和存储成本。
    private void appendLocked(LogInfo log, LogInfo parent, boolean executing, DetailTrace trace) {
        boolean root = parent == null || running.get(parent.getUid()) != parent;
        int index = root ? getLogCount() + 1 : 0;
        if (root) log.setUid(String.valueOf(index));
        store(log, index, trace);
        if (!root) log.attachTo(parent);
        if (executing) running.put(log.getUid(), log);
        time = System.currentTimeMillis();
    }

    // 沿用入栈时的编号，只在完成时写一次完整子列表。
    boolean finish(LogInfo log) {
        DetailTrace trace = DetailTrace.active;
        long wait = trace == null ? 0 : System.nanoTime();
        synchronized (this) {
            if (trace != null) trace.add(trace.lock, wait);
            if (!running.remove(log.getUid(), log)) return false;
            store(log, 0, trace);
            return true;
        }
    }

    // index 为零时仅写记录，子节点和更新操作均不增加根计数。
    private void store(LogInfo log, int index, DetailTrace trace) {
        long start = trace == null ? 0 : System.nanoTime();
        String json = GsonUtil.toJson(log);
        if (trace != null) {
            trace.add(trace.serialize, start);
            start = System.nanoTime();
        }
        mmkv.encode(log.getUid(), json);
        if (index != 0) mmkv.encode(COUNT, index);
        if (trace != null) {
            trace.add(trace.write, start);
            trace.records.incrementAndGet();
        }
    }

    public synchronized boolean isRunning(String uid) {
        return running.containsKey(uid);
    }

    // 返回 null 表示节点已结束，界面应重读最终快照。
    public synchronized List<String> runningChildren(String uid, int offset) {
        LogInfo log = running.get(uid);
        return log == null ? null : log.childrenFrom(offset);
    }

    // 包含已结束的异步父卡，方便中途打开日志时展开到当前执行位置。
    public synchronized Map<String, Boolean> livePath() {
        Map<String, Boolean> path = new LinkedHashMap<>();
        for (LogInfo log : running.values()) addPath(path, log);
        return path;
    }

    private void addPath(Map<String, Boolean> path, LogInfo log) {
        if (log == null || path.containsKey(log.getUid())) return;
        addPath(path, log.getParent());
        path.put(log.getUid(), running.containsKey(log.getUid()));
    }

    public synchronized long getGeneration() {
        return generation;
    }

    synchronized void clearLog() {
        running.clear();
        generation++;
        mmkv.clearAll();
        time = 0;
    }

    public void destroy() {
        MMKV.removeStorage(mmkv.mmapID());
    }

    public synchronized boolean recycle() {
        long current = System.currentTimeMillis();
        if (running.isEmpty() && current - time > 5 * 60 * 1000) {
            mmkv.close();
            return true;
        }
        return false;
    }

    public String getKey() {
        return key;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;

        LogSave logSave = (LogSave) o;
        return getKey().equals(logSave.getKey());
    }

    @Override
    public int hashCode() {
        return getKey().hashCode();
    }

    @Override
    public ILazyTreeNodeData loadData(Object flag) {
        return getLog(String.valueOf(flag));
    }
}
