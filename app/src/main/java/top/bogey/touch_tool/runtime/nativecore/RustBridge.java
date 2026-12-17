package top.bogey.touch_tool.runtime.nativecore;

/** 唯一 JNI 入口。原生方法使用标准静态符号，保留包名和方法名。 */
final class RustBridge {
    private RustBridge() {}

    static native long version();
    static native long features();
    static native long ping(long value);
    static native long create(long seed);
    static native long read(long handle);
    static native long close(long handle);
    static native long live();
    static native long copyFrame(byte[] frame, byte[] output);
    static native long copyLongs(long[] input, long[] output);
    // 仅 -Pr0Benchmark=true 时包含原生实现。
    static native long measure(int op, int n, long[] input, long[] out);
}
