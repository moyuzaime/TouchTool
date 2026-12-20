package top.bogey.touch_tool.bean.base;

/** 固定帧副本保留原始自定义标题。getTitle() 可能返回本地化的默认文案，不能用来回写存档字段。 */
public final class FrameIdentity {
    private FrameIdentity() { }

    // 只传递不可变字符串。缺省字段与 Identity(JsonObject) 的恢复结果一致。
    public static void restoreText(Identity source, Identity target) {
        target.title = source.title == null ? "" : source.title;
        target.description = source.description == null ? "" : source.description;
    }
}
