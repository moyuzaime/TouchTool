package top.bogey.touch_tool.bean.task.condition;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.utils.GsonUtil;

/**
 * 任务级前置约束的单条条件：轻量谓词 + 与上一条结果的组合方式。
 * 参数统一用字符串列表存储，由评估器按类型解析；逻辑编码用稳定字符串（eq/ne/gt/lt/contains），界面层再做文案映射。
 */
public class TaskCondition {

    public enum ConditionType {
        TIME_RANGE, WEEK_DAY, BATTERY_RANGE, FOREGROUND_APP, WIFI_STATE, SCREEN_STATE, VARIABLE_COMPARE, NUMBER_COMPARE
    }

    public enum Logic {
        AND, OR
    }

    private ConditionType type;
    private Logic logic;
    private final List<String> args;

    public TaskCondition() {
        this(ConditionType.TIME_RANGE);
    }

    public TaskCondition(ConditionType type) {
        this.type = type;
        logic = Logic.AND;
        args = new ArrayList<>();
    }

    public TaskCondition(JsonObject jsonObject) {
        type = GsonUtil.getAsObject(jsonObject, "type", ConditionType.class, ConditionType.TIME_RANGE);
        logic = GsonUtil.getAsObject(jsonObject, "logic", Logic.class, Logic.AND);
        args = GsonUtil.getAsObject(jsonObject, "args", TypeToken.getParameterized(ArrayList.class, String.class).getType(), new ArrayList<>());
    }

    // 取第 index 个参数，越界或为空返回 ""
    public String arg(int index) {
        if (args == null || index < 0 || index >= args.size()) return "";
        String value = args.get(index);
        return value == null ? "" : value;
    }

    public ConditionType getType() {
        return type;
    }

    public void setType(ConditionType type) {
        this.type = type;
    }

    public Logic getLogic() {
        return logic;
    }

    public void setLogic(Logic logic) {
        this.logic = logic;
    }

    public List<String> getArgs() {
        return args;
    }
}
