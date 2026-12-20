package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;

/** 在隔离包里阻塞或拒绝特定 MMKV 提交，检测出错时的根任务隔离、交付和诊断。 */
public final class DetailPressureDeviceTest {
    private static final String SECRET = "r22-sensitive-value";

    @Before public void requireSandbox() {
        Bench.require("r22");
    }

    private static final class Store extends LogSave implements AutoCloseable {
        int writes, publishes;
        boolean rejectRecords, rejectDuplicate, retryCount;
        CountDownLatch stalled, release;

        Store() {
            super("r22-" + UUID.randomUUID(), Bench.app.getCacheDir() + "/" + AppUtil.LOG_DIR_NAME);
        }

        // 第二次写正文拒绝，验证计数重试不会再次提交正文。
        @Override boolean writeRecord(String uid, String json) {
            writes++;
            if (rejectRecords || (rejectDuplicate && writes > 1)) return false;
            return super.writeRecord(uid, json);
        }

        // 在正文成功、计数尚未发布的边界挂起或抛出。
        @Override boolean publishCount(int index) {
            publishes++;
            if (stalled != null) {
                stalled.countDown();
                await(release);
                stalled = null;
            }
            if (retryCount && publishes == 1) throw new IllegalStateException(SECRET);
            return super.publishCount(index);
        }

        @Override public void close() {
            clearLog();
            assertTrue(recycle());
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    // 每个夹具独享监听器，故障键不创建真实存储。
    private static LogSaver isolated(Store... stores) {
        return new LogSaver() {
            @Override public LogSave getLogSave(String key) {
                for (Store store : stores) {
                    if (store.getKey().equals(key)) return store;
                }
                throw new IllegalStateException(SECRET);
            }
        };
    }

    // 记录结束时不得还有运行节点、积压字节或未审查的失败。
    private static JSONObject result(Store store, String scenario, boolean fast, int errors, int lost) throws Exception {
        long[] stats = store.detailStats();
        assertTrue(store.livePath().isEmpty());
        assertEquals(0, stats[0]);
        assertEquals(0, stats[1]);
        assertEquals(errors, stats[6]);
        assertEquals(lost, stats[7]);
        return new JSONObject().put("kind", "logPressure").put("case", scenario).put("fast", fast)
                .put("writes", store.writes).put("publishes", store.publishes)
                .put("pending", stats[0]).put("pendingBytes", stats[1]).put("errors", stats[6]).put("lost", stats[7]);
    }

    // 有界队列外的超大正文与普通写入走同一份重试契约，不删减日志。
    @Test public void recoverCountWithoutRewritingLargeBody() throws Exception {
        String body = "测".repeat(DetailWrites.MAX_BYTES / 2 + 1);
        for (boolean fast : new boolean[]{false, true}) {
            try (Store store = new Store()) {
                store.retryCount = store.rejectDuplicate = true;
                assertTrue(store.append(new LogInfo(new NormalLog(body), fast), null, false));
                assertEquals(1, store.writes);
                assertEquals(2, store.publishes);
                assertNull(store.lastWriteFailure());
                assertEquals(1, store.getLogCount());
                assertEquals(body, store.getLog("1").getLog());
                Bench.emit(result(store, "countRetry", fast, 1, 0).put("chars", body.length()));
            }
        }
    }

    // 任务 A 持有提交锁，自己的读者必须等待。任务 B 仍能完整落盘，异步父节点可先结束。
    @Test public void stalledPublisherOnlyBlocksOwnReaders() throws Exception {
        for (boolean fast : new boolean[]{false, true}) {
            try (Store blocked = new Store(); Store free = new Store()) {
                var saver = isolated(blocked, free);
                var first = new AtomicInteger();
                var second = new AtomicInteger();
                saver.addListener(save -> (save == blocked ? first : second).incrementAndGet());
                var workers = Executors.newFixedThreadPool(3);
                var entered = blocked.stalled = new CountDownLatch(1);
                var readerEntered = new CountDownLatch(1);
                blocked.release = new CountDownLatch(1);
                try {
                    var root = new LogInfo(new NormalLog("A"), fast);
                    var writer = workers.submit(() -> saver.append(blocked.getKey(), root, null, true));
                    await(entered);
                    var reader = workers.submit(() -> {
                        readerEntered.countDown();
                        return blocked.getLogCount();
                    });
                    await(readerEntered);
                    var other = workers.submit(() -> {
                        String key = free.getKey();
                        var parent = new LogInfo(new NormalLog("B"), !fast);
                        var child = new LogInfo(new NormalLog("child"), fast);
                        saver.append(key, parent, null, true);
                        saver.append(key, child, parent, true);
                        saver.finish(key, parent);
                        assertEquals(Map.of("1", false, child.getUid(), true), free.livePath());
                        saver.finish(key, child);
                        assertEquals(1, free.getLogCount());
                        assertEquals("B", free.getLog("1").getLog());
                        assertEquals(List.of(child.getUid()), free.getLog("1").childrenFrom(0));
                        assertEquals("child", free.getLog(child.getUid()).getLog());
                    });
                    other.get(5, TimeUnit.SECONDS);
                    assertFalse(writer.isDone());
                    assertFalse(reader.isDone());
                    assertEquals(0, first.get());
                    assertEquals(4, second.get());
                    blocked.release.countDown();
                    writer.get(5, TimeUnit.SECONDS);
                    assertEquals(1, reader.get(5, TimeUnit.SECONDS).intValue());
                    saver.finish(blocked.getKey(), root);
                    assertEquals("A", blocked.getLog("1").getLog());
                    assertEquals(2, first.get());
                    Bench.emit(result(blocked, "blocked", fast, 0, 0).put("events", first.get()));
                    Bench.emit(result(free, "independent", !fast, 0, 0).put("events", second.get()));
                } finally {
                    blocked.release.countDown();
                    workers.shutdownNow();
                    assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS));
                }
            }
        }
    }

