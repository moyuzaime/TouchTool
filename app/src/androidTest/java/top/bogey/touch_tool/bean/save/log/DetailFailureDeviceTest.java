package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.other.log.Log;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.utils.AppUtil;

/** 仅限隔离包。真实 MMKV 读回，在提交边界模拟拒写、异常及停顿，不填满设备磁盘。 */
public final class DetailFailureDeviceTest {
    @Before public void requireSandbox() {
        Bench.require("detailFailure");
    }

    private static final class FaultSave extends LogSave implements AutoCloseable {
        int rejectRecords, rejectCounts;
        CountDownLatch writing, resume;
        final List<String> bodies = new ArrayList<>();

        FaultSave() {
            super("r16-" + UUID.randomUUID(), Bench.app.getCacheDir() + "/" + AppUtil.LOG_DIR_NAME);
        }

        @Override boolean writeRecord(String uid, String json) {
            bodies.add(json);
            if (writing != null) {
                writing.countDown();
                await(resume);
                writing = null;
            }
            if (rejectRecords > 0) {
                rejectRecords--;
                return false;
            }
            return super.writeRecord(uid, json);
        }

        @Override boolean publishCount(int index) {
            if (rejectCounts > 0) {
                rejectCounts--;
                throw new IllegalStateException("private content");
            }
            return super.publishCount(index);
        }

        @Override public void close() {
            clearLog();
            assertTrue(recycle());
        }
    }

