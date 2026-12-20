package top.bogey.touch_tool.bean.action.system;

import android.Manifest;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.provider.Settings;

import com.google.gson.JsonObject;

import java.util.List;
import java.util.function.Function;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.system.SystemSettingWriter.SettingDef;
import top.bogey.touch_tool.bean.action.system.SystemSettingWriter.SettingType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;

/**
 * 系统设置动作：单卡写任意高频系统设置项，通道可选自动（API 优先、明确未写入才回退 Shell）/系统 API/Shell（root/Shizuku）。
 * 注意：设置项数组 R.array.system_setting_items 与下方 SETTINGS 列表必须按同一顺序同步维护，顺序错位会写错设置项。
 */
public class SystemSettingAction extends ExecuteAction {
    // 写入通道：1=系统 API 2=Shell（其余按自动：API 优先、明确未写入才回退 Shell）
    public final static int CHANNEL_API = 1;
    public final static int CHANNEL_SHELL = 2;

    // 设置项映射表：顺序与 R.array.system_setting_items 一一对应（在 check() 里做长度校验）
    private final static List<SettingDef> SETTINGS = List.of(
            new SettingDef(Settings.System.SCREEN_BRIGHTNESS, "system", SettingType.INT),
            new SettingDef(Settings.System.SCREEN_BRIGHTNESS_MODE, "system", SettingType.INT),
            new SettingDef(Settings.System.SCREEN_OFF_TIMEOUT, "system", SettingType.INT),
            new SettingDef(Settings.System.ACCELEROMETER_ROTATION, "system", SettingType.INT),
            new SettingDef(Settings.System.FONT_SCALE, "system", SettingType.FLOAT),
            new SettingDef(Settings.System.HAPTIC_FEEDBACK_ENABLED, "system", SettingType.INT),
            new SettingDef(Settings.System.SOUND_EFFECTS_ENABLED, "system", SettingType.INT),
            new SettingDef(Settings.System.VIBRATE_ON, "system", SettingType.INT),
            new SettingDef("pointer_speed", "system", SettingType.FLOAT),
            new SettingDef(Settings.System.TIME_12_24, "system", SettingType.STRING),
            new SettingDef(Settings.System.RINGTONE, "system", SettingType.STRING),
            new SettingDef(Settings.System.NOTIFICATION_SOUND, "system", SettingType.STRING),
            new SettingDef(Settings.Global.AUTO_TIME, "global", SettingType.INT),
            new SettingDef("zen_mode", "global", SettingType.INT),
            new SettingDef(Settings.Global.AIRPLANE_MODE_ON, "global", SettingType.INT),
            new SettingDef(Settings.Global.STAY_ON_WHILE_PLUGGED_IN, "global", SettingType.INT),
            new SettingDef(Settings.Global.WINDOW_ANIMATION_SCALE, "global", SettingType.FLOAT),
            new SettingDef(Settings.Global.TRANSITION_ANIMATION_SCALE, "global", SettingType.FLOAT),
            new SettingDef(Settings.Global.ANIMATOR_DURATION_SCALE, "global", SettingType.FLOAT),
            new SettingDef(Settings.Secure.DEFAULT_INPUT_METHOD, "secure", SettingType.STRING)
    );

    private final transient Pin settingPin = new NotLinkAblePin(new PinSingleSelect(R.array.system_setting_items), R.string.system_setting_action_item);
    private final transient Pin valuePin = new Pin(new PinString(), R.string.system_setting_action_value);
    private final transient Pin channelPin = new NotLinkAblePin(new PinSingleSelect(R.array.system_setting_channel), R.string.system_setting_action_channel, false, false, true);

    public SystemSettingAction() {
        super(ActionType.SYSTEM_SETTING);
        addPins(settingPin, valuePin, channelPin);
    }

    public SystemSettingAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(settingPin, valuePin, channelPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        executeSetting(runnable, ANDROID);
    }

