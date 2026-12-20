package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.Random;

import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.utils.GsonUtil;

/** 直接构造持久化动作信息，验证标量快速编码与原有 JSON 形状，不访问 Android 服务。 */
public final class DetailCodecTest {
    private static ActionLog action(String text) {
        JsonObject data = new JsonObject();
        data.addProperty("type", "ACTION");
        data.addProperty("log", text);
        data.addProperty("index", Integer.MIN_VALUE);
        data.addProperty("topTaskId", "top");
        data.addProperty("taskId", "task");
        data.addProperty("actionId", "action");
        return new ActionLog(data);
    }

    // 固定种子覆盖两种原始数值、可转义字符串、控制符及未配对的 UTF-16 代理项。
    @Test public void randomScalarAndIdentity() {
        Random random = new Random(0x2211);
        for (int i = 0; i < 256; i++) {
            String key = "key" + (char) i;
            ActionLog log = action("中文😀\udc00\n\\\"" + (char) random.nextInt(65536));
            int a = random.nextInt(), b = random.nextInt();
            log.getValues().put(key, i % 2 == 0 ? new PinInteger(a) : new PinValueArea(a, b));
            var row = new LogInfo(log, true);
            row.setUid(Integer.toString(i));
            var scalar = DetailCodec.scalar(row);
            assertNotNull(scalar);
            assertTrue(DetailCodec.matches(row, scalar));
            String snapshot = DetailCodec.record(row, null, scalar);
            assertEquals(DetailCodec.record(row, DetailCodec.freeze(row)), snapshot);
            assertEquals(JsonParser.parseString(GsonUtil.toJson(row)), JsonParser.parseString(snapshot));
            log.getValues().put(key, i % 2 == 0 ? new PinInteger(a ^ 1) : new PinValueArea(a, b ^ 1));
            assertFalse(DetailCodec.matches(row, scalar));
            assertEquals(snapshot, DetailCodec.record(row, null, scalar));
            log.getValues().put(key, i % 2 == 0 ? new PinInteger(a) : new PinValueArea(a, b));
            assertTrue(DetailCodec.matches(row, scalar));
            log.getValues().put("other", log.getValues().remove(key));
            assertFalse(DetailCodec.matches(row, scalar));
        }
    }

    // 子类、异构装箱、额外针脚或大型说明均应保留完整序列化。
    @Test public void strictFallback() {
        var log = action("ok");
        var row = new LogInfo(log, true);
        PinInteger number = new PinInteger(2);
        log.getValues().put("x", number);
        var scalar = DetailCodec.scalar(row);
        assertNotNull(scalar);
        number.sync(new PinDouble(2.75));
        assertNull(DetailCodec.scalar(row));
        assertFalse(DetailCodec.matches(row, scalar));
        assertEquals(JsonParser.parseString(GsonUtil.toJson(log)), JsonParser.parseString(DetailCodec.freeze(row)));
        assertTrue(DetailCodec.freeze(row).contains("2.75"));
        log.getValues().put("x", new PinInteger(2) {});
        assertNull(DetailCodec.scalar(row));
        assertFalse(DetailCodec.matches(row, scalar));
        log.getValues().put("x", new PinInteger(2));
        log.getValues().put("y", new PinInteger(2));
        assertNull(DetailCodec.scalar(row));
        var large = action("大".repeat(300));
        large.getValues().put("x", new PinInteger(1));
        assertNull(DetailCodec.scalar(new LogInfo(large, true)));
    }
}
