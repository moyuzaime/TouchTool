package top.bogey.touch_tool.service.display;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// dumpsys activity activities 的轻量解析：取指定屏顶部可见任务的包名（主屏占用检查用）
public final class TaskDumpParser {
    // 任务行格式：* Task{...#51 type=standard A=10194:pkg U=0 visible=true ...}
    private static final Pattern TASK_PACKAGE = Pattern.compile("A=\\d+:([^\\s}]+)");
    // 桌面任务没有 A=，可能带 I=组件
    private static final Pattern TASK_COMPONENT = Pattern.compile("I=([^\\s}/]+)/");
    // 任务头里的任务 id：#51
    private static final Pattern TASK_ID = Pattern.compile("\\* Task\\{[^#]*#(\\d+)");

    private TaskDumpParser() {
    }

    public static String topVisiblePackage(String dump, int displayId) {
        if (dump == null || dump.isEmpty()) return null;
        String header = "Display #" + displayId + " (activities from top to bottom):";
        boolean inDisplay = false;
        for (String line : dump.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.equals(header);
                continue;
            }
            if (!inDisplay) continue;
            if (!trimmed.startsWith("* Task{")) continue;
            if (!trimmed.contains("visible=true")) continue;
            // 只看该屏第一个可见任务；没有包名（桌面）就按组件取，避免把下面的后台任务当成顶部
            Matcher matcher = TASK_PACKAGE.matcher(trimmed);
            if (matcher.find()) return matcher.group(1);
            Matcher component = TASK_COMPONENT.matcher(trimmed);
            if (component.find()) return component.group(1);
            return null;
        }
        return null;
    }

    // 指定屏上某个包的任务 id（D2 切屏用）：优先可见任务，找不到返回 -1
    public static int topTaskIdOfPackage(String dump, int displayId, String packageName) {
        if (dump == null || dump.isEmpty() || packageName == null) return -1;
        String header = "Display #" + displayId + " (activities from top to bottom):";
        boolean inDisplay = false;
        int fallback = -1;
        for (String line : dump.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.equals(header);
                continue;
            }
            if (!inDisplay || !trimmed.startsWith("* Task{")) continue;
            String taskPackage = taskPackage(trimmed);
            if (!packageName.equals(taskPackage)) continue;
            Matcher matcher = TASK_ID.matcher(trimmed);
            if (!matcher.find()) continue;
            int taskId;
            try {
                taskId = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            if (trimmed.contains("visible=true")) return taskId;
            if (fallback < 0) fallback = taskId;
        }
        return fallback;
    }

    static String taskPackage(String taskLine) {
        Matcher matcher = TASK_PACKAGE.matcher(taskLine);
        if (matcher.find()) return matcher.group(1);
        Matcher component = TASK_COMPONENT.matcher(taskLine);
        if (component.find()) return component.group(1);
        return null;
    }
}
