package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class PlanCacheTest {
    private static final class MockPlan implements PlanCache.Plan {
        final AtomicInteger closed = new AtomicInteger();
        @Override public long retainedBytes() { return 9; }
        boolean failClose;
        @Override public void close() {
            assertEquals(1, closed.incrementAndGet());
            if (failClose) throw new IllegalStateException("模拟句柄异常");
        }
    }

    private static PlanCache<String, MockPlan> cache(long budget) {
        return cache(budget, new AtomicLong());
    }

    private static PlanCache<String, MockPlan> cache(long budget, AtomicLong leased) {
        return new PlanCache<>(budget, new PlanCache.Versions<>() {
            @Override public boolean equivalent(String a, String b) { return a.equals(b); }
            @Override public long retainedBytes(String s) { return s.length(); }
        }, leased);
    }

    // 100 个实例重复使用同一版本，参数变动后新旧租约互不影响。
    @Test public void versionsAndEviction() {
        var cache = cache(20);
        MockPlan a = new MockPlan();
        var first = cache.acquire("task", "a", v -> a);
        for (int i = 0; i < 100; i++) {
            try (var hit = cache.acquire("task", "a", v -> { throw new AssertionError(); })) {
                assertSame(a, hit.plan());
                assertTrue(hit.reused());
            }
        }
        MockPlan b = new MockPlan();
        try (var second = cache.acquire("task", "b", v -> b)) {
            assertFalse(second.reused());
            assertSame(a, first.plan());
            assertEquals(0, a.closed.get());
            first.close();
            first.close();
            assertEquals(1, a.closed.get());
            assertThrows(IllegalStateException.class, first::plan);
            cache.invalidate("task");
            assertEquals(0, cache.cachedBytes());
            assertEquals(0, b.closed.get());
        }
        assertEquals(1, b.closed.get());
        cache.close();
        assertThrows(IllegalStateException.class, () -> cache.acquire("task", "a", v -> a));
    }

    // 提示只提供版本，不持有租约，更不能在删除后把已关闭的句柄当命中返回。
    @Test public void versionHintDoesNotBorrowPlan() {
        var cache = cache(10);
        var first = new MockPlan();
        assertNull(cache.beginFrameLookup("task"));
        try (var lease = cache.acquire("task", "a", value -> first)) {
            assertFalse(lease.reused());
        }
        String hint = cache.beginFrameLookup("task");
        assertEquals("a", hint);
        cache.invalidate("task");
        assertNull(cache.beginFrameLookup("task"));
        assertEquals(1, first.closed.get());
        try (var lease = cache.acquire("task", hint, value -> new MockPlan())) {
            assertFalse(lease.reused());
            assertNotSame(first, lease.plan());
        }
        cache.close();
        assertNull(cache.beginFrameLookup("task"));
    }

    // 迟到的回退只淘汰当时看到的版本。新旧版本即使内容相同，也不能跨代次释放。
    @Test public void rejectedFrameRetiresOnlyObservedVersion() {
        var leased = new AtomicLong();
        var cache = cache(10, leased);
        MockPlan first = new MockPlan(), second = new MockPlan();
        String key = new String("a");
        try (var old = cache.acquire("task", key, v -> first)) {
            String observed = cache.beginFrameLookup("task");
            cache.discardHint("task", observed);
            assertEquals(10, leased.get());
            assertEquals(0, cache.cachedBytes());
            assertSame(first, old.plan());
            try (var fresh = cache.acquire("task", new String("a"), v -> second)) {
                cache.discardHint("task", observed);
                assertSame(second, fresh.plan());
                assertEquals(10, cache.cachedBytes());
                assertEquals(0, second.closed.get());
            }
        }
        assertEquals(1, first.closed.get());
        assertEquals(0, leased.get());
        cache.close();
        assertEquals(1, second.closed.get());
    }

    // 新请求可能因预检拒绝而根本不调用 acquire，之前的在途编译仍不应重新填回缓存。
    @Test public void rejectedFrameSupersedesPendingCompile() throws Exception {
        var cache = cache(10);
        var worker = Executors.newSingleThreadExecutor();
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        MockPlan old = new MockPlan();
        try {
            var result = worker.submit(() -> cache.acquire("task", "a", v -> {
                started.countDown();
                try {
                    assertTrue(resume.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) { throw new AssertionError(e); }
                return old;
            }));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertNull(cache.beginFrameLookup("task"));
            resume.countDown();
            try (var lease = result.get(5, TimeUnit.SECONDS)) {
                assertSame(old, lease.plan());
                assertEquals(0, cache.cachedBytes());
            }
            assertEquals(1, old.closed.get());
        } finally {
            resume.countDown();
            worker.shutdownNow();
            cache.close();
        }
    }

    // 迟到的编译结果不能穿过失效边界。
    @Test public void trimDuringCompile() throws Exception {
        var cache = cache(10);
        var worker = Executors.newSingleThreadExecutor();
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        MockPlan a = new MockPlan();
        try {
            var pending = worker.submit(() -> cache.acquire("task", "a", v -> {
                started.countDown();
                try {
                    assertTrue(finish.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) { throw new AssertionError(e); }
                return a;
            }));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            cache.clear();
            finish.countDown();
            try (var old = pending.get(5, TimeUnit.SECONDS)) { assertSame(a, old.plan()); }
            assertEquals(1, a.closed.get());
            assertEquals(0, cache.cachedBytes());
        } finally {
            finish.countDown();
            worker.shutdownNow();
            cache.close();
        }
    }

    // 同任务新编译已开始、旧编译先完成时，旧结果只能借给当次调用者。
    @Test public void newerRequestWinsEvenIfOldCompileFinishesFirst() throws Exception {
        AtomicLong bytes = new AtomicLong();
        var worker = Executors.newFixedThreadPool(2);
        var staleStarted = new CountDownLatch(1);
        var freshStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        MockPlan stale = new MockPlan(), fresh = new MockPlan();
        try (var cache = cache(10, bytes)) {
            var a = worker.submit(() -> cache.acquire("task", "a", v -> {
                staleStarted.countDown();
                await(freshStarted);
                return stale;
            }));
            await(staleStarted);
            var b = worker.submit(() -> cache.acquire("task", "b", v -> {
                freshStarted.countDown();
                await(release);
                return fresh;
            }));
            try (var old = a.get(5, TimeUnit.SECONDS)) {
                assertSame(stale, old.plan());
                assertEquals(0, cache.cachedBytes());
                assertEquals(10, bytes.get());
                release.countDown();
                try (var current = b.get(5, TimeUnit.SECONDS);
                     var hit = cache.acquire("task", "b", v -> { throw new AssertionError(); })) {
                    assertSame(fresh, current.plan());
                    assertSame(fresh, hit.plan());
                    assertEquals(10, cache.cachedBytes());
                    cache.invalidate("task");
                    assertEquals(0, cache.cachedBytes());
                    assertEquals(20, bytes.get());
                }
                assertEquals(10, bytes.get());
                assertEquals(1, fresh.closed.get());
            }
            assertEquals(0, bytes.get());
            assertEquals(1, stale.closed.get());
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    // 旧开关的最后两个持有者必须全部归还后才释放。同一内容在另一个开关下独立编译。
    @Test public void leasesAcrossReplacementAndClose() {
        AtomicLong bytes = new AtomicLong();
        var old = cache(10, bytes);
        MockPlan first = new MockPlan(), next = new MockPlan();
        try (var left = old.acquire("task", "a", v -> first);
             var right = old.acquire("task", "a", v -> { throw new AssertionError(); })) {
            old.close();
            assertEquals(10, bytes.get());
            try (var replacement = cache(10, bytes);
                 var run = replacement.acquire("task", "a", v -> next)) {
                assertSame(next, run.plan());
                assertEquals(10, replacement.cachedBytes());
                left.close();
                assertSame(first, right.plan());
                assertEquals(10, bytes.get());
                assertEquals(0, first.closed.get());
            }
            assertEquals(1, next.closed.get());
        }
        assertEquals(1, first.closed.get());
        assertEquals(0, bytes.get());
    }

    // 淘汰抛错不能泄漏尚未返回的租约，也不能阻止本批其余计划关闭。
    @Test public void releaseFailureStillReturnsLeaseAndClosesBatch() {
        AtomicLong bytes = new AtomicLong();
        var cache = cache(20, bytes);
        MockPlan a = new MockPlan(), b = new MockPlan(), c = new MockPlan();
        a.failClose = true;
        cache.acquire("a", "x", v -> a).close();
        cache.acquire("b", "x", v -> b).close();
        assertThrows(IllegalStateException.class, () -> cache.acquire("c", "xx", v -> c));
        assertEquals(1, a.closed.get());
        assertEquals(1, b.closed.get());
        cache.close();
        assertEquals(1, c.closed.get());
        assertEquals(0, bytes.get());
    }

    // 只用同步点模拟提交顺序，避免依赖机器速度。
    private static void await(CountDownLatch signal) {
        try {
            assertTrue(signal.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    // 新版本失败时保留此前已发布的版本，不能让更早的在途编译恢复发布资格。
    @Test public void supersededCompileAndFailure() throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var leased = new AtomicLong();
        MockPlan initial = new MockPlan(), late = new MockPlan();
        try (var cache = cache(10, leased)) {
            cache.acquire("task", "a", v -> initial).close();
            var outstanding = worker.submit(() -> cache.acquire("task", "b", v -> {
                started.countDown();
                await(finish);
                return late;
            }));
            await(started);
            assertThrows(IllegalArgumentException.class, () -> cache.acquire("task", "c", v -> {
                throw new IllegalArgumentException("模拟编译失败");
            }));
            finish.countDown();
            try (var stale = outstanding.get(5, TimeUnit.SECONDS)) {
                assertSame(late, stale.plan());
                assertEquals(10, leased.get());
                try (var hit = cache.acquire("task", "a", v -> { throw new AssertionError(); })) {
                    assertTrue(hit.reused());
                    assertSame(initial, hit.plan());
                }
            }
            assertEquals(1, late.closed.get());
            assertEquals(0, leased.get());
            assertEquals(10, cache.cachedBytes());
        } finally {
            finish.countDown();
            worker.shutdownNow();
        }
        assertEquals(1, initial.closed.get());
    }

    @Test public void budgetAndFailedCompile() {
        var cache = cache(10);
        MockPlan first = new MockPlan();
        cache.acquire("one", "a", v -> first).close();
        assertEquals(10, cache.cachedBytes());
        MockPlan second = new MockPlan();
        cache.acquire("two", "b", v -> second).close();
        assertEquals(1, first.closed.get());
        MockPlan huge = new MockPlan();
        cache.acquire("three", "cc", v -> huge).close();
        assertEquals(1, huge.closed.get());
        assertThrows(IllegalArgumentException.class, () -> cache.acquire("two", "z", v -> {
            throw new IllegalArgumentException();
        }));
        assertEquals(10, cache.cachedBytes());
        cache.close();
        assertEquals(1, second.closed.get());
    }
}