    // 连续拒绝写入、打开、通知。只对重复诊断限频，每个交付和异常仍累计，恢复后从新代次开始。
    @Test public void faultStormRetainsDeliveryAndRedactsDiagnostics() throws Exception {
        for (boolean fast : new boolean[]{false, true}) {
            try (Store store = new Store()) {
                var saver = isolated(store);
                Set<AppLog.Entry> before = Collections.newSetFromMap(new IdentityHashMap<>());
                before.addAll(AppLog.getLogs());
                var delivered = new AtomicInteger();
                saver.addListener(current -> delivered.incrementAndGet());
                LogSaveListener broken = current -> { throw new IllegalStateException(SECRET); };
                saver.addListener(broken);
                String key = store.getKey();
                store.rejectRecords = true;
                for (int i = 0; i < 16; i++) {
                    saver.addMessage(SECRET, SECRET);
                    saver.append(key, new LogInfo(new NormalLog(SECRET), fast), null, false);
                }
                saver.removeListener(broken);
                assertEquals(16, saver.failureCount(LogSaver.Failure.OPEN));
                assertEquals(16, saver.failureCount(LogSaver.Failure.LISTENER));
                assertEquals(0, saver.failureCount(LogSaver.Failure.APPEND));
                assertEquals(16, delivered.get());
                assertEquals(32, store.writes);
                assertEquals(0, store.publishes);
                assertEquals(0, store.getLogCount());
                assertEquals(16, store.lastWriteFailure().number());
                int storage = 0, opens = 0, callbacks = 0;
                for (AppLog.Entry entry : AppLog.getLogs()) {
                    if (before.contains(entry) || !"任务日志".equals(entry.tag())) continue;
                    String message = entry.message();
                    assertFalse(message.contains(SECRET));
                    assertTrue(message.length() <= 256);
                    if (message.startsWith("写入重试耗尽")) storage++;
                    if (message.startsWith(LogSaver.Failure.OPEN.label)) opens++;
                    if (message.startsWith(LogSaver.Failure.LISTENER.label)) callbacks++;
                }
                assertEquals(5, storage);
                assertEquals(5, opens);
                assertEquals(5, callbacks);
                store.rejectRecords = false;
                saver.clearLog(key);
                saver.append(key, new LogInfo(new NormalLog("recovered"), fast), null, false);
                assertEquals(18, delivered.get());
                assertEquals(1, store.getLogCount());
                assertEquals("recovered", store.getLog("1").getLog());
                Bench.emit(result(store, "faultStorm", fast, 32, 16).put("events", delivered.get())
                        .put("storageReports", storage).put("openReports", opens).put("listenerReports", callbacks)
                        .put("openErrors", saver.failureCount(LogSaver.Failure.OPEN))
                        .put("listenerErrors", saver.failureCount(LogSaver.Failure.LISTENER)));
            }
        }
    }
}
