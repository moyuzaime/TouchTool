package top.bogey.touch_tool.runtime.nativecore;

/** 执行上下文按批推进。已启动实例允许在关闭新启动入口后继续收尾。 */
public final class RustVm {
    public static final int YIELD = 0, REQUEST = 1, WAIT = 2, END = 3,
            PAUSED = 4, STOPPED = 5, ERROR = 6;
    public static final int CONTINUE = 0, PAUSE = 1, STOP = 2;

    /** 等待事件已计入业务步数。steps、ops 自实例启动起累计，动作下标 -1 表示无。 */
    public record Event(int status, int action, long value, long steps, long ops) {}

    private RustVm() {}

    public static RustHandle start(RustHandle plan, int actionIndex) {
        RustCore.require(RustCapabilities.VM);
        return new RustHandle(RustCore.call(0, () -> RustBridge.start(plan.key(), actionIndex)));
    }

    // 同一个实例只允许一个推进方。暂停与停止可以由其他线程异步发送。
    public static Event advance(RustHandle run, int budget) {
        long[] fields = new long[5];
        RustCore.call(40L, () -> RustBridge.advance(run.key(), budget, fields));
        return new Event((int) fields[0], (int) fields[1], fields[2], fields[3], fields[4]);
    }

    public static void resume(RustHandle run, int nextAction) {
        RustCore.call(0, () -> RustBridge.resume(run.key(), nextAction));
    }

    public static void signal(RustHandle run, int signal) {
        RustCore.call(0, () -> RustBridge.signal(run.key(), signal));
    }
}