    // 仅后端可替换，实际读针脚、记录结果和执行出口始终走同一条路径。
    void executeSetting(TaskRunnable runnable, SystemSettingWriter.Backend backend) {
        int index = settingPin.getValue(PinSingleSelect.class).getIndex();
        if (index < 0 || index >= SETTINGS.size()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.system_setting_action_fail, "设置项无效"));
            executeNext(runnable, outPin);
            return;
        }

        SettingDef def = SETTINGS.get(index);
        PinString valueObject = getPinValue(runnable, valuePin);
        String value = valueObject.getValue();
        if (value == null || value.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.system_setting_action_fail, "设置值为空"));
            executeNext(runnable, outPin);
            return;
        }

        int channel = channelPin.getValue(PinSingleSelect.class).getIndex();
        SystemSettingWriter.Result result = SystemSettingWriter.submit(channel, def, value,
                runnable::isCurrentInterrupt, backend);
        MainApplication app = MainApplication.getInstance();
        String message = switch (result.status()) {
            case SUCCESS -> app.getString(R.string.system_setting_action_success, def.key(), value);
            case DENIED -> app.getString(R.string.system_setting_action_api_no_permission);
            case INVALID -> app.getString(R.string.system_setting_action_fail, app.getString(R.string.system_setting_action_invalid_value));
            case REJECTED -> app.getString(R.string.system_setting_action_fail, app.getString(R.string.system_setting_action_api_rejected));
            case UNAVAILABLE -> app.getString(R.string.system_setting_action_shell_invalid);
            case FAILED -> app.getString(R.string.system_setting_action_fail, result.detail());
            case UNKNOWN -> app.getString(R.string.system_setting_action_unknown);
            case STOPPED -> null;
        };
        if (message != null) runnable.addLog(message);
        executeNext(runnable, outPin);
    }

    private static final SystemSettingWriter.Backend ANDROID = new SystemSettingWriter.Backend() {
        // 只检查当前通道所需权限，不请求授权。
        @Override public boolean canWrite(String namespace) {
            MainApplication app = MainApplication.getInstance();
            if ("system".equals(namespace)) return Settings.System.canWrite(app);
            return app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
        }

        // 每个分支直接返回系统的布尔结果，拒绝写入时不能报告成功。
        @Override public boolean put(SettingDef def, Object value) {
            ContentResolver resolver = MainApplication.getInstance().getContentResolver();
            String key = def.key();
            return switch (def.namespace()) {
                case "system" -> switch (def.type()) {
                    case INT -> Settings.System.putInt(resolver, key, (Integer) value);
                    case FLOAT -> Settings.System.putFloat(resolver, key, (Float) value);
                    case STRING -> Settings.System.putString(resolver, key, (String) value);
                };
                case "global" -> switch (def.type()) {
                    case INT -> Settings.Global.putInt(resolver, key, (Integer) value);
                    case FLOAT -> Settings.Global.putFloat(resolver, key, (Float) value);
                    case STRING -> Settings.Global.putString(resolver, key, (String) value);
                };
                case "secure" -> switch (def.type()) {
                    case INT -> Settings.Secure.putInt(resolver, key, (Integer) value);
                    case FLOAT -> Settings.Secure.putFloat(resolver, key, (Float) value);
                    case STRING -> Settings.Secure.putString(resolver, key, (String) value);
                };
                default -> throw new IllegalArgumentException("设置命名空间无效");
            };
        }

        // 验证和执行使用同一特权服务实例。
        @Override public Function<String, CmdResult> shell() {
            ISuperUser user = SuperUser.getInstance();
            return user != null && user.isValid() ? user::runCommand : null;
        }
    };

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        // 数组与映射表必须同长：条目数不一致时说明两侧没同步维护，会按错位写错设置项
        if (settingPin.getValue(PinSingleSelect.class).getOptions().size() != SETTINGS.size()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.system_setting_action_items_mismatch);
        }
    }
}
