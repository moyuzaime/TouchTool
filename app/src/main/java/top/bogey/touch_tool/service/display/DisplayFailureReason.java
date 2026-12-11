package top.bogey.touch_tool.service.display;

// 虚拟屏失败原因（D3）：归为固定枚举，写进任务日志/运行角标/自检汇总，避免把内部异常直接暴露给用户。
// 纯 Java 实现，JVM 单测可断言取值与文案。
public enum DisplayFailureReason {
    NONE(0, "正常", ""),
    NO_CHANNEL(1, "无特权通道", "需要 Root 或 Shizuku 特权通道"),
    CREATE_FAILED(2, "建屏失败", "厂商 ROM 可能限制虚拟屏数量，可换兼容预设重试"),
    NO_LAUNCH_ENTRY(3, "启动无入口", "该应用没有可解析的启动 Activity"),
    REFUSE_SECONDARY_DISPLAY(4, "拒绝副屏", "该应用拒绝在副屏渲染，建议改为主屏 + 无障碍"),
    MAIN_IN_USE(5, "主屏占用", "该应用正在主屏前台，任务已暂停等待你切走"),
    SYSTEM_RECYCLED(6, "被系统回收", "屏被系统回收，已尝试重建"),
    INJECT_FAILED(7, "注入失败", "三条注入通道都失败，检查特权通道与无障碍服务"),
    FREEFORM_TAKEOVER_FAILED(8, "小窗收进失败", "当前通道不支持移动任务，任务保持暂停");

    private final int code;
    private final String label;
    private final String advice;

    DisplayFailureReason(int code, String label, String advice) {
        this.code = code;
        this.label = label;
        this.advice = advice;
    }

    // 稳定编号：日志/自检 JSON 用，不随文案变化
    public int code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String advice() {
        return advice;
    }

    // 日志行：原因 + 建议（建议为空时不追加）
    public String logLine(String detail) {
        StringBuilder builder = new StringBuilder(label);
        if (detail != null && !detail.isEmpty()) builder.append("：").append(detail);
        if (!advice.isEmpty()) builder.append("（").append(advice).append("）");
        return builder.toString();
    }

    public static DisplayFailureReason ofCode(int code) {
        for (DisplayFailureReason reason : values()) {
            if (reason.code == code) return reason;
        }
        return NONE;
    }

    // 启动返回码 → 失败原因：只映射明确的失败码，成功返回 NONE
    public static DisplayFailureReason fromStartCode(int code) {
        return switch (code) {
            case IDisplayService.START_OK -> NONE;
            case IDisplayService.START_NO_SERVICE -> NO_CHANNEL;
            case IDisplayService.START_NO_LAUNCH_INTENT -> NO_LAUNCH_ENTRY;
            case IDisplayService.START_IN_USE_ON_MAIN -> MAIN_IN_USE;
            default -> CREATE_FAILED;
        };
    }
}
