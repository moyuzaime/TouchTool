package top.bogey.touch_tool.bean.action;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Build;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;

import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.security.MessageDigest;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.parent.DynamicPinsAction;
import top.bogey.touch_tool.bean.action.parent.DynamicTypePinsAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.variable.GetOrSetVariableAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.TaskRunnable;

/** R16 只创建临时动作和存档副本。禁止执行动作或导出 ID、用户输入与针脚值。 */
public class ActionContractsDeviceTest {
    // 每个枚举必须单独回传。收齐并核对结束行、JUnit 状态后才允许冻结。
    @Test
    public void exportContracts() throws Exception {
        Assume.assumeTrue("contracts".equals(Bench.args.getString("suite")));
        var test = InstrumentationRegistry.getInstrumentation().getContext();
        Bench.emit(new JSONObject().put("kind", "contracts").put("schema", 1)
                .put("model", Build.MODEL).put("sdk", Build.VERSION.SDK_INT)
                .put("package", Bench.app.getPackageName())
                .put("apk", digest(Bench.app.getApplicationInfo().sourceDir))
                .put("testApk", digest(test.getApplicationInfo().sourceDir)));
        Map<ActionType, JSONArray> groups = new EnumMap<>(ActionType.class);
        for (ActionType type : ActionType.values()) groups.put(type, new JSONArray());
        for (ActionMap.ActionGroupType group : ActionMap.ActionGroupType.values()) {
            for (ActionType type : ActionMap.getTypes(group)) groups.get(type).put(group.name());
        }
        for (ActionType type : ActionType.values()) {
            ActionInfo info = ActionInfo.getActionInfo(type);
            if (type == ActionType.INNER_START) assertNull(info);
            else {
                assertNotNull(type.name(), info);
                assertEquals(type, info.getType());
            }
            Action action = create(type, info);
            assertNotNull(type.name(), action);
            assertEquals(type, action.getType());
            if (info != null) assertEquals(info.getClazz(), action.getClass());
            JSONObject row = describe(action).put("kind", "action").put("groups", groups.get(type));
            if (info != null) {
                row.put("card", info.getCardClass().getSimpleName());
                verifyCopy(action, action.copy());
            }
            Bench.emit(row);
        }
        Bench.emit(new JSONObject().put("kind", "contractsEnd").put("count", groups.size()));
    }

    // 三个变量入口使用局部数值样例，分支入口只接受父动作的出口。
    private static Action create(ActionType type, ActionInfo info) {
        return switch (type) {
            case INNER_START -> new InnerStartAction(new Pin(new PinExecute(), true));
            case GET_VARIABLE -> new GetVariableAction(new Variable(new PinDouble()));
            case SET_VARIABLE -> new SetVariableAction(new Variable(new PinDouble()));
            case GET_OR_SET_VARIABLE -> new GetOrSetVariableAction(new Variable(new PinDouble()));
            default -> info.newInstance();
        };
    }

    // 顶层身份必须原位恢复。PinAdd 内部的模板对象允许按集合类型重建。
    private static void verifyCopy(Action original, Action copy) {
        String key = original.getType().name();
        assertNotNull(key, copy);
        assertEquals(key, original.getClass(), copy.getClass());
        assertEquals(key, original.getType(), copy.getType());
        assertEquals(key, original.getId(), copy.getId());
        assertEquals(key, original.getUid(), copy.getUid());
        assertEquals(key, original.getPins().size(), copy.getPins().size());
        for (int i = 0; i < original.getPins().size(); i++) {
            String at = key + "[" + i + "]";
            Pin a = original.getPins().get(i);
            Pin b = copy.getPins().get(i);
            assertTrue(at + " id", a.getId().equals(b.getId()));
            assertTrue(at + " uid", a.getUid().equals(b.getUid()));
            assertTrue(at + " owner", copy.getId().equals(b.getOwnerId()));
            assertEquals(at, a.isOut(), b.isOut());
            assertEquals(at, a.isDynamic(), b.isDynamic());
            assertEquals(at, a.getValue().getType(), b.getValue().getType());
            assertEquals(at, a.getValue().getSubType(), b.getValue().getSubType());
        }
    }

    // 字段名只作为源码定位，存档按真实顺序及 UID 恢复。局部动态针脚可能没有字段。
    private static JSONObject describe(Action action) throws Exception {
        Class<?> cls = action.getClass();
        JSONObject result = new JSONObject().put("type", action.getType().name())
                .put("implementation", cls.getSimpleName());
        for (String name : List.of("execute", "calculate", "resetReturnValue")) {
            result.put(name, cls.getMethod(name, TaskRunnable.class, Pin.class).getDeclaringClass().getSimpleName());
        }
        Map<Pin, String> fields = new IdentityHashMap<>();
        for (Class<?> level = cls; level != Action.class; level = level.getSuperclass()) {
            for (Field f : level.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !Pin.class.isAssignableFrom(f.getType())) continue;
                f.setAccessible(true);
                Pin pin = (Pin) f.get(action);
                if (pin != null) fields.put(pin, f.getName());
            }
        }
        JSONArray pins = new JSONArray();
        for (Pin pin : action.getPins()) pins.put(port(pin).put("field", fields.get(pin)));
        result.put("pins", pins);
        if (action instanceof DynamicPinsAction d) result.put("dynamic", indices(action, d.getDynamicPins()));
        if (action instanceof DynamicTypePinsAction d) {
            result.put("types", indices(action, d.getDynamicTypePins()));
            result.put("keys", indices(action, d.getDynamicKeyTypePins()));
            result.put("values", indices(action, d.getDynamicValueTypePins()));
        }
        return result;
    }

    // 记录可添加的整组模板。隐藏和能否连线与运行期取值单独标识。
    private static JSONObject port(Pin pin) throws Exception {
        PinBase value = pin.getValue();
        PinInfo info = PinInfo.getPinInfo(value);
        assertNotNull(value.getClass().getName(), info);
        assertEquals(info.getClazz(), value.getClass());
        JSONObject result = new JSONObject().put("type", value.getType().name())
                .put("sub", value.getSubType().name()).put("out", pin.isOut())
                .put("removable", pin.isDynamic()).put("hidden", pin.isHide()).put("link", pin.linkAble());
        if (value instanceof PinAdd add) {
            JSONArray templates = new JSONArray();
            for (Pin template : add.getPins()) templates.put(port(template));
            result.put("add", templates);
        }
        return result;
    }

    // 动态求值和类型联动的参与者可能包含不可删除的首针脚。
    private static JSONArray indices(Action action, List<Pin> members) {
        JSONArray indices = new JSONArray();
        for (Pin member : members) {
            int index = action.getPins().indexOf(member);
            assertTrue(action.getType().name(), index >= 0 && action.getPins().get(index) == member);
            indices.put(index);
        }
        return indices;
    }

    // 使用实际安装的主包与测试包摘要防止混用旧结果。
    private static String digest(String path) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(path)) {
            byte[] bytes = new byte[65536];
            int count;
            while ((count = input.read(bytes)) != -1) sha.update(bytes, 0, count);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sha.digest()) hex.append(Integer.toHexString(0x100 | (b & 255)).substring(1));
        return hex.toString();
    }
}
