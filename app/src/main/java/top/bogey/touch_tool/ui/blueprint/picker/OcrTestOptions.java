package top.bogey.touch_tool.ui.blueprint.picker;

// 选取窗打开时的本地参数。query 为 null 表示纯识别，空串表示查找卡尚无本地文本。
public record OcrTestOptions(int confidence, String model, String query, boolean queryLinked) {
    public OcrTestOptions(int confidence, String model) {
        this(confidence, model, null, false);
    }
}
