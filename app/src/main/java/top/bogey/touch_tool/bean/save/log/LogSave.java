package top.bogey.touch_tool.bean.save.log;

import com.tencent.mmkv.MMKV;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.tree.ILazyTreeNodeData;
import top.bogey.touch_tool.utils.tree.ITreeNodeDataLoader;

public class LogSave implements ITreeNodeDataLoader {
    private final static String COUNT = "count";

    private final MMKV mmkv;
    private final String key;
    private final DetailWrites writes;
    private volatile long generation;
    private boolean removed;
    private long reportedFailure;

    private long time = System.currentTimeMillis();

    public LogSave(String key, String path) {
        this.key = key;
        writes = new DetailWrites(this::writeRecord, this::publishCount);
        mmkv = MMKV.mmkvWithID(key, MMKV.MULTI_PROCESS_MODE, null, path);
        if (mmkv == null) throw new IllegalStateException("无法打开日志存储");
    }

    // 只在内存标记执行中，进程重启后历史记录不会一直显示执行中。
    private final Map<String, LogInfo> running = new LinkedHashMap<>();

    // 两个存储边界分开，计数必须在正文成功后发布。隔离包可逐项注入故障。
    boolean writeRecord(String uid, String json) {
        return mmkv.encode(uid, json);
    }

    boolean publishCount(int index) {
        if (writes.needsRecovery() && mmkv.decodeInt(COUNT, 0) >= index) return true;
        return mmkv.encode(COUNT, index);
    }

    // 只有重复诊断消息限频，累计失败次数与最近一次耗尽记录始终更新。
    private void reportFailure() {
        DetailWriteFailure failure = writes.lastFailure();
        if (failure == null || failure.number() == reportedFailure) return;
        if (reportedFailure == 0 || Long.highestOneBit(failure.number()) != Long.highestOneBit(reportedFailure)) {
            AppLog.e("任务日志", "写入重试耗尽 " + failure);
        }
        reportedFailure = failure.number();
    }

    public synchronized DetailWriteFailure lastWriteFailure() {
        return writes.lastFailure();
    }

    // 仅用于受控性能对照和错误诊断。
    public synchronized long[] detailStats() {
        return writes.stats();
    }

    public synchronized void drain() {
        drainLocked();
    }

    // 已在当前任务的临界区时直接排空，避免重复取得监视器。
    private void drainLocked() {
        writes.drain();
        reportFailure();
    }

