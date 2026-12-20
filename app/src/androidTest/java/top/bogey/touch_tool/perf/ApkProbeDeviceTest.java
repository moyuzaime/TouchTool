package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;

import com.google.gson.JsonObject;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.nativecore.RustBuffer;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.script.api.ScriptApi;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.script.ScriptEngineHost;

/** 隔离包最小运行核验。仅用内存样本，脚本 API 为只读试运行模式。 */
public final class ApkProbeDeviceTest {
    @Before public void sandboxOnly() {
        Bench.require("apkProbe");
    }

    // 按实际注册组合逐一取卡片、槽位和值控件构造器，同时解析文案及图标资源。
    @Test public void reflectionAndResources() throws Exception {
        int actions = 0, pins = 0, widgets = 0;
        for (ActionType type : ActionType.values()) {
            if (type == ActionType.INNER_START) continue;
            var info = ActionInfo.getActionInfo(type);
            assertNotNull(type.name(), info);
            info.getClazz().getConstructor(JsonObject.class);
            info.getCardClass().getConstructor(Context.class, Task.class, Action.class);
            assertNotNull(info.getTitle());
            assertNotNull(info.getDescription());
            assertNotNull(info.getHelp());
            if (info.getIcon() != 0) Bench.app.getResources().getResourceName(info.getIcon());
            actions++;
        }
        for (var field : PinInfo.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != PinInfo.class) continue;
            field.setAccessible(true);
            PinInfo info = (PinInfo) field.get(null);
            assertNotNull(field.getName(), info);
            info.getClazz().getConstructor(JsonObject.class);
            info.getSlot().getConstructor(Context.class, Pin.class);
            assertNotNull(info.getTitle());
            if (info.getWidget() != null) {
                info.getWidget().getConstructor(Context.class, ActionCard.class, PinView.class, info.getClazz(), boolean.class);
                widgets++;
            }
            pins++;
        }
        assertEquals(242, actions);
        assertEquals(42, pins);
        assertEquals(36, widgets);
        Bench.emit(new JSONObject().put("kind", "apkReflection").put("actions", actions)
                .put("pins", pins).put("widgets", widgets));
    }

    // 验证白名单内的实际 ScriptApi，不执行网络、系统或任务操作。
    @Test public void scriptSurface() throws Exception {
        List<String> logs = new ArrayList<>();
        var api = ScriptApi.preview(10000, logs::add);
        var expected = Set.of("preview", "sleep", "log", "getVariable", "setVariable",
                "runTask", "httpGet", "httpPost", "queryNodesByText", "queryNodesById");
        var names = new HashSet<String>();
        int generated = 0;
        for (var method : ScriptApi.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers())) continue;
            if (!method.isSynthetic()) {
                assertTrue(names.add(method.getName()));
                continue;
            }
            // 仅检查属性是否存在，不调用编译器生成的桥接方法。
            var result = ScriptEngineHost.executeFunction("return typeof api[String(name)];",
                    Map.of("api", api, "name", method.getName()), 3000, null);
            assertTrue(result.success());
            assertEquals("脚本暴露额外编译器入口", "undefined", result.value);
            generated++;
        }
        assertEquals(expected, names);
        var preview = ScriptEngineHost.executeFunction(
                "api.log('probe'); const x = [1,2,3].map(n => n*2);"
                        + "return [x.join(','),api.setVariable('', ''),api.runTask(''),api.httpPost('', '')===null].join('|');",
                Map.of("api", api), 3000, null);
        assertTrue(preview.success());
        assertEquals("2,4,6|false|false|true", preview.value);
        assertEquals(4, logs.size());
        assertEquals("probe", logs.get(0));
        var scope = ScriptEngineHost.executeFunction(
                "return [typeof Packages,typeof java,typeof getClass,typeof JavaAdapter,typeof JavaImporter].join(',');",
                Map.of("api", api), 3000, null);
        assertEquals("undefined,undefined,undefined,undefined,undefined", scope.value);
        var stopped = ScriptEngineHost.execute("for (let i=0;i<100000;i++) {}", Map.of(), 3000, () -> true);
        assertFalse(stopped.success());
        assertEquals("脚本执行被停止", stopped.error);
        Bench.emit(new JSONObject().put("kind", "apkSandbox").put("exposed", names.size())
                .put("hiddenGenerated", generated).put("logs", logs.size()));
    }

    // 真实调用两套本地库，检查 Rust 句柄归还与 C++ 构造返回对象的字段。
    @Test public void nativeRoundTrip() throws Exception {
        assertTrue(RustCore.isAvailable());
        long handles = RustCore.activeHandles();
        try (var handle = RustCore.open(123)) {
            assertEquals(123, handle.seed());
            assertEquals(handles + 1, RustCore.activeHandles());
        }
        assertEquals(handles, RustCore.activeHandles());
        byte[] fixture = {0, 42, -1, 0};
        assertArrayEquals(fixture, RustCore.decode(RustBuffer.encode(fixture)));
        System.loadLibrary("native");
        Bitmap frame = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        try {
            frame.eraseColor(Color.RED);
            var matches = DisplayUtil.nativeMatchColor(frame, new int[]{255, 0, 0}, 90);
            assertEquals(1, matches.size());
            assertEquals(new Rect(0, 0, 32, 32), matches.get(0).area);
            assertTrue(DisplayUtil.nativeMatchColor(frame, new int[]{0, 255, 0}, 90).isEmpty());
        } finally {
            frame.recycle();
        }
        Bench.emit(new JSONObject().put("kind", "apkNative").put("rust", RustCore.capabilities().version())
                .put("handles", RustCore.activeHandles()).put("color", true));
    }
}