    // 各测试使用独立实例与监听器，不替换应用单例。
    private static LogSaver isolated(FaultSave save) {
        return new LogSaver() {
            @Override public LogSave getLogSave(String key) {
                assertEquals(save.getKey(), key);
                return save;
            }
        };
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    // 旧根写入失败、新根成功、旧根再收尾。各次通知只交付一次，持久化计数不能回退。
    @Test public void recoverFailedRootWithoutOverwritingNext() {
        for (boolean fast : new boolean[]{false, true}) {
            try (FaultSave save = new FaultSave()) {
                var saver = isolated(save);
                var delivered = new AtomicInteger();
                saver.addListener(current -> delivered.incrementAndGet());
                saver.addListener(current -> { throw new IllegalStateException("private content"); });
                String key = save.getKey();
                var old = new LogInfo(new NormalLog("old"), fast);
                var next = new LogInfo(new NormalLog("next"), !fast);
                save.rejectRecords = 2;
                saver.append(key, old, null, true);
                assertEquals(0, save.getLogCount());
                assertTrue(save.isRunning("1"));
                assertEquals(2, save.bodies.size());
                assertSame(save.bodies.get(0), save.bodies.get(1));
                assertEquals(DetailWriteFailure.Stage.RECORD, save.lastWriteFailure().stage());
                saver.append(key, next, null, true);
                assertEquals("2", next.getUid());
                saver.finish(key, old);
                saver.finish(key, old);
                assertEquals(2, save.getLogCount());
                assertTrue(save.isRunning("2"));
                assertEquals("old", save.getLog("1").getLog());
                assertEquals("next", save.getLog("2").getLog());
                saver.finish(key, next);
                assertEquals(4, delivered.get());
                assertTrue(save.livePath().isEmpty());
                assertEquals(2, save.detailStats()[6]);
                assertEquals(1, save.detailStats()[7]);
                assertEquals(0, save.detailStats()[0]);
            }
        }
    }

    // 正文已写但计数发布失败时，即使起止正文相同也必须补发。清空后恢复跳写优化。
    @Test public void recoverCountAndResetGeneration() {
        for (boolean fast : new boolean[]{false, true}) {
            try (FaultSave save = new FaultSave()) {
                save.rejectCounts = 2;
                var root = new LogInfo(new NormalLog("root"), fast);
                assertTrue(save.append(root, null, true));
                assertEquals(0, save.getLogCount());
                var fault = save.lastWriteFailure();
                assertEquals(DetailWriteFailure.Stage.COUNT, fault.stage());
                assertEquals(DetailWriteFailure.Reason.EXCEPTION, fault.reason());
                assertFalse(fault.toString().contains("private content"));
                assertTrue(save.finish(root));
                assertEquals(1, save.getLogCount());
                assertEquals("root", save.getLog("1").getLog());
                save.clearLog();
                assertSame(fault, save.lastWriteFailure());
                assertTrue(save.getGeneration() > fault.generation());
                var next = new LogInfo(new NormalLog("next"), true);
                assertTrue(save.append(next, null, true));
                assertTrue(save.finish(next));
                assertEquals(1, save.detailStats()[8]);
                assertEquals("next", save.getLog("1").getLog());
            }
        }
    }

    // 模拟按编号比较的日志对象，确保身份判断不依赖 equals。
    private static final class NumberedLog extends LogInfo {
        NumberedLog(String value, boolean fast) {
            super(new NormalLog(value), fast);
        }

        @Override public boolean equals(Object other) {
            return other instanceof NumberedLog row && getUid().equals(row.getUid());
        }

        @Override public int hashCode() { return getUid().hashCode(); }
    }

    // 慢写与清空互斥，旧对象即使按值判为相等也不能完成同编号新对象。
    @Test public void clearWhileWritingAndRejectLateFinish() throws Exception {
        for (boolean fast : new boolean[]{false, true}) {
            try (FaultSave save = new FaultSave()) {
                var workers = Executors.newFixedThreadPool(2);
                var entered = new CountDownLatch(1);
                var clearing = new CountDownLatch(1);
                save.writing = entered;
                save.resume = new CountDownLatch(1);
                var old = new NumberedLog("old", fast);
                try {
                    var write = workers.submit(() -> save.append(old, null, true));
                    await(entered);
                    var clear = workers.submit(() -> {
                        clearing.countDown();
                        save.clearLog();
                    });
                    await(clearing);
                    assertFalse(clear.isDone());
                    save.resume.countDown();
                    write.get(5, TimeUnit.SECONDS);
                    clear.get(5, TimeUnit.SECONDS);
                    assertEquals(0, save.getLogCount());
                    var next = new NumberedLog("next", fast);
                    assertTrue(save.append(next, null, true));
                    assertEquals(old, next);
                    assertFalse(save.finish(old));
                    assertTrue(save.isRunning("1"));
                    assertTrue(save.finish(next));
                    assertEquals("next", save.getLog("1").getLog());
                    assertEquals(0, save.detailStats()[7]);
                } finally {
                    save.resume.countDown();
                    workers.shutdownNow();
                    assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
                }
            }
        }
    }

    // 冻结在锁外进行，跨过清空的迟到追加不能占用新编号，也不能触发多余通知。
    @Test public void clearDuringFreezeSuppressesStaleNotification() throws Exception {
        try (FaultSave save = new FaultSave()) {
            var saver = isolated(save);
            var delivered = new AtomicInteger();
            saver.addListener(current -> delivered.incrementAndGet());
            var entered = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var late = new LogInfo(new NormalLog("late"), true) {
                @Override public Log getLogObject() {
                    entered.countDown();
                    await(resume);
                    return super.getLogObject();
                }
            };
            var worker = Executors.newSingleThreadExecutor();
            try {
                String key = save.getKey();
                var write = worker.submit(() -> saver.append(key, late, null, true));
                await(entered);
                saver.clearLog(key);
                saver.addMessage(key, "current");
                resume.countDown();
                write.get(5, TimeUnit.SECONDS);
                assertEquals(2, delivered.get());
                assertEquals(1, save.getLogCount());
                assertEquals("current", save.getLog("1").getLog());
                assertTrue(save.livePath().isEmpty());
            } finally {
                resume.countDown();
                worker.shutdownNow();
                assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    // 清空和编号复用发生在旧节点收尾快照期间，迟到的异常不能结束新节点或额外通知。
    @Test public void clearDuringFailedFinishKeepsReplacement() throws Exception {
        try (FaultSave save = new FaultSave()) {
            var saver = isolated(save);
            var delivered = new AtomicInteger();
            saver.addListener(current -> delivered.incrementAndGet());
            var entered = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var old = new LogInfo(new NormalLog("old"), true) {
                volatile boolean fail;

                @Override public Log getLogObject() {
                    if (!fail) return super.getLogObject();
                    entered.countDown();
                    await(resume);
                    throw new IllegalStateException("late");
                }
            };
            var worker = Executors.newSingleThreadExecutor();
            try {
                String key = save.getKey();
                saver.append(key, old, null, true);
                old.fail = true;
                var finish = worker.submit(() -> saver.finish(key, old));
                await(entered);
                saver.clearLog(key);
                var next = new LogInfo(new NormalLog("next"), true);
                saver.append(key, next, null, true);
                resume.countDown();
                finish.get(5, TimeUnit.SECONDS);
                assertEquals(3, delivered.get());
                assertTrue(save.isRunning("1"));
                assertEquals("next", save.getLog("1").getLog());
                saver.finish(key, next);
                assertEquals(4, delivered.get());
                assertTrue(save.livePath().isEmpty());
            } finally {
                resume.countDown();
                worker.shutdownNow();
                assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    // 打开阶段拒绝三次后恢复，写入只接收新事件，不重放先前的业务调用。
    @Test public void unavailableStorageDoesNotBreakCleanup() {
        try (FaultSave save = new FaultSave()) {
            var opens = new AtomicInteger();
            var saver = new LogSaver() {
                @Override public LogSave getLogSave(String key) {
                    if (opens.incrementAndGet() <= 3) throw new IllegalStateException("unavailable");
                    return save;
                }
            };
            var delivered = new AtomicInteger();
            saver.addListener(current -> delivered.incrementAndGet());
            String key = save.getKey();
            var row = new LogInfo(new NormalLog("old"), false);
            saver.append(key, row, null, true);
            saver.finish(key, row);
            saver.clearLog(key);
            saver.addMessage(key, "new");
            assertEquals(4, opens.get());
            assertEquals(1, delivered.get());
            assertEquals(1, save.getLogCount());
            assertEquals("new", save.getLog("1").getLog());
        }
    }

    // 直接向同一写入组件压满 64 条，再提交单个超限正文，逐条从真实存储读回。
    @Test public void pressureAndOversizeRoundTrip() {
        try (FaultSave save = new FaultSave()) {
            var writes = new DetailWrites(save::writeRecord, save::publishCount);
            for (int n = 1; n <= DetailWrites.MAX_RECORDS + 1; n++) {
                var row = new LogInfo(new NormalLog("event-" + n), true);
                row.setUid(Integer.toString(n));
                writes.offer(row.getUid(), row, DetailCodec.record(row, DetailCodec.freeze(row)), n);
            }
            assertEquals(DetailWrites.MAX_RECORDS, save.getLogCount());
            String large = "大".repeat(DetailWrites.MAX_BYTES / 2 + 1);
            var row = new LogInfo(new NormalLog(large), true);
            int last = DetailWrites.MAX_RECORDS + 2;
            row.setUid(Integer.toString(last));
            writes.offer(row.getUid(), row, DetailCodec.record(row, DetailCodec.freeze(row)), last);
            writes.drain();
            assertEquals(last, save.getLogCount());
            for (int n = 1; n < last; n++) {
                assertEquals("event-" + n, save.getLog(Integer.toString(n)).getLog());
            }
            assertEquals(large, save.getLog(row.getUid()).getLog());
            assertEquals(DetailWrites.MAX_RECORDS, writes.stats()[2]);
            assertEquals(0, writes.stats()[0]);
            assertEquals(0, writes.stats()[1]);
            assertEquals(0, writes.stats()[7]);
        }
    }
}
