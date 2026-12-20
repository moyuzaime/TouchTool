package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 不依赖 Android 的有序写入、清空和错误恢复契约。 */
public class DetailWritesTest {
    @Test public void updateRetainsRootPositionAndIdentity() {
        List<String> rows = new ArrayList<>();
        var q = new DetailWrites((key, json) -> rows.add(key + json), n -> rows.add("count" + n));
        Object owner = new Object();
        q.offer("1", owner, "start", 1);
        q.offer("child", new Object(), "body", 0);
        assertEquals(1, q.count());
        assertEquals("start", q.get("1"));
        assertThrows(IllegalStateException.class, () -> q.offer("1", new Object(), "stale", 0));
        q.offer("1", owner, "end", 0);
        assertEquals("end", q.get("1"));
        q.drain();
        assertEquals(List.of("1end", "count1", "childbody"), rows);
        assertEquals(0, q.count());
        assertNull(q.get("1"));
    }

    // 单条批次可立即读取，第二条到达时原位升级，保留第一条的对象身份、根序号与顺序。
    @Test public void promoteSingleAndReuseAfterClear() {
        List<String> saved = new ArrayList<>();
        var q = new DetailWrites((uid, json) -> saved.add(uid + json), n -> saved.add("root" + n));
        Object root = new Object();
        q.offer("1", root, "a", 1);
        assertEquals("a", q.get("1"));
        assertNull(q.get("child"));
        assertEquals(1, q.stats()[0]);
        assertEquals(2, q.stats()[1]);
        q.offer("child", new Object(), "b", 0);
        q.offer("1", root, "c", 0);
        assertEquals(2, q.stats()[0]);
        q.drain();
        q.offer("2", new Object(), "d", 2);
        q.clear();
        assertNull(q.get("2"));
        q.offer("1", new Object(), "e", 1);
        q.drain();
        assertEquals(List.of("1c", "root1", "childb", "1e", "root1"), saved);
        assertEquals(0, q.stats()[0]);
        assertEquals(0, q.stats()[1]);
        assertEquals(2, q.stats()[2]);
        assertEquals(2, q.stats()[4]);
    }

    @Test public void pendingClearDropsOldGeneration() {
        List<String> rows = new ArrayList<>();
        var q = new DetailWrites((key, json) -> rows.add(json), n -> true);
        q.offer("1", new Object(), "original", 1);
        q.clear();
        q.offer("1", new Object(), "replacement", 1);
        q.drain();
        q.drain();
        assertEquals(List.of("replacement"), rows);
    }

    @Test public void capacityAndOversizeAreLossless() {
        List<Integer> rows = new ArrayList<>();
        var q = new DetailWrites((key, json) -> true, rows::add);
        for (int n = 1; n <= 1024; n++) {
            q.offer(String.valueOf(n), new Object(), "x", n);
        }
        q.offer("1025", new Object(), "x".repeat(DetailWrites.MAX_BYTES / 2), 1025);
        q.offer("1026", new Object(), "x".repeat(DetailWrites.MAX_BYTES), 1026);
        q.drain();
        for (int i = 0; i < 1026; i++) assertEquals(i + 1, rows.get(i).intValue());
        assertEquals(DetailWrites.MAX_RECORDS, q.stats()[2]);
        assertEquals(DetailWrites.MAX_BYTES, q.stats()[3]);
        assertEquals(0, q.stats()[0]);
        assertEquals(0, q.stats()[1]);
    }

