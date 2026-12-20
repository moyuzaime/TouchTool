package top.bogey.touch_tool.bean.save.log;

import java.util.regex.Pattern;

/** 最近一次重试耗尽的证据。仅含生成的编号、阶段与错误类型，不持有日志正文或异常对象。 */
public record DetailWriteFailure(long number, long generation, String uid, int rootIndex,
                                 Stage stage, Reason reason) {
    private static final Pattern GENERATED = Pattern.compile("[0-9]{1,10}|[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");

    // 日志只有根序号或随机 UUID，拒绝把自定义键带入诊断。
    public DetailWriteFailure {
        if (uid == null || uid.length() > 36 || !GENERATED.matcher(uid).matches()) uid = "?";
    }

    public enum Stage { RECORD, COUNT }
    public enum Reason { REJECTED, EXCEPTION }
}
