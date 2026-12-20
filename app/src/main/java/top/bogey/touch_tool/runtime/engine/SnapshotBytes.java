package top.bogey.touch_tool.runtime.engine;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import top.bogey.touch_tool.runtime.nativecore.RustBuffer;

/** 小端顺序写入。所有长度按字节计，文本值额外记录 UTF-16 单元数。 */
final class SnapshotBytes {
    // TTD1 和外层 16 字节 TTCR 头共同占用总预算。
    static final int MAX = RustBuffer.MAX_PAYLOAD;
    private byte[] buffer;
    private int size;

    SnapshotBytes(int capacity) {
        buffer = new byte[capacity];
    }

    int size() {
        return size;
    }

    int capacity() { return buffer.length; }

    // 缓冲归还前擦除本次数据，未使用的尾部在前次归还时已清零。
    void clear() {
        Arrays.fill(buffer, 0, size, (byte) 0);
        size = 0;
    }

    // 使用 long 做加法，避免大字段造成整型溢出。
    private void reserve(long bytes) {
        long end = size + bytes;
        if (end > MAX) throw new IllegalArgumentException("任务快照含协议头超过 64 MiB");
        if (end > buffer.length)
            buffer = Arrays.copyOf(buffer, Math.min(MAX, Math.max((int) end, buffer.length * 2)));
    }

    void word(int n) {
        reserve(4);
        buffer[size++] = (byte) n;
        buffer[size++] = (byte) (n >>> 8);
        buffer[size++] = (byte) (n >>> 16);
        buffer[size++] = (byte) (n >>> 24);
    }

    void wide(long n) {
        word((int) n);
        word((int) (n >>> 32));
    }

    // 元数据要求有效 Unicode。ASCII ID 可直接写入，避免为每个 UUID 建临时数组。
    void name(String s) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException("空标识");
        int n = s.length();
        for (int i = 0; i < n; i++) {
            if (s.charAt(i) < 128) continue;
            if (n > MAX) throw new IllegalArgumentException("标识过长");
            byte[] raw = s.getBytes(StandardCharsets.UTF_8);
            if (!s.equals(new String(raw, StandardCharsets.UTF_8)))
                throw new IllegalArgumentException("非法标识编码");
            word(raw.length);
            append(raw, raw.length);
            return;
        }
        word(n);
        reserve(n);
        for (int i = 0; i < n; i++) buffer[size++] = (byte) s.charAt(i);
    }

    // Java 截取可能产生单独的高、低代理项，不经 UTF-8 中转。
    void text(String s) {
        word(s.length());
        reserve((long) s.length() * 2);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            buffer[size++] = (byte) c;
            buffer[size++] = (byte) (c >>> 8);
        }
    }

    private void append(byte[] data, int count) {
        reserve(count);
        System.arraycopy(data, 0, buffer, size, count);
        size += count;
    }

    // 只在结构和参数都确定后合成一份连续快照。
    static byte[] join(SnapshotBytes... sections) {
        return joinOrReuse(null, sections);
    }

    // 仅复用已完全相同的不可变载荷。逐段按写入长度比较，空段、末段和字段边界均不省略。
    static byte[] joinOrReuse(byte[] previous, SnapshotBytes... sections) {
        long total = 0;
        for (SnapshotBytes section : sections) total += section.size;
        if (total > MAX) throw new IllegalArgumentException("任务快照含协议头超过 64 MiB");
        if (previous != null && previous.length == total && matches(previous, sections)) return previous;
        SnapshotBytes result = new SnapshotBytes((int) total);
        for (SnapshotBytes section : sections) result.append(section.buffer, section.size);
        return result.buffer;
    }

    private static boolean matches(byte[] previous, SnapshotBytes[] sections) {
        int offset = 0;
        for (SnapshotBytes section : sections)
            for (int i = 0; i < section.size; i++)
                if (section.buffer[i] != previous[offset++]) return false;
        return true;
    }
}
