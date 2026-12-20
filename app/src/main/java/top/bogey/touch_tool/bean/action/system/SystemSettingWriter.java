package top.bogey.touch_tool.bean.action.system;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

import top.bogey.touch_tool.service.super_user.CmdResult;

/** 系统设置卡的单次提交。只在明确未写入时允许自动模式切换通道。 */
final class SystemSettingWriter {
    private SystemSettingWriter() {}

    enum SettingType { INT, FLOAT, STRING }
    record SettingDef(String key, String namespace, SettingType type) {}
    enum Status { SUCCESS, DENIED, INVALID, REJECTED, UNAVAILABLE, FAILED, UNKNOWN, STOPPED }
    record Result(Status status, String detail) {
        Result(Status status) { this(status, ""); }
    }

    interface Backend {
        boolean canWrite(String namespace);
        boolean put(SettingDef def, Object value);
        Function<String, CmdResult> shell();
    }

    // 按存档索引选通道。显式 Shell 不探测或调用系统 API，未知索引沿用自动模式。
    static Result submit(int channel, SettingDef def, String value, BooleanSupplier stopped, Backend backend) {
        if (stopped.getAsBoolean()) return new Result(Status.STOPPED);
        if (value == null || value.isEmpty()) return new Result(Status.INVALID);
        if (channel != SystemSettingAction.CHANNEL_SHELL) {
            Status api = writeApi(def, value, stopped, backend);
            if (channel == SystemSettingAction.CHANNEL_API ||
                    (api != Status.DENIED && api != Status.INVALID && api != Status.REJECTED)) {
                return new Result(api);
            }
        }
        if (stopped.getAsBoolean()) return new Result(Status.STOPPED);
        // 命令行参数无法表示 NUL，禁止把截断值提交给系统。
        if (value.indexOf('\0') >= 0) return new Result(Status.INVALID);
        try {
            Function<String, CmdResult> command = backend.shell();
            if (command == null) return new Result(Status.UNAVAILABLE);
            String line = "settings put " + def.namespace() + " " + def.key() + " '" + value.replace("'", "'\\''") + "'";
            if (stopped.getAsBoolean()) return new Result(Status.STOPPED);
            CmdResult result = command.apply(line);
            if (result == null) return new Result(Status.UNKNOWN);
            return result.getResult() ? new Result(Status.SUCCESS) : new Result(Status.FAILED, result.getOutput());
        } catch (RuntimeException failure) {
            return new Result(Status.UNKNOWN);
        }
    }

    // 解析只在 API 提交前进行。进入后端后抛出的任何异常均无法证明写入未生效。
    private static Status writeApi(SettingDef def, String value, BooleanSupplier stopped, Backend backend) {
        try {
            if (!backend.canWrite(def.namespace())) return Status.DENIED;
            Object typed;
            try {
                typed = switch (def.type()) {
                    case INT -> Integer.valueOf(value.trim());
                    case FLOAT -> Float.valueOf(value.trim());
                    case STRING -> value;
                };
            } catch (NumberFormatException invalid) {
                return Status.INVALID;
            }
            if (stopped.getAsBoolean()) return Status.STOPPED;
            return backend.put(def, typed) ? Status.SUCCESS : Status.REJECTED;
        } catch (RuntimeException failure) {
            return Status.UNKNOWN;
        }
    }
}
