package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

/** 热命中仍比较完整载荷。临时表清空后，任何已发布字节都不得改变。 */
public class SnapshotBytesTest {
    @Test public void exactAcrossSectionsAndLengths() {
        var prefix = new SnapshotBytes(1);
        var empty = new SnapshotBytes(8);
        var suffix = new SnapshotBytes(1);
        prefix.word(17);
        suffix.wide(-1);
        byte[] original = SnapshotBytes.join(prefix, empty, suffix);
        assertSame(original, SnapshotBytes.joinOrReuse(original, prefix, empty, suffix));
        for (int i = 0; i < original.length; i++) {
            byte[] changed = original.clone();
            changed[i] ^= 1;
            byte[] next = SnapshotBytes.joinOrReuse(changed, prefix, empty, suffix);
            assertNotSame(changed, next);
            assertArrayEquals(original, next);
            assertFalse(Arrays.equals(original, changed));
        }
        assertArrayEquals(original, SnapshotBytes.joinOrReuse(new byte[11], prefix, empty, suffix));
        assertArrayEquals(original, SnapshotBytes.joinOrReuse(Arrays.copyOf(original, 13), prefix, empty, suffix));
        byte[] guard = original.clone();
        prefix.clear();
        suffix.clear();
        assertArrayEquals(guard, original);
        assertEquals(0, SnapshotBytes.joinOrReuse(original, prefix, empty, suffix).length);
    }
}
