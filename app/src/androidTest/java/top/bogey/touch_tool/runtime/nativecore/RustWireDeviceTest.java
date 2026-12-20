package top.bogey.touch_tool.runtime.nativecore;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.TaskSnapshot;

import static org.junit.Assert.*;

/** Java 实际编码、TTCR 传输和 Rust 解码共用同一原始样本。 */
public class RustWireDeviceTest {
    private static void variable(Task task, String id, String uid, PinObject current, PinObject saved) {
        Variable variable = new Variable(current);
        variable.setId(id);
        variable.setUid(uid);
        variable.setSaveValue(saved);
        assertTrue(task.addVariable(variable));
    }

    private static Task sample(PinNode resource) {
        Task task = new Task();
        task.setId("T");
        task.setUid("t");
        task.setFlag(0);
        variable(task, "a", "A", new PinString("中\ud800"), new PinString(""));
        variable(task, "b", "B", new PinDouble(-0.0), new PinDouble(Double.longBitsToDouble(0x7ff8000000000042L)));
        variable(task, "c", "C", resource, resource);
        variable(task, "d", "D", new PinString(), null);
        return task;
    }

    // 对端拒绝错误帧之前不得发布任何句柄，异常后仍能完成下一次合法调用。
    private static void reject(byte[] frame, int expected) {
        long result = RustBridge.compile(frame, new long[3]);
        if (result > 0) RustBridge.close(result);
        assertEquals(expected, result);
    }

    @Test public void sharedContract() throws Exception {
        Bench.require("engine");
        assertTrue(RustCore.capabilities().supports(RustCapabilities.COMPILER | RustCapabilities.SNAPSHOTS));
        long before = RustCore.activeHandles();
        PinNode node = new PinNode();
        Task task = sample(node);
        var owner = TaskSnapshot.captureWithResources(task);
        byte[] payload;
        try (owner) {
            assertEquals(1, owner.snapshot().externalCount());
            assertSame(node, owner.get(0));
            assertThrows(IndexOutOfBoundsException.class, () -> owner.get(1));
            payload = owner.snapshot().payload();
            assertArrayEquals(payload, TaskSnapshot.capture(task).payload());
        }
        owner.close();
        assertThrows(IllegalStateException.class, () -> owner.get(0));
        byte[] frame = RustBuffer.encode(payload);
        var assets = InstrumentationRegistry.getInstrumentation().getContext().getAssets();
        try (var stream = new DataInputStream(assets.open("r16/ttcr-ttd1-v1.bin"))) {
            byte[] expected = new byte[frame.length];
            stream.readFully(expected);
            assertEquals(-1, stream.read());
            assertArrayEquals(expected, frame);
        }
        // 数据层合法、无可执行入口，编译器只应报告能力不支持。
        reject(frame, RustError.UNSUPPORTED);
        for (int n = 0; n < frame.length; n++) reject(Arrays.copyOf(frame, n), RustError.BOUNDS);
        for (int n = 0; n < payload.length; n++) reject(RustBuffer.encode(Arrays.copyOf(payload, n)), RustError.PROTOCOL);
        for (int offset : new int[]{0, 4, 8, 12, 16, 20, frame.length - 36, frame.length - 8}) {
            byte[] changed = frame.clone();
            ByteBuffer.wrap(changed).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, -1);
            reject(changed, offset == 8 || offset == 12 ? RustError.BOUNDS : RustError.PROTOCOL);
        }
        assertEquals(RustError.BOUNDS, RustBridge.compile(frame, new long[2]));
        assertArrayEquals(payload, RustCore.decode(frame));
        assertEquals(before, RustCore.activeHandles());
        Bench.emit(new JSONObject().put("kind", "r16Wire").put("frame", frame.length)
                .put("payload", payload.length).put("resources", 1).put("faults", frame.length + payload.length + 9)
                .put("handlesBefore", before).put("handlesAfter", RustCore.activeHandles()));
    }
}
