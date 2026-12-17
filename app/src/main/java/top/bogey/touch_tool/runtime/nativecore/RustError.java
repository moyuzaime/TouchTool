package top.bogey.touch_tool.runtime.nativecore;

/** 与 touch-bridge::Error 共享错误码。消息只记录调用阶段，不携带任务内容。 */
public final class RustError extends RuntimeException {
    public static final int STALE = -1, BOUNDS = -2, PROTOCOL = -3, EXHAUSTED = -4,
            PANIC = -5, TYPE = -6, INVALID = -7, UNAVAILABLE = -8, UNSUPPORTED = -9;
    private final int code;

    RustError(int code, String operation) {
        super(operation + " 失败，Rust 错误码 " + code);
        this.code = code;
    }

    public int code() { return code; }

    // 数据值本身可能为负的接口使用输出数组，返回值始终是状态或非负编号。
    static long check(long result, String operation) {
        if (result < 0) throw new RustError((int) result, operation);
        return result;
    }
}
