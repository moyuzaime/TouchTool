package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;

import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.UUID;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.GsonUtil;

/** 只在隔离包中核对标量快速编码、值替换、子节点和错误回补。 */
public final class DetailScalarDeviceTest {
    @Before public void requireSandbox() {
        Bench.require("r22");
    }

    private static final class Store extends LogSave implements AutoCloseable {
        int reject, writes;

        Store() {
            super("scalar-" + UUID.randomUUID(), Bench.app.getCacheDir() + "/" + AppUtil.LOG_DIR_NAME);
        }

        @Override boolean writeRecord(String key, String body) {
            writes++;
            if (reject <= 0) return super.writeRecord(key, body);
            reject--;
            return false;
        }

        @Override public void close() {
            clearLog();
            assertTrue(recycle());
        }
    }

    // 逐字核对既有快速 JSON，同时验证与默认序列化的结构相同。
    @Test public void originalJsonAndRawOrder() {
        var task = new Task();
        var action = new DelayAction();
        task.addAction(action);
        action.setDescription("中文\\\n\t\u0000\u2028😀");
        for (PinObject value : new PinObject[]{new PinValueArea(17, -2), new PinInteger(Integer.MIN_VALUE)}) {
            action.getDelay().setValue(value);
            var info = new LogInfo(new ActionLog(7, task, action, true), true);
            info.setUid("7");
            var scalar = DetailCodec.scalar(info);
            assertNotNull(scalar);
            assertTrue(DetailCodec.matches(info, scalar));
            String encoded = DetailCodec.record(info, null, scalar);
            assertEquals(DetailCodec.record(info, DetailCodec.freeze(info)), encoded);
            assertEquals(JsonParser.parseString(GsonUtil.toJson(info)), JsonParser.parseString(encoded));
            if (value instanceof PinValueArea area) {
                assertEquals(17, area.rawMin());
                assertEquals(-2, area.rawMax());
                area.sync(new PinValueArea(-2, 17));
            } else ((PinInteger) value).setValue(Integer.MAX_VALUE);
            assertFalse(DetailCodec.matches(info, scalar));
            assertEquals(encoded, DetailCodec.record(info, null, scalar));
        }
        // 旧式整数针脚同步小数可能只改盒装值。整数部分相等也必须退出标量路径。
        var integer = new PinInteger(7);
        action.getDelay().setValue(integer);
        var mixed = new LogInfo(new ActionLog(8, task, action, true), true);
        mixed.setUid("8");
        var scalar = DetailCodec.scalar(mixed);
        assertNotNull(scalar);
        integer.sync(new PinDouble(7.5));
        assertFalse(DetailCodec.matches(mixed, scalar));
        assertNull(DetailCodec.scalar(mixed));
        String body = DetailCodec.record(mixed, DetailCodec.freeze(mixed));
        assertTrue(body.contains("7.5"));
        assertEquals(JsonParser.parseString(GsonUtil.toJson(mixed)), JsonParser.parseString(body));
    }

    // 同值换对象可跳写，原对象内变更、换键、换类型及增加针脚必须完整写回。
    @Test public void scalarAndShapeChangesPersist() {
        var task = new Task();
        try (var store = new Store()) {
            for (int i = 0; i < 5; i++) {
                var action = new DelayAction();
                task.addAction(action);
                var pin = action.getDelay();
                var area = new PinValueArea(1, 2);
                pin.setValue(area);
                var row = new ActionLog(i, task, action, true);
                var info = new LogInfo(row, true);
                assertTrue(store.append(info, null, true));
                assertNotNull(info.enteredScalar());
                switch (i) {
                    case 0 -> pin.setValue(new PinValueArea(1, 2));
                    case 1 -> area.sync(new PinValueArea(2, 1));
                    case 2 -> pin.setId(UUID.randomUUID().toString());
                    case 3 -> pin.setValue(new PinInteger(1));
                    case 4 -> action.addPin(new Pin(new PinInteger(-1), 0));
                }
                row.finishValues(task, action);
                assertTrue(store.finish(info));
                assertNull(info.enteredScalar());
                assertEquals(1, store.detailStats()[8]);
                assertEquals(2 * i + 1, store.writes);
                assertEquals(JsonParser.parseString(GsonUtil.toJson(info)),
                        JsonParser.parseString(GsonUtil.toJson(store.getLog(info.getUid()))));
            }
            assertEquals(5, store.getLogCount());
            assertTrue(store.livePath().isEmpty());
            assertEquals(0, store.detailStats()[7]);
        }
    }

    // 值相同也必须补写失败正文及最终子列表。
    @Test public void unchangedParentStillRecoversAndPublishesChildren() {
        var task = new Task();
        var action = new DelayAction();
        task.addAction(action);
        try (var store = new Store()) {
            for (boolean reject : new boolean[]{false, true}) {
                store.clearLog();
                store.reject = reject ? 2 : 0;
                var root = new LogInfo(new ActionLog(1, task, action, true), true);
                assertTrue(store.append(root, null, true));
                var child = new LogInfo(new NormalLog("child"), true);
                if (!reject) assertTrue(store.append(child, root, false));
                assertEquals(reject ? 0 : 1, store.getLogCount());
                assertTrue(store.finish(root));
                assertEquals(1, store.getLogCount());
                assertEquals(reject ? List.of() : List.of(child.getUid()), store.getLog("1").childrenFrom(0));
                assertEquals(0, store.detailStats()[8]);
                assertEquals(reject ? 1 : 0, store.detailStats()[7]);
                assertEquals(0, store.detailStats()[0]);
                assertTrue(store.livePath().isEmpty());
            }
        }
    }
}
