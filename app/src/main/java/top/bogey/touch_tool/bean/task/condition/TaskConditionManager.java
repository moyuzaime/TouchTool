package top.bogey.touch_tool.bean.task.condition;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.TaskInfoSummary;

/**
 * 任务级前置约束评估器：条件列表按 AND/OR 折叠，全部满足才算通过。
 * 谓词数据取自 TaskInfoSummary 的运行时缓存（电量/前台/网络/屏幕），与既有取值动作同源。
 */
public class TaskConditionManager {

    // 条件列表为空视为通过
    public static boolean evaluate(Task task, List<TaskCondition> conditions) {
        if (conditions == null || conditions.isEmpty()) return true;

        boolean result = true;
        boolean first = true;
        for (TaskCondition condition : conditions) {
            boolean value = evaluateOne(task, condition);
            if (first) {
                result = value;
                first = false;
            } else {
                result = condition.getLogic() == TaskCondition.Logic.OR ? (result || value) : (result && value);
            }
        }
        return result;
    }

    private static boolean evaluateOne(Task task, TaskCondition condition) {
        switch (condition.getType()) {
            case TIME_RANGE -> {
                return inTimeRange(condition.arg(0), condition.arg(1));
            }
            case WEEK_DAY -> {
                // 参数为逗号分隔的 Calendar.DAY_OF_WEEK（1=周日 … 7=周六）
                int day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);
                for (String s : condition.arg(0).split(",")) {
                    String value = s.trim();
                    if (value.isEmpty()) continue;
                    try {
                        if (Integer.parseInt(value) == day) return true;
                    } catch (NumberFormatException ignored) {
                    }
                }
                return false;
            }
            case BATTERY_RANGE -> {
                TaskInfoSummary.BatteryInfo info = TaskInfoSummary.getInstance().getBatteryInfo();
                if (info == null) return false;
                int min = parseInt(condition.arg(0), -1);
                int max = parseInt(condition.arg(1), 101);
                return info.percent() >= min && info.percent() <= max;
            }
            case FOREGROUND_APP -> {
                String pkg = condition.arg(0);
                TaskInfoSummary.PackageActivity activity = TaskInfoSummary.getInstance().getPackageActivity();
                return !pkg.isEmpty() && activity != null && pkg.equals(activity.packageName());
            }
            case WIFI_STATE -> {
                boolean on = parseBool(condition.arg(0));
                List<TaskInfoSummary.NotworkState> state = TaskInfoSummary.getInstance().getNetworkState();
                boolean wifi = state != null && state.contains(TaskInfoSummary.NotworkState.WIFI);
                return wifi == on;
            }
            case SCREEN_STATE -> {
                boolean on = parseBool(condition.arg(0));
                TaskInfoSummary.PhoneState phoneState = TaskInfoSummary.getInstance().getPhoneState();
                return on == (phoneState == TaskInfoSummary.PhoneState.ON);
            }
            case VARIABLE_COMPARE -> {
                Variable variable = findVariable(task, condition.arg(0));
                if (variable == null) return false;
                String value = variable.getSaveValue() == null ? "" : variable.getSaveValue().toString();
                return compare(value, condition.arg(1), condition.arg(2));
            }
            case NUMBER_COMPARE -> {
                return compareNumber(condition.arg(0), condition.arg(1), condition.arg(2));
            }
        }
        return false;
    }

    // 时间区间：HH:mm~HH:mm，起始大于结束视为跨天
    private static boolean inTimeRange(String start, String end) {
        SimpleDateFormat format = new SimpleDateFormat("HH:mm", Locale.getDefault());
        try {
            Date startDate = format.parse(start);
            Date endDate = format.parse(end);
            if (startDate == null || endDate == null) return false;
            long now = Calendar.getInstance().getTimeInMillis();
            long startTime = todayTime(startDate);
            long endTime = todayTime(endDate);
            if (startTime <= endTime) {
                return now >= startTime && now <= endTime;
            } else {
                // 跨天：如 23:00~06:00
                return now >= startTime || now <= endTime;
            }
        } catch (ParseException e) {
            return false;
        }
    }

    // 把 HH:mm 换算到今天的毫秒时间
    private static long todayTime(Date time) {
        Calendar parsed = Calendar.getInstance();
        parsed.setTime(time);
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, parsed.get(Calendar.HOUR_OF_DAY));
        calendar.set(Calendar.MINUTE, parsed.get(Calendar.MINUTE));
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    // 变量与期望值比较：两边都能转数字则按数值比较，否则按字符串比较
    private static boolean compare(String value, String op, String expected) {
        Double valueNumber = parseDouble(value);
        Double expectedNumber = parseDouble(expected);
        if (valueNumber != null && expectedNumber != null) {
            return compareNumber(valueNumber, op, expectedNumber);
        }
        switch (op) {
            case "eq" -> {
                return value.equals(expected);
            }
            case "ne" -> {
                return !value.equals(expected);
            }
            case "contains" -> {
                return value.contains(expected);
            }
            default -> {
                return false;
            }
        }
    }

    private static boolean compareNumber(String left, String op, String right) {
        Double leftNumber = parseDouble(left);
        Double rightNumber = parseDouble(right);
        if (leftNumber == null || rightNumber == null) return false;
        return compareNumber(leftNumber, op, rightNumber);
    }

    private static boolean compareNumber(double left, String op, double right) {
        return switch (op) {
            case "eq" -> left == right;
            case "ne" -> left != right;
            case "gt" -> left > right;
            case "lt" -> left < right;
            case "ge" -> left >= right;
            case "le" -> left <= right;
            default -> false;
        };
    }

    private static Variable findVariable(Task task, String varId) {
        if (task == null || varId == null || varId.isEmpty()) return null;
        Variable variable = task.upFindVariable(varId);
        if (variable == null) variable = VariableSaver.getInstance().getVar(varId);
        return variable;
    }

    private static int parseInt(String value, int defaultValue) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException | NullPointerException e) {
            return defaultValue;
        }
    }

    private static Double parseDouble(String value) {
        if (value == null) return null;
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean parseBool(String value) {
        return "true".equalsIgnoreCase(value.trim()) || "1".equals(value.trim());
    }
}
