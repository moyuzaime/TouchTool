package top.bogey.touch_tool.runtime.nativecore;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.*;

/** Java、设备和 Rust 共用同一份 v1 参考帧。 */
public class RustBufferTest {
    @Test public void headerAndPayload() throws Exception {
        byte[] frame = Files.readAllBytes(Path.of("src/androidTest/assets/r16/ttcr-ttd1-v1.bin"));
        byte[] payload = Arrays.copyOfRange(frame, 16, frame.length);
        assertEquals(64 * 1024 * 1024 - 16, RustBuffer.MAX_PAYLOAD);
        assertEquals(payload.length, RustBuffer.size(frame));
        assertArrayEquals(frame, RustBuffer.encode(payload));
        for (int n = 0; n < frame.length; n++) {
            byte[] truncated = Arrays.copyOf(frame, n);
            assertEquals(RustError.BOUNDS, assertThrows(RustError.class, () -> RustBuffer.size(truncated)).code());
        }
        for (int offset : new int[]{0, 4, 8, 12}) {
            for (int value : new int[]{-1, 0, Integer.MAX_VALUE}) {
                byte[] changed = frame.clone();
                ByteBuffer.wrap(changed).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value);
                assertEquals(offset < 8 ? RustError.PROTOCOL : RustError.BOUNDS,
                        assertThrows(RustError.class, () -> RustBuffer.size(changed)).code());
            }
        }
        assertEquals(RustError.BOUNDS, assertThrows(RustError.class, () -> RustBuffer.encode(null)).code());
    }

    // 版本不符时拒绝所有能力，新库的额外能力不影响旧请求。
    @Test public void capabilityVersion() {
        long flags = RustCapabilities.FRAME_PLAN | RustCapabilities.FRAMES;
        assertFalse(new RustCapabilities(2, flags).supports(0));
        assertFalse(new RustCapabilities(1, RustCapabilities.FRAMES).supports(flags));
        assertTrue(new RustCapabilities(1, Long.MIN_VALUE | flags).supports(flags));
    }
}
