package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.TaskFramesDeviceTest;

public class TaskSnapshotDeviceTest {
    // 遍历注册组合，避免将带附加选项的派生类型当作普通文本或数字。
    @Test public void registeredPins() {
        Set<PinInfo> all = new HashSet<>();
        for (PinType type : PinType.values()) for (PinSubType sub : PinSubType.values()) {
            PinInfo info = PinInfo.getPinInfo(type, sub);
            if (info == null || !all.add(info)) continue;
            PinBase value = info.getClazz() == PinAdd.class ? new PinAdd(new Pin(new PinString()))
                    : info.getClazz() == PinMultiSelect.class ? new PinMultiSelect(new PinString()) : info.newInstance();
            assertNotNull(info.getClazz().getName(), value);
            assertEquals(info.getType(), value.getType());
            // APP 的注册项按 NORMAL 查控件，无参构造器默认允许选择 Activity。
            PinSubType expected = info.getType() == PinType.APP ? PinSubType.SINGLE_APP_WITH_ACTIVITY : info.getSubType();
            assertEquals(expected, value.getSubType());
            PinStorage storage = PinStorage.classify(value);
            switch (info.getType()) {
                case NUMBER -> {
                    if (info.getSubType() == PinSubType.INTEGER) assertEquals(PinStorage.I32, storage);
                    else if (info.getSubType() == PinSubType.FLOAT) assertEquals(PinStorage.F32, storage);
                    else if (info.getSubType() == PinSubType.LONG) assertEquals(PinStorage.I64, storage);
                    else if (info.getSubType() == PinSubType.DOUBLE) assertEquals(PinStorage.F64, storage);
                    else assertEquals(PinStorage.JAVA, storage);
                }
                case EXECUTE -> assertEquals(sub == PinSubType.NORMAL ? PinStorage.EXECUTE : PinStorage.JAVA, storage);
                case BOOLEAN -> assertEquals(PinStorage.BOOL, storage);
                case VALUE_AREA -> assertEquals(PinStorage.RANGE, storage);
                case STRING -> assertEquals(info.getSubType() == PinSubType.NORMAL ? PinStorage.NULL : PinStorage.JAVA, storage);
                default -> assertEquals(PinStorage.JAVA, storage);
            }
        }
        assertEquals(42, all.size());
        assertEquals(PinStorage.TEXT, PinStorage.classify(new PinString("")));
    }

    // 校验每一个反向 ID，包括前向连线和断开的终点。
    @Test public void largeTaskAndVersions() throws Exception {
        Task task = Bench.chain(9999, false);
        TaskSnapshot snapshot = TaskSnapshot.capture(task);
        assertEquals(10000, snapshot.actionCount());
        int count = 0;
        for (int i = 0; i < task.getActions().size(); i++) {
            Action action = task.getActions().get(i);
            assertEquals(action.getId(), snapshot.actionId(i));
            for (Pin pin : action.getPins()) assertEquals(pin.getId(), snapshot.pinId(count++));
        }
        assertEquals(count, snapshot.pinCount());
        assertEquals(0, snapshot.missingLinks());
        assertTrue(snapshot.size() < 16 * 1024 * 1024);
        TaskSnapshot.Program frozen = snapshot.program();
        byte[] data = snapshot.payload();
        data[0] = 0;
        assertEquals('T', snapshot.payload()[0]);
        assertEquals(snapshot.size(), frozen.size());
        assertTrue(snapshot.program().same(frozen));
        assertThrows(IndexOutOfBoundsException.class, () -> snapshot.pinId(-1));
    }

    @Test public void changesAndDanglingLinks() throws Exception {
        Task task = Bench.chain(3, false);
        DelayAction a = (DelayAction) task.getActions().get(1);
        TaskSnapshot before = TaskSnapshot.capture(task);
        a.setDescription("纯显示备注");
        a.setPos(123, -456);
        a.setExpandType(Action.ExpandType.NONE);
        assertTrue(before.sameProgram(TaskSnapshot.capture(task)));
        PinValueArea reversed = new PinValueArea(4, -3);
        a.getDelay().setValue(reversed);
        TaskSnapshot after = TaskSnapshot.capture(task);
        assertEquals((-3L << 32) | 4, reversed.packedEndpoints());
        assertTrue(before.sameStructure(after));
        assertFalse(before.sameProgram(after));
        assertFalse(before.program().same(after.program()));
        a.getOutPin().getLinks().put("invalid", a.getId());
        TaskSnapshot dangling = TaskSnapshot.capture(task);
        assertEquals(1, dangling.missingLinks());
        assertTrue(after.sameProgram(dangling));
        assertTrue(after.program().same(dangling.program()));
        a.getOutPin().clearLinks(task);
        assertFalse(after.sameStructure(TaskSnapshot.capture(task)));
        Task child = new Task();
        task.addTask(child);
        TaskSnapshot nested = TaskSnapshot.capture(task);
        child.addVariable(new Variable(new PinDouble(1)));
        assertFalse(nested.sameStructure(TaskSnapshot.capture(task)));
    }

