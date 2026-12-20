package top.bogey.touch_tool.bean.action.string;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.CollectionOutput;
import top.bogey.touch_tool.bean.action.parent.CalculateAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinFileContentString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

public class ParseJsonAction extends CalculateAction implements SyncAction {
    private final transient Pin jsonPin = new Pin(new PinFileContentString(), R.string.pin_string);
    private final transient Pin resultPin = new Pin(new PinMap(), R.string.pin_boolean_result, true);

    public ParseJsonAction() {
        super(ActionType.PARSE_JSON);
        addPins(jsonPin, resultPin);
    }

    public ParseJsonAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPin(jsonPin);
        reAddPin(resultPin, true);
    }

    // 只用 Gson 默认 Object 适配器，沿用 Double、空值及重复键规则。首次实际解析时再建解析器。
    private static final class Parser {
        static final Gson GSON = new Gson();
        static final Type MAP = TypeToken.getParameterized(Map.class, String.class, Object.class).getType();
        static final Type LIST = TypeToken.getParameterized(List.class, Object.class).getType();
    }

    // 每张运行卡最多保留上一次成功解析的小文本。只保存私有解析树，不保存运行实例或可写针脚。
    public static volatile boolean REUSE_JSON_TREE = false;
    static final int CACHE_CHARS = 4096;
    private record Parsed(String runId, String source, Object tree) { }
    private transient volatile Parsed cached;

    @Override
    public void resetReturnValue(TaskRunnable runnable, Pin pin) {
        // 上一次交出的集合可能已写入变量。保留结果类型，不清空调用者手里的值。
        CollectionOutput.detach(resultPin);
        super.resetReturnValue(runnable, pin);
    }

    // 只在实际调用解析器时进入，测试可独立统计解析次数。
    Object decode(String text) {
        return Parser.GSON.fromJson(text, text.startsWith("{") ? Parser.MAP : Parser.LIST);
    }

    // 多字段读取仍分别求上游值并重建完整输出。分支与连续运行按运行编号隔离。
    private PinBase convert(TaskRunnable runnable, String text) {
        String id = REUSE_JSON_TREE && runnable != null && text.length() <= CACHE_CHARS ? runnable.getRunId() : null;
        Parsed previous = cached;
        if (previous != null) {
            if (id != null && previous.runId == id && previous.source.equals(text))
                return PinBase.parseValue(previous.tree);
            cached = null;
        }
        Object tree = decode(text);
        PinBase result = PinBase.parseValue(tree);
        if (id != null) cached = new Parsed(id, text, tree);
        return result;
    }

    @Override
    public void calculate(TaskRunnable runnable, Pin pin) {
        PinObject json = getPinValue(runnable, jsonPin);
        String text = json.toString();
        // 动态输出只解析对象且异常向外传播。已确定类型的输出还可解析数组并容忍格式错误。
        if (resultPin.getValue().isDynamic()) {
            if (text.startsWith("{") && resultPin.getValue() instanceof PinMap) {
                resultPin.setValue(convert(runnable, text));
            } else {
                cached = null;
            }
        } else {
            try {
                if (text.startsWith("{") || text.startsWith("[")) resultPin.setValue(convert(runnable, text));
                else cached = null;
            } catch (Exception ignored) {
                cached = null;
            }
        }
    }

    @Override
    public void sync(Task context) {
        cached = null;
        resultPin.setValue(new PinMap());
        if (jsonPin.isLinked()) return;
        PinFileContentString pinValue = jsonPin.getValue(PinFileContentString.class);
        String json = pinValue.getValue();
        try {
            if (json.startsWith("{") || json.startsWith("[")) resultPin.setValue(context, convert(null, json));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onValueUpdated(Task task, Pin origin, PinBase value) {
        super.onValueUpdated(task, origin, value);
        sync(task);
    }
}
