package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.runtime.adapter.AdapterRequest;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest.Key;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest.State;

import static org.junit.Assert.*;

public class RequestLifecycleTest {
    private static final Key KEY = new Key("private title", 2, 3, 4, 5, 6, "act");

    // 即使同一张卡停在同一业务步，旧分支、旧代次或不同请求也不能恢复。
    @Test public void wrongIdentityAndLegacyCompletion() {
        AtomicInteger freed = new AtomicInteger();
        try (var call = new AdapterRequest<Integer>(KEY, v -> freed.incrementAndGet(), 0, System::nanoTime)) {
            assertFalse(KEY.toString().contains("private title"));
            assertFalse(call.complete("private title", 5, 1));
            assertFalse(call.complete(new Key("old", 2, 3, 4, 5, 6, "act"), 1));
            assertFalse(call.complete(new Key(KEY.runId(), 1, 3, 4, 5, 6, "act"), 1));
            assertFalse(call.complete(new Key(KEY.runId(), 2, 1, 4, 5, 6, "act"), 1));
            assertFalse(call.complete(new Key(KEY.runId(), 2, 3, 1, 5, 6, "act"), 1));
            assertFalse(call.complete(new Key(KEY.runId(), 2, 3, 4, 1, 6, "act"), 1));
            assertFalse(call.complete(new Key(KEY.runId(), 2, 3, 4, 5, 1, "act"), 1));
            assertFalse(call.complete(new Key(KEY.runId(), 2, 3, 4, 5, 6, "other"), 1));
            assertEquals(8, freed.get());
            assertTrue(call.complete(KEY, 12));
            assertEquals(Integer.valueOf(12), call.take());
            assertEquals(State.CONSUMED, call.status());
        }
    }

    // 截止前送达的回执保留到恢复。到期或之后到达只归还资源，不能重试。
    @Test public void deadlineAndClockWrap() throws Exception {
        for (int i = 9; i <= 11; i++) {
            AtomicLong clock = new AtomicLong(Long.MAX_VALUE - 4);
            AtomicInteger freed = new AtomicInteger();
            try (var call = new AdapterRequest<Integer>(KEY, v -> freed.incrementAndGet(), 10, clock::get)) {
                clock.addAndGet(i);
                assertEquals(i < 10, call.complete(KEY, 42));
                clock.addAndGet(100);
                assertEquals(i < 10 ? State.READY : State.UNKNOWN, call.await());
                if (i < 10) assertEquals(Integer.valueOf(42), call.take());
                else assertThrows(IllegalStateException.class, call::take);
            }
            assertEquals(i < 10 ? 0 : 1, freed.get());
        }
    }

    // 异步回执仅唤醒调度方，生产者不能自行取值。
    @Test(timeout = 5000) public void onlyOwnerConsumes() throws Exception {
        try (var call = new AdapterRequest<Integer>(KEY, ignored -> fail(), 0, System::nanoTime)) {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread callback = new Thread(() -> {
                try {
                    assertTrue(call.complete(KEY, 7));
                    assertThrows(IllegalStateException.class, call::take);
                } catch (Throwable error) {
                    failure.set(error);
                }
            });
            callback.start();
            assertEquals(State.READY, call.await());
            callback.join();
            assertNull(failure.get());
            assertEquals(Integer.valueOf(7), call.take());
        }
    }

    // 停止唤醒无期限等待，回调迟到或释放器抛错都不能重新取得结果。
    @Test(timeout = 5000) public void stoppedWaitAndFailingCleanup() throws Exception {
        AtomicInteger released = new AtomicInteger();
        var call = new AdapterRequest<Integer>(KEY, v -> {
            released.incrementAndGet();
            throw new UnsupportedOperationException();
        }, 0, System::nanoTime);
        Thread stop = new Thread(call::cancel);
        stop.start();
        assertEquals(State.CANCELLED, call.await());
        stop.join();
        assertThrows(UnsupportedOperationException.class, () -> call.complete(KEY, 1));
        assertThrows(IllegalStateException.class, call::take);
        call.close();
        assertEquals(1, released.get());
    }

    // 已到达并暂存的回执不可在取消后取走，由持有者在锁外统一回收。
    @Test public void cancelBufferedResult() throws Exception {
        AtomicInteger releases = new AtomicInteger();
        var request = new AdapterRequest<Integer>(KEY, v -> releases.incrementAndGet(), 0, System::nanoTime);
        assertTrue(request.complete(KEY, 1));
        request.cancel();
        assertEquals(State.CANCELLED, request.await());
        assertThrows(IllegalStateException.class, request::take);
        assertEquals(0, releases.get());
        request.close();
        request.close();
        assertEquals(1, releases.get());
    }

    // 完成先于停止时只回收一次。释放异常不得残留一个可再次消费的回执。
    @Test public void closeReadyOutsideLock() {
        AtomicInteger released = new AtomicInteger();
        AtomicReference<AdapterRequest<Integer>> holder = new AtomicReference<>();
        var call = new AdapterRequest<Integer>(KEY, v -> {
            assertFalse(Thread.holdsLock(holder.get()));
            released.incrementAndGet();
            throw new UnsupportedOperationException();
        }, 0, System::nanoTime);
        holder.set(call);
        assertTrue(call.complete(KEY, 1));
        assertThrows(UnsupportedOperationException.class, call::close);
        call.close();
        assertEquals(State.CANCELLED, call.status());
        assertEquals(1, released.get());
    }
}