    // 同一编码器跨多种图形和参数使用，旧版本仍保有独立的完整 TTD1 载荷。
    @Test public void frameSnapshotExactAndBounded() throws Exception {
        Task task = Bench.chain(2, false);
        var options = java.util.EnumSet.allOf(EngineOptions.Feature.class);
        EngineOptions.configure(options);
        try {
            var encoder = EngineOptions.mode().frameEncoder();
            var original = TaskSnapshot.capture(task).program();
            var frozen = encoder.capture(task);
            assertTrue(original.same(frozen));
            assertTrue(encoder.idleCapacity() > 0);
            assertTrue(encoder.idleCapacity() <= 16 * 1024);
            task.addVariable(new Variable(new PinString("中🙂\ud800")));
            Variable number = new Variable(new PinDouble(-0.0));
            task.addVariable(number);
            number.setValue(new PinDouble(Double.longBitsToDouble(0x7ff8000000000042L)));
            task.addVariable(new Variable(new PinNode()));
            assertTrue(TaskSnapshot.capture(task).program().same(encoder.capture(task)));
            assertFalse(frozen.same(encoder.capture(task)));
            assertTrue(original.same(frozen));
            DelayAction a = (DelayAction) task.getActions().get(1);
            a.getOutPin().getLinks().put("invalid", a.getId());
            assertThrows(EngineSession.Rejected.class, () -> encoder.capture(task));
            assertEquals(0, encoder.idleCapacity());
            a.getOutPin().getLinks().remove("invalid");
            assertTrue(TaskSnapshot.capture(task).program().same(encoder.capture(task)));
            Task huge = new Task();
            huge.addVariable(new Variable(new PinString(new String(new char[10000]))));
            assertTrue(TaskSnapshot.capture(huge).program().same(encoder.capture(huge)));
            assertEquals(0, encoder.idleCapacity());
            Task child = new Task();
            task.addTask(child);
            assertTrue(TaskSnapshot.capture(task).program().same(encoder.capture(task)));
            assertEquals(0, encoder.idleCapacity());
            assertTrue(TaskSnapshot.capture(child).program().same(encoder.capture(child)));
            assertTrue(encoder.idleCapacity() > 0);
            EngineOptions.trim();
            assertEquals(0, encoder.idleCapacity());
            encoder.capture(child);
            EngineOptions.configure(false);
            assertEquals(0, encoder.idleCapacity());
            assertTrue(original.same(frozen));
        } finally {
            EngineOptions.configure(false);
        }
    }