    // 起始快照与运行时子节点分开读，界面永远不直接访问任务线程的针脚。
    public LogInfo getLog(String uid) {
        try {
            String json;
            long epoch;
            List<String> children;
            synchronized (this) {
                if (removed) return null;
                epoch = generation;
                json = writes.get(uid);
                if (json == null) json = mmkv.decodeString(uid);
                children = runningChildren(uid, 0);
            }
            LogInfo log = GsonUtil.getAsObject(json, LogInfo.class, null);
            if (log != null && children != null) log.setChildren(children);
            return epoch == generation ? log : null;
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized int getLogCount() {
        if (removed) return 0;
        int reserved = writes.count();
        if (reserved != 0 && !writes.needsRecovery()) return reserved;
        return Math.max(reserved, mmkv.decodeInt(COUNT, 0));
    }

    // 父节点已经清空时，新日志从根开始，旧节点收尾不能覆盖复用的序号。
    boolean append(LogInfo log, LogInfo parent, boolean executing) {
        long epoch = generation;
        if (log.isFast()) return appendFrozen(log, parent, executing, epoch);
        DetailTrace trace = DetailTrace.active;
        long wait = trace == null ? 0 : System.nanoTime();
        synchronized (this) {
            if (trace != null) trace.add(trace.lock, wait);
            if (removed || epoch != generation) return false;
            drain();
            appendLocked(log, parent, executing, trace);
            return true;
        }
    }

    // 根编号与快照在同一临界区写入，诊断时单列序列化和存储成本。
    private void appendLocked(LogInfo log, LogInfo parent, boolean executing, DetailTrace trace) {
        boolean root = parent == null || running.get(parent.getUid()) != parent;
        int index = root ? writes.nextRoot(getLogCount()) : 0;
        if (root) log.setUid(String.valueOf(index));
        store(log, index, trace);
        if (!root) log.attachTo(parent);
        if (executing) running.put(log.getUid(), log);
        time = System.currentTimeMillis();
    }

    // 沿用入栈时的编号，只在完成时写一次完整子列表。
    boolean finish(LogInfo log) {
        if (log.isFast()) return finishFrozen(log);
        DetailTrace trace = DetailTrace.active;
        long wait = trace == null ? 0 : System.nanoTime();
        synchronized (this) {
            if (trace != null) trace.add(trace.lock, wait);
            if (!removeRunning(log)) return false;
            drain();
            store(log, writes.finishIndex(log.getUid(), log.getParent() == null), trace);
            return true;
        }
    }

    // 编号会复用，即使两个节点按值相等，也只允许入栈时的原对象收尾。
    private boolean removeRunning(LogInfo log) {
        String uid = log.getUid();
        if (running.get(uid) != log) return false;
        running.remove(uid);
        return true;
    }

    // 默认路径也只重试已冻结的 JSON，不重新执行序列化或动作。
    private void store(LogInfo log, int index, DetailTrace trace) {
        long start = trace == null ? 0 : System.nanoTime();
        String json = GsonUtil.toJson(log);
        if (trace != null) {
            trace.add(trace.serialize, start);
            start = System.nanoTime();
        }
        if (!writes.persist(log.getUid(), json, index)) reportFailure();
        if (trace != null) {
            trace.add(trace.write, start);
            trace.records.incrementAndGet();
        }
    }

    // 先在原线程取得完整快照，再分配编号。清空期间在途的旧代次不能进入新序列。
    private boolean appendFrozen(LogInfo log, LogInfo parent, boolean executing, long epoch) {
        LogInfo.Scalar scalar = executing ? DetailCodec.scalar(log) : null;
        String payload = scalar == null ? DetailCodec.freeze(log) : null;
        synchronized (this) {
            if (removed || epoch != generation) return false;
            boolean root = parent == null || running.get(parent.getUid()) != parent;
            int index = root ? writes.nextRoot(getLogCount()) : 0;
            if (root) log.setUid(Integer.toString(index));
            String uid = log.getUid();
            writes.offer(uid, log, DetailCodec.record(log, payload, scalar), index);
            if (!root) log.attachTo(parent);
            if (executing) {
                if (scalar == null) log.remember(payload);
                else log.rememberScalar(scalar);
                running.put(uid, log);
            }
            time = System.currentTimeMillis();
        }
        // 允许同一任务的并发分支合批。不能将崩溃恢复窗口延长到调用返回之后。
        return drainCurrent(epoch);
    }

    // 清空跨过解锁窗口时，旧批次既不提交也不通知新代次。
    private synchronized boolean drainCurrent(long epoch) {
        if (removed || generation != epoch) return false;
        drainLocked();
        return true;
    }

    // 只在仍是同一运行节点时提交。结束态与入栈态逐字相等且无子节点时无需重写。
    private boolean finishFrozen(LogInfo log) {
        long epoch = generation;
        String payload;
        LogInfo.Scalar scalar = log.enteredScalar();
        try {
            if (scalar != null && DetailCodec.matches(log, scalar)) {
                payload = null;
            } else {
                scalar = null;
                payload = DetailCodec.freeze(log);
            }
        } catch (RuntimeException e) {
            synchronized (this) {
                // 已被清空或重复完成的旧对象不再向新代次投递错误通知。
                if (epoch != generation || !removeRunning(log)) return false;
            }
            throw e;
        }
        synchronized (this) {
            String uid = log.getUid();
            if (epoch != generation || !removeRunning(log)) return false;
            boolean unchanged = scalar == null ? log.unchanged(payload) : !log.hasChildren();
            if (scalar != null) log.rememberScalar(null);
            if (unchanged && !writes.needsRecovery()) {
                writes.unchanged();
                // 本次没有记录加入批次，直接在同一临界区排空已接收项。
                drainLocked();
                return true;
            }
            int index = writes.finishIndex(uid, log.getParent() == null);
            writes.offer(uid, log, DetailCodec.record(log, payload, scalar), index);
        }
        return drainCurrent(epoch);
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
        writes.clear();
        if (!removed) mmkv.clearAll();
        time = 0;
    }

    public synchronized void destroy() {
        if (removed) return;
        removed = true;
        generation++;
        writes.clear();
        running.clear();
        MMKV.removeStorage(mmkv.mmapID());
    }

    public synchronized boolean recycle() {
        long current = System.currentTimeMillis();
        if (removed) return true;
        if (running.isEmpty() && current - time > 5 * 60 * 1000) {
            drain();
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
