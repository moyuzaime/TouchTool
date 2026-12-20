package top.bogey.touch_tool.bean.save.log;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;

/** 每个根任务独立持有。访问都在 LogSave 的监视器内，写入者负责在退出前同步排空。 */
final class DetailWrites {
    static final int MAX_RECORDS = 64;
    static final int MAX_BYTES = 256 * 1024;

    private record Record(long generation, long version, Object owner, String json, int count) {}
    private final LinkedHashMap<String, Record> pending = new LinkedHashMap<>();
    // 单条批次用固定字段保存，同任务并发形成多条批次时再转成有序表。
    private String singleKey, singleJson;
    private Object singleOwner;
    private final BiPredicate<String, String> writeRecord;
    private final IntPredicate publishCount;
    private DetailWriteFailure lastFailure;
    private int failedRoot;
    private long generation, version;
    private int count, bytes;
    private int highRecords, highBytes;
    private long failures, lost, drains, drainNs, skipped;

    DetailWrites(BiPredicate<String, String> writeRecord, IntPredicate publishCount) {
        this.writeRecord = writeRecord;
        this.publishCount = publishCount;
    }

    // JSON 已冻结，同一对象的新版本可替代尚未提交的旧版本并保留原编号。
    void offer(String key, Object owner, String json, int index) {
        if (singleKey != null) {
            pending.put(singleKey, new Record(generation, ++version, singleOwner, singleJson, count));
            resetSingle();
        }
        Record old = pending.get(key);
        if (old != null && old.owner != owner) throw new IllegalStateException("日志编号冲突");
        long size = json.length() * 2L;
        int credit = old == null ? 0 : old.json.length() * 2;
        if ((old == null && pending.size() == MAX_RECORDS) || size > MAX_BYTES - bytes + credit) {
            drain();
            // 更新跨越排空边界且原根提交失败时，仍须携带根计数。
            if (old != null && old.count > 0 && old.count <= failedRoot) index = old.count;
            old = null;
            credit = 0;
        }
        // 单个大对象由调用线程同步写入，不挤占队列或裁剪记录。
        if (size > MAX_BYTES) {
            persist(key, json, index);
            return;
        }
        int root = old == null ? index : old.count;
        if (pending.isEmpty()) {
            singleKey = key;
            singleOwner = owner;
            singleJson = json;
        } else {
            pending.put(key, new Record(generation, ++version, owner, json, root));
        }
        count = Math.max(root, count);
        bytes += (int) size - credit;
        highRecords = Math.max(highRecords, size());
        highBytes = Math.max(highBytes, bytes);
    }

    private int size() { return singleKey == null ? pending.size() : 1; }

    private void resetSingle() {
        singleKey = singleJson = null;
        singleOwner = null;
    }

    // 只能在与清空互斥的提交点持锁调用，不在后台重新读取针脚。
    void drain() {
        if (size() == 0) return;
        long start = System.nanoTime();
        if (singleKey != null) {
            persist(singleKey, singleJson, count);
            resetSingle();
        } else {
            for (Map.Entry<String, Record> e : pending.entrySet()) {
                Record r = e.getValue();
                Record latest = pending.get(e.getKey());
                if (generation == r.generation && latest.owner == r.owner && latest.version == r.version) {
                    persist(e.getKey(), r.json, r.count);
                }
            }
            pending.clear();
        }
        count = bytes = 0;
        drains++;
        drainNs += System.nanoTime() - start;
    }

    // 两阶段共享一次重试。正文已成功时只重试计数，避免超大正文重复写入或遇到新的拒写。
    boolean persist(String key, String json, int index) {
        DetailWriteFailure.Stage stage = DetailWriteFailure.Stage.RECORD;
        for (int attempt = 1; attempt <= 2; attempt++) {
            DetailWriteFailure.Reason reason = DetailWriteFailure.Reason.REJECTED;
            try {
                if (stage == DetailWriteFailure.Stage.COUNT || writeRecord.test(key, json)) {
                    if (index == 0) return true;
                    stage = DetailWriteFailure.Stage.COUNT;
                    if (publishCount.test(index)) return true;
                }
            } catch (RuntimeException ignored) {
                reason = DetailWriteFailure.Reason.EXCEPTION;
            }
            failures++;
            if (attempt == 2) {
                failedRoot = Math.max(index, failedRoot);
                lastFailure = new DetailWriteFailure(++lost, generation, key, index, stage, reason);
            }
        }
        return false;
    }

    // 未发布的编号可能仍有正在执行的分支，不能把新根分配到同一位置。
    int nextRoot(int visible) {
        return Math.addExact(Math.max(visible, failedRoot), 1);
    }

    // 入栈时失败的根在完成时补发计数，已发布的新编号不能回退。
    int finishIndex(String uid, boolean root) {
        if (!root || failedRoot == 0) return 0;
        int index = Integer.parseInt(uid);
        return index <= failedRoot ? index : 0;
    }

    DetailWriteFailure lastFailure() { return lastFailure; }

    boolean needsRecovery() {
        return lastFailure != null && lastFailure.generation() == generation;
    }

    // 清空主动撤销旧代次的待写记录。
    void clear() {
        generation++;
        resetSingle();
        pending.clear();
        bytes = count = failedRoot = 0;
    }

    String get(String key) {
        if (singleKey != null) return singleKey.equals(key) ? singleJson : null;
        Record r = pending.get(key);
        return r == null ? null : r.json;
    }

    int count() { return count; }
    void unchanged() { skipped++; }

    // 只在诊断查询时分配，统计值按根任务累计。
    long[] stats() {
        return new long[]{size(), bytes, highRecords, highBytes, drains, drainNs, failures, lost, skipped};
    }
}
