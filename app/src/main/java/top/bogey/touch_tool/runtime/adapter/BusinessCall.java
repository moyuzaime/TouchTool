package top.bogey.touch_tool.runtime.adapter;

import android.os.Looper;

import java.util.Objects;
import java.util.function.LongSupplier;

import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.service.TaskRunnable;

/** 单次异步宿主请求。提交者只能投递回执，结果在原任务线程核对并写回。 */
public abstract class BusinessCall<T extends BusinessCall.Value> {
    public enum Outcome { SUCCESS, FAILED, CANCELLED, UNKNOWN }

    // 结果由生产者逐份移交，写回需要保留的内容必须先复制或另取租约。
    public interface Value extends AutoCloseable {
        @Override void close();
    }

    public record Reply(Outcome outcome, Value value) implements AutoCloseable {
        @Override public void close() {
            if (value != null) value.close();
        }
    }

    @FunctionalInterface
    public interface Completion {
        boolean deliver(AdapterRequest.Key key, Reply reply);
    }

    // 创建时只捕获输入，不提交业务。旧同步动作不需要实现此接口。
    public interface Factory {
        BusinessCall<?> prepare(TaskRunnable run);
    }

    private final Class<T> type;
    private final long timeoutNanos;
    private final LongSupplier clock;

    protected BusinessCall(Class<T> type, long timeoutNanos) {
        this(type, timeoutNanos, System::nanoTime);
    }

    // 测试使用可控单调时钟。回调持有的时钟不能捕获任务或页面。
    protected BusinessCall(Class<T> type, long timeoutNanos, LongSupplier clock) {
        this.type = Objects.requireNonNull(type);
        if (timeoutNanos <= 0) throw new IllegalArgumentException("异步业务必须指定时限");
        this.timeoutNanos = timeoutNanos;
        this.clock = Objects.requireNonNull(clock);
    }

    protected abstract void submit(AdapterRequest.Key key, Completion completion);
    protected abstract Pin apply(T value);

    // 停止或未知时可撤销尚未完成的工作，禁止重新派发。调度线程在锁外调用。
    protected void cancel() { }

    // 不在 JNI、实例锁或回调线程内等待。超时仅表明没有按期取得可靠回执。
    final Pin dispatch(TaskRunnable run, ExecuteAction action, long frame, long step) {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("主线程不能等待业务回执");
        AdapterRequest<Reply> request = run.beginBusiness(action, frame, step, BusinessCall::discard,
                timeoutNanos, clock);
        if (request == null) return null;
        Outcome outcome = Outcome.UNKNOWN;
        long wait = 0;
        try (request) {
            submit(request.key(), request::complete);
            long before = request.elapsedNanos();
            AdapterRequest.State state;
            try {
                state = request.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                if (!run.isCurrentInterrupt()) run.stop();
                return null;
            } finally {
                wait = request.elapsedNanos() - before;
            }
            if (state == AdapterRequest.State.CANCELLED) return null;
            if (state != AdapterRequest.State.READY) throw failure(request, "timeout");
            try (Reply reply = run.consumeBusiness(request)) {
                if (reply == null) {
                    if (request.status() != AdapterRequest.State.CONSUMED) return null;
                    throw failure(request, "missing");
                }
                if (reply.outcome() != Outcome.SUCCESS) {
                    if (reply.outcome() == null || reply.value() != null) throw failure(request, "invalid");
                    outcome = reply.outcome();
                    if (outcome == Outcome.CANCELLED) {
                        run.stop();
                        return null;
                    }
                    throw failure(request, outcome.name());
                }
                if (!type.isInstance(reply.value())) throw failure(request, "type");
                Pin out = apply(type.cast(reply.value()));
                BusinessAction.checkExit(action, out);
                outcome = Outcome.SUCCESS;
                return run.isCurrentInterrupt() ? null : out;
            }
        } finally {
            try {
                if (outcome == Outcome.UNKNOWN || outcome == Outcome.CANCELLED) cancel();
            } finally {
                run.finishBusiness(request, outcome, wait);
            }
        }
    }

    // 重复、迟到和错误身份的回执只归还自己的资源。
    private static void discard(Reply reply) {
        if (reply != null) reply.close();
    }

    // 错误不含业务载荷、任务标题或底层异常正文。
    private static IllegalStateException failure(AdapterRequest<?> request, String code) {
        return new IllegalStateException("module=adapter action=" + request.key().action()
                + " " + request.key() + " code=" + code);
    }
}
