package top.bogey.touch_tool.bean.save.log;

import java.util.Map;

import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.LogInfo.Scalar;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.utils.GsonUtil;

/** 在任务线程冻结内容。只缓存拼接缓冲区，交给存储层的只有不可变字符串。 */
final class DetailCodec {
    private static final ThreadLocal<StringBuilder> SCRATCH = ThreadLocal.withInitial(() -> new StringBuilder(768));
    private static final String HEX = "0123456789abcdef";

    // 只为结构固定的一条区间或整数针脚冻结原始数值。名称和定位字段受限以缩短持锁拼接时间。
    static Scalar scalar(LogInfo info) {
        if (info.getClass() != LogInfo.class || !(info.getLogObject() instanceof ActionLog action)
                || action.getClass() != ActionLog.class || action.getValues().size() != 1
                || !small(action.getTopTaskId()) || !small(action.getTaskId()) || !small(action.getActionId())
                || !small(action.getLog())) return null;
        var entry = action.getValues().entrySet().iterator().next();
        String key = entry.getKey();
        PinObject value = entry.getValue();
        if (!small(key) || value == null) return null;
        boolean range = value.getClass() == PinValueArea.class;
        Integer integer = range ? null : integer(value);
        if (!range && integer == null) return null;
        int first = range ? ((PinValueArea) value).rawMin() : integer;
        int second = range ? ((PinValueArea) value).rawMax() : 0;
        return new Scalar(action.getLog(), key, value.getType(), value.getSubType(), range, first, second);
    }

    // 数值跨类型 sync 后，整数针脚仍可能持有 Double。完整保留原始数值，不能用 intValue 截断。
    private static Integer integer(PinObject value) {
        return value != null && value.getClass() == PinInteger.class
                && ((PinNumber<?>) value).getValue() instanceof Integer raw ? raw : null;
    }

    private static boolean small(String value) {
        return value != null && value.length() <= 256;
    }

    // LogInfo.log 与 ActionLog 的位置、序号、方向均为 final。其余字段必须与入栈态逐项相同。
    static boolean matches(LogInfo info, Scalar scalar) {
        ActionLog action = (ActionLog) info.getLogObject();
        if (!scalar.text().equals(action.getLog()) || action.getValues().size() != 1) return false;
        PinObject value = action.getValues().get(scalar.id());
        if (value == null || value.getType() != scalar.type() || value.getSubType() != scalar.subType()) return false;
        if (scalar.area()) {
            return value.getClass() == PinValueArea.class && ((PinValueArea) value).rawMin() == scalar.first()
                    && ((PinValueArea) value).rawMax() == scalar.second();
        }
        Integer integer = integer(value);
        return integer != null && integer == scalar.first();
    }

    // 起止两种路径共用定位与文案格式。标量记录直接拼入外层，避免重复分配中间字符串。
    private static void beginAction(StringBuilder out, ActionLog action) {
        out.append("{\"index\":").append(action.getIndex()).append(",\"topTaskId\":");
        quote(out, action.getTopTaskId());
        out.append(",\"taskId\":");
        quote(out, action.getTaskId());
        out.append(",\"actionId\":");
        quote(out, action.getActionId());
        out.append(",\"execute\":").append(action.isExecute()).append(",\"values\":{");
    }

    private static void endAction(StringBuilder out, String text) {
        out.append("},\"type\":\"ACTION\"");
        if (text != null) {
            out.append(",\"log\":");
            quote(out, text);
        }
        out.append('}');
    }

    // 复杂针脚仍走项目的 Gson 适配器，图片和可变集合在返回前已完成编码。
    static String freeze(LogInfo info) {
        if (!(info.getLogObject() instanceof ActionLog action)) return GsonUtil.toJson(info.getLogObject());
        StringBuilder out = SCRATCH.get();
        out.setLength(0);
        try {
            beginAction(out, action);
            boolean first = true;
            for (Map.Entry<String, PinObject> e : action.getValues().entrySet()) {
                if (!first) out.append(',');
                first = false;
                quote(out, e.getKey());
                out.append(':');
                PinObject value = e.getValue();
                if (value != null && value.getClass() == PinValueArea.class) {
                    PinValueArea area = (PinValueArea) value;
                    // getter 会排序并回写，日志必须直接读原始两个端点。
                    out.append("{\"min\":").append(area.rawMin()).append(",\"max\":").append(area.rawMax());
                    types(out, value.getType().name(), value.getSubType().name());
                } else {
                    Integer integer = integer(value);
                    if (integer != null) {
                        out.append("{\"value\":").append(integer.intValue());
                        types(out, value.getType().name(), value.getSubType().name());
                    } else {
                        out.append(GsonUtil.toJson(value));
                    }
                }
            }
            endAction(out, action.getLog());
            return out.toString();
        } finally {
            if (out.capacity() > 16384) SCRATCH.remove();
        }
    }

    // 保留类型，不按父类猜测子类型。
    private static void types(StringBuilder out, String type, String subType) {
        out.append(",\"type\":\"").append(type).append("\",\"subType\":\"").append(subType).append("\"}");
    }

    static String record(LogInfo info, String payload) {
        return record(info, payload, null);
    }

    // 根编号或子节点 UUID 确定后拼装外层。子列表在持有 LogSave 锁的操作内读取。
    static String record(LogInfo info, String payload, Scalar scalar) {
        StringBuilder out = SCRATCH.get();
        out.setLength(0);
        try {
            out.append("{\"uid\":");
            quote(out, info.getUid());
            out.append(",\"time\":").append(info.getTime()).append(",\"log\":");
            if (scalar == null) {
                out.append(payload);
            } else {
                beginAction(out, (ActionLog) info.getLogObject());
                quote(out, scalar.id());
                if (scalar.area()) {
                    out.append(":{\"min\":").append(scalar.first()).append(",\"max\":").append(scalar.second());
                } else {
                    out.append(":{\"value\":").append(scalar.first());
                }
                types(out, scalar.type().name(), scalar.subType().name());
                endAction(out, scalar.text());
            }
            out.append(",\"children\":");
            if (info.hasChildren()) out.append(GsonUtil.toJson(info.childrenFrom(0)));
            else out.append("[]");
            return out.append('}').toString();
        } finally {
            if (out.capacity() > 16384) SCRATCH.remove();
        }
    }

    // 用户文本可能含控制符、引号和未配对代理项。以 UTF-16 码元保留原值。
    private static void quote(StringBuilder out, String s) {
        if (s == null) {
            out.append("null");
            return;
        }
        out.append('"');
        int from = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= ' ' && c != '"' && c != '\\' && !Character.isSurrogate(c)) continue;
            out.append(s, from, i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else out.append("\\u").append(HEX.charAt(c >>> 12)).append(HEX.charAt((c >>> 8) & 15))
                    .append(HEX.charAt((c >>> 4) & 15)).append(HEX.charAt(c & 15));
            from = i + 1;
        }
        out.append(s, from, s.length()).append('"');
    }
}
