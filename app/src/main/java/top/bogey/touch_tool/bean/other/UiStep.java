package top.bogey.touch_tool.bean.other;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.utils.GsonUtil;

/**
 * UI 序列回放的单步：点击坐标 + 距上一步的间隔（毫秒）。JSON 序列化进回放节点的针脚。
 */
public class UiStep {
    private int x;
    private int y;
    private int delay;

    public UiStep(int x, int y, int delay) {
        this.x = x;
        this.y = y;
        this.delay = delay;
    }

    public UiStep(JsonObject jsonObject) {
        x = GsonUtil.getAsInt(jsonObject, "x", 0);
        y = GsonUtil.getAsInt(jsonObject, "y", 0);
        delay = GsonUtil.getAsInt(jsonObject, "delay", 0);
    }

    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public int getDelay() {
        return delay;
    }

    // 序列化为 JSON 数组文本
    public static String serialize(List<UiStep> steps) {
        JsonArray array = new JsonArray();
        for (UiStep step : steps) {
            JsonObject object = new JsonObject();
            object.addProperty("x", step.x);
            object.addProperty("y", step.y);
            object.addProperty("delay", step.delay);
            array.add(object);
        }
        return array.toString();
    }

    // 解析 JSON 数组文本；非法输入返回空列表
    public static List<UiStep> parse(String json) {
        List<UiStep> steps = new ArrayList<>();
        if (json == null || json.isEmpty()) return steps;
        try {
            JsonArray array = JsonParser.parseString(json).getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                steps.add(new UiStep(array.get(i).getAsJsonObject()));
            }
        } catch (Exception ignored) {
            steps.clear();
        }
        return steps;
    }
}