    // 并发启动不共享可写表，内存清理不影响已经生成的载荷。
    @Test public void frameSnapshotConcurrent() throws Exception {
        var encoder = new TaskSnapshot.FrameEncoder();
        var pool = Executors.newFixedThreadPool(2);
        try {
            Task first = Bench.chain(1, false), second = Bench.chain(5, false);
            var left = TaskSnapshot.capture(first).program();
            var right = TaskSnapshot.capture(second).program();
            var a = pool.submit(() -> {
                for (int i = 0; i < 100; i++) assertTrue(left.same(encoder.capture(first)));
            });
            var b = pool.submit(() -> {
                for (int i = 0; i < 100; i++) {
                    if (i % 5 == 0) encoder.clear();
                    assertTrue(right.same(encoder.capture(second)));
                }
            });
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    // 分离快照开销，沿用旧实现作为基线。两组均逐次核对完整载荷。
    @Test public void frameSnapshotCost() throws Exception {
        Bench.require("engine");
        Task task = TaskFramesDeviceTest.frameProbe();
        var expected = TaskSnapshot.capture(task).program();
        var encoder = new TaskSnapshot.FrameEncoder();
        for (int i = 0; i < 25; i++) {
            assertTrue(expected.same(TaskSnapshot.capture(task).program()));
            assertTrue(expected.same(encoder.capture(task)));
        }
        boolean[] order = {false, true, true, false};
        for (int block = 0; block < order.length; block++) {
            boolean reuse = order[block];
            long[] times = new long[100];
            long allocation = Bench.art("bytes-allocated");
            for (int i = 0; i < times.length; i++) {
                long begin = System.nanoTime();
                var result = reuse ? encoder.capture(task) : TaskSnapshot.capture(task).program();
                assertTrue(expected.same(result));
                times[i] = System.nanoTime() - begin;
            }
            long end = Bench.art("bytes-allocated");
            Bench.emit(new JSONObject().put("kind", "frameSnapshot").put("block", block)
                    .put("order", block < 2 ? "off-on" : "on-off").put("reuse", reuse)
                    .put("runNs", new JSONArray(times)).put("payload", expected.size())
                    .put("scratchBytes", reuse ? encoder.idleCapacity() : 0)
                    .put("alloc", allocation < 0 || end < 0 ? -1 : end - allocation));
        }
    }

    // 输出参数位模式与 Java 完全一致，含代理项、负零和 NaN。
    @Test public void rawValues() {
        Task task = new Task();
        Variable text = new Variable(new PinString("中🙂\ud800"));
        Variable number = new Variable(new PinDouble(-0.0));
        task.addVariable(text);
        task.addVariable(number);
        long bits = 0x7ff8000000000042L;
        number.setValue(new PinDouble(Double.longBitsToDouble(bits)));
        byte[] data = TaskSnapshot.capture(task).payload();
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        b.position(data.length - 40);
        for (int i = 0; i < 2; i++) {
            assertEquals(4, b.getInt());
            for (char c : "中🙂\ud800".toCharArray()) assertEquals(c, b.getChar());
        }
        assertEquals(bits, b.getLong());
        assertEquals(Double.doubleToRawLongBits(-0.0), b.getLong());
    }

    // 比对变量默认值和已保存值的所有原生标量字节，不走 JSON 归一化。
    @Test public void primitiveDefaultsAndLimits() {
        Task task = new Task();
        int nanBits = 0x7fc00051;
        pair(task, new PinBoolean(), new PinBoolean(true));
        pair(task, new PinInteger(Integer.MIN_VALUE), new PinInteger(Integer.MAX_VALUE));
        pair(task, new PinLong(Long.MIN_VALUE), new PinLong(Long.MAX_VALUE));
        pair(task, new PinFloat(-0.0f), new PinFloat(Float.intBitsToFloat(nanBits)));
        pair(task, new PinDouble(Double.NEGATIVE_INFINITY), new PinDouble(Double.POSITIVE_INFINITY));
        pair(task, new PinValueArea(), new PinValueArea(Integer.MAX_VALUE, Integer.MIN_VALUE));
        pair(task, new PinString(), new PinString(""));
        ByteBuffer expected = ByteBuffer.allocate(76).order(ByteOrder.LITTLE_ENDIAN);
        expected.putInt(0).putInt(1).putInt(Integer.MIN_VALUE).putInt(Integer.MAX_VALUE);
        expected.putLong(Long.MIN_VALUE).putLong(Long.MAX_VALUE);
        expected.putFloat(-0.0f).putInt(nanBits).putDouble(Double.NEGATIVE_INFINITY).putDouble(Double.POSITIVE_INFINITY);
        expected.putLong(0).putInt(Integer.MAX_VALUE).putInt(Integer.MIN_VALUE).putInt(0);
        byte[] bytes = TaskSnapshot.capture(task).payload();
        assertArrayEquals(expected.array(), java.util.Arrays.copyOfRange(bytes, bytes.length - expected.position(), bytes.length));
    }

    // 用同类型的有限默认对象初始化，随后给快照设置需要逐位检验的真实边界。
    private static void pair(Task task, PinObject current, PinObject saved) {
        Variable v = new Variable(current instanceof PinDouble ? new PinDouble(0.0) : current);
        v.setValue(current);
        v.setSaveValue(saved);
        task.addVariable(v);
    }

    // 实际图片与节点针脚只登记引用，反复关闭不接管或提前回收外部位图。
    @Test public void imageAndNodeLifetime() {
        Bitmap bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        try {
            PinImage image = new PinImage();
            image.setImage(bitmap);
            PinNode node = new PinNode();
            Task task = new Task();
            task.addVariable(new Variable(image));
            task.addVariable(new Variable(node));
            for (int i = 0; i < 100; i++) {
                var owner = TaskSnapshot.captureWithResources(task);
                assertSame(image, owner.get(0));
                assertSame(node, owner.get(2));
                assertSame(bitmap, ((PinImage) owner.get(0)).getImage());
                owner.close();
                assertThrows(IllegalStateException.class, () -> owner.get(0));
                assertThrows(IllegalStateException.class, () -> owner.get(2));
                assertFalse(bitmap.isRecycled());
            }
        } finally {
            bitmap.recycle();
        }
    }

    @Test public void resourceOwner() {
        Task task = new Task();
        PinList shared = new PinList();
        task.addVariable(new Variable(shared));
        task.addVariable(new Variable(shared));
        for (int i = 0; i < 100; i++) {
            TaskSnapshot.ResourceOwner owner = TaskSnapshot.captureWithResources(task);
            assertSame(shared, owner.get(0));
            assertEquals(3, owner.snapshot().externalCount());
            owner.close();
            owner.close();
            assertThrows(IllegalStateException.class, () -> owner.get(0));
        }
    }
}
