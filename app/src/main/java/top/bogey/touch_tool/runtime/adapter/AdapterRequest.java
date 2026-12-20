package top.bogey.touch_tool.runtime.adapter;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** 一次派发只允许一个回执。生产者交还结果，只有创建请求的线程能取走结果。 */
public final class AdapterRequest<T> implements AutoCloseable {
    /** 身份只在进程内有效。分支与根代次分别取自各自的运行实例。 */
    public record Key(String runId, long generation, long branch, long frame, long step,
                      long sequence, String action) {
        public Key {
            Objects.requireNonNull(runId);
            Objects.requireNonNull(action);
        }

        // runId 可能含任务标题，不能输出到诊断日志。
        @Override public String toString() {
            return "generation=" + generation + " branch=" + branch + " frame=" + frame
                    + " step=" + step + " sequence=" + sequence;
        }
    }

    public enum State { PENDING, READY, CONSUMED, CANCELLED, UNKNOWN }

    private final Key key;
    private final Consumer<T> release;
    private final Thread owner = Thread.currentThread();
    private final LongSupplier clock;
    private final long started;
    private final long timeoutNanos;
    private T result;
    private State state = State.PENDING;
    private boolean held;

    // 旧协议只供同步单步的调用方使用，不能拿简化身份完成新协议的请求。
    public AdapterRequest(String runId, long step, Consumer<T> release) {
        this(new Key(runId, 0, 0, 0, step, 0, ""), release, 0, System::nanoTime);
    }

    // 0 表示沿用原业务自身的超时。单调时钟按差值计算，避免绝对截止时间溢出。
    public AdapterRequest(Key key, Consumer<T> release, long timeoutNanos, LongSupplier clock) {
        if (timeoutNanos < 0) throw new IllegalArgumentException("请求时限不能为负");
        this.key = Objects.requireNonNull(key);
        this.release = Objects.requireNonNull(release);
        this.clock = Objects.requireNonNull(clock);
        this.timeoutNanos = timeoutNanos;
        started = clock.getAsLong();
    }

    public Key key() { return key; }
    public long elapsedNanos() { return clock.getAsLong() - started; }

    public boolean complete(String owner, long number, T value) {
        return complete(new Key(owner, 0, 0, 0, number, 0, ""), value);
    }

    // 回执与超时在同一把锁内决定先后，资源释放一律在锁外进行。
    public boolean complete(Key reply, T value) {
        synchronized (this) {
            if (key.equals(reply) && status() == State.PENDING) {
                result = value;
                held = true;
                state = State.READY;
                notifyAll();
                return true;
            }
        }
        release.accept(value);
        return false;
    }

    // 提交后没有回执时只能报告结果未知，禁止自动重新派发。
    public synchronized State status() {
        if (state == State.PENDING && timeoutNanos > 0 && elapsedNanos() >= timeoutNanos) {
            state = State.UNKNOWN;
            notifyAll();
        }
        return state;
    }

    // 由调度线程在 JNI 返回后等待，回调线程不恢复 VM。
    public synchronized State await() throws InterruptedException {
        checkOwner();
        while (status() == State.PENDING) {
            if (timeoutNanos == 0) wait();
            else {
                long remaining = timeoutNanos - elapsedNanos();
                if (remaining > 0) TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
        }
        return state;
    }

    public synchronized T take() {
        checkOwner();
        if (state != State.READY) throw new IllegalStateException("动作请求失效");
        T value = result;
        result = null;
        held = false;
        state = State.CONSUMED;
        return value;
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("只有调度线程可消费回执");
    }

    // 停止线程只唤醒等待者。已交回的资源由调度线程 close 统一释放。
    public synchronized void cancel() {
        if (state == State.PENDING || state == State.READY) {
            state = State.CANCELLED;
            notifyAll();
        }
    }

    @Override public void close() {
        T discard;
        synchronized (this) {
            cancel();
            if (!held) return;
            held = false;
            discard = result;
            result = null;
            state = State.CANCELLED;
        }
        release.accept(discard);
    }
}