    @Test public void failedPayloadDoesNotBlockLaterRows() {
        AtomicInteger calls = new AtomicInteger();
        List<String> saved = new ArrayList<>();
        var q = new DetailWrites((key, json) -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException();
            return !key.equals("2") && saved.add(json);
        }, n -> true);
        q.offer("1", new Object(), "first", 1);
        q.offer("2", new Object(), "bad", 2);
        q.offer("3", new Object(), "last", 3);
        q.drain();
        assertEquals(List.of("first", "last"), saved);
        assertEquals(5, calls.get());
        assertEquals(3, q.stats()[6]);
        assertEquals(1, q.stats()[7]);
    }

    // 模拟 LogSave 持锁提交。慢写未返回时清空必须等待，复用编号后只能读到新值。
    @Test public void slowCommitAndReuse() throws Exception {
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var clearing = new CountDownLatch(1);
        List<String> values = new ArrayList<>();
        var q = new DetailWrites((key, json) -> {
            if (json.equals("old")) {
                started.countDown();
                try {
                    assertTrue(resume.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            return values.add(json);
        }, n -> true);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var write = workers.submit(() -> {
                synchronized (q) {
                    q.offer("1", new Object(), "old", 1);
                    q.drain();
                }
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            var clear = workers.submit(() -> {
                clearing.countDown();
                synchronized (q) {
                    assertEquals(List.of("old"), values);
                    values.clear();
                    q.clear();
                    q.offer("1", new Object(), "new", 1);
                    q.drain();
                }
            });
            assertTrue(clearing.await(5, TimeUnit.SECONDS));
            assertFalse(clear.isDone());
            resume.countDown();
            write.get(5, TimeUnit.SECONDS);
            clear.get(5, TimeUnit.SECONDS);
            assertEquals(List.of("new"), values);
            assertEquals(0, q.stats()[0]);
        } finally {
            resume.countDown();
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    // 满队列在当前线程依序排空，单个失败只重试同一份原文，后续交付不降采样。
    @Test public void fullQueueBackpressureWithRetry() {
        var owner = Thread.currentThread();
        List<Integer> committed = new ArrayList<>();
        List<String> retries = new ArrayList<>();
        var q = new DetailWrites((key, json) -> {
            assertSame(owner, Thread.currentThread());
            if ("32".equals(key)) {
                retries.add(json);
                return retries.size() == 2;
            }
            return true;
        }, committed::add);
        for (int n = 1; n <= DetailWrites.MAX_RECORDS; n++) {
            q.offer(Integer.toString(n), new Object(), "payload" + n, n);
        }
        assertTrue(committed.isEmpty());
        q.offer("65", new Object(), "next", 65);
        assertEquals(DetailWrites.MAX_RECORDS, committed.size());
        assertEquals(1, q.stats()[0]);
        q.drain();
        assertEquals(65, committed.size());
        for (int i = 0; i < committed.size(); i++) assertEquals(i + 1, committed.get(i).intValue());
        assertEquals(2, retries.size());
        assertSame(retries.get(0), retries.get(1));
        assertEquals(1, q.stats()[6]);
        assertEquals(0, q.stats()[7]);
        assertNull(q.lastFailure());
    }

    // 正文失败不能发布根计数，耗尽证据跨清空可查，但下一代能安全复用编号。
    @Test public void recordFailureReservesRootAndRedactsPayload() {
        AtomicInteger published = new AtomicInteger();
        var q = new DetailWrites((key, json) -> { throw new IllegalStateException(json); },
                index -> published.incrementAndGet() > 0);
        assertFalse(q.persist("1", "private content", 1));
        assertEquals(0, published.get());
        assertEquals(2, q.nextRoot(0));
        assertEquals(1, q.finishIndex("1", true));
        assertEquals(0, q.finishIndex("child", false));
        assertTrue(q.needsRecovery());
        var failure = q.lastFailure();
        assertEquals(DetailWriteFailure.Stage.RECORD, failure.stage());
        assertEquals(DetailWriteFailure.Reason.EXCEPTION, failure.reason());
        assertEquals(1, failure.number());
        assertEquals("1", failure.uid());
        assertFalse(failure.toString().contains("private"));
        q.clear();
        assertSame(failure, q.lastFailure());
        assertFalse(q.needsRecovery());
        assertEquals(1, q.nextRoot(0));
        assertEquals(0, q.finishIndex("1", true));
        assertFalse(q.persist("private key", "private content", 0));
        assertEquals("?", q.lastFailure().uid());
        assertEquals(1, q.lastFailure().generation());
        assertEquals(2, q.lastFailure().number());
    }

    // 只需重试计数。若再次写正文，模拟的第二次拒写会导致原本可恢复的根记录丢失。
    @Test public void countRetryNeverReplaysCommittedBody() {
        var writes = new AtomicInteger();
        var counts = new AtomicInteger();
        var q = new DetailWrites((uid, json) -> writes.incrementAndGet() == 1, index -> {
            if (counts.incrementAndGet() == 1) throw new IllegalStateException("private content");
            return true;
        });
        assertTrue(q.persist("1", "body", 1));
        assertEquals(1, writes.get());
        assertEquals(2, counts.get());
        assertEquals(1, q.stats()[6]);
        assertEquals(0, q.stats()[7]);
        assertNull(q.lastFailure());
    }

    // 两个提交阶段共享一次重试预算，不能因阶段切换无限延长前台动作。
    @Test public void exhaustedRetryIdentifiesTheLastStage() {
        var writes = new AtomicInteger();
        var counts = new AtomicInteger();
        var q = new DetailWrites((uid, json) -> writes.incrementAndGet() > 1, index -> {
            counts.incrementAndGet();
            return false;
        });
        assertFalse(q.persist("1", "body", 1));
        assertEquals(2, writes.get());
        assertEquals(1, counts.get());
        assertEquals(2, q.stats()[6]);
        assertEquals(1, q.stats()[7]);
        assertEquals(DetailWriteFailure.Stage.COUNT, q.lastFailure().stage());
        assertEquals(DetailWriteFailure.Reason.REJECTED, q.lastFailure().reason());
    }

    // 计数发布失败与正文失败分别定位，超限更新越过排空边界仍补发原编号。
    @Test public void countFailureAndOversizeFinish() {
        List<String> bodies = new ArrayList<>();
        List<Integer> attempts = new ArrayList<>();
        var q = new DetailWrites((uid, json) -> bodies.add(json), index -> {
            attempts.add(index);
            return attempts.size() > 2;
        });
        var owner = new Object();
        q.offer("1", owner, "start", 1);
        String end = "x".repeat(DetailWrites.MAX_BYTES / 2 + 1);
        q.offer("1", owner, end, 0);
        assertEquals(List.of("start", end), bodies);
        assertEquals(List.of(1, 1, 1), attempts);
        assertEquals(0, q.stats()[0]);
        assertEquals(0, q.stats()[1]);
        assertEquals(2, q.stats()[6]);
        assertEquals(1, q.stats()[7]);
        assertEquals(DetailWriteFailure.Stage.COUNT, q.lastFailure().stage());
        assertEquals(DetailWriteFailure.Reason.REJECTED, q.lastFailure().reason());
        assertEquals(1, q.lastFailure().rootIndex());
    }
}
