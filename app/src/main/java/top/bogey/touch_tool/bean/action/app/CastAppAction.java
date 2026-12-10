package top.bogey.touch_tool.bean.action.app;

import android.view.Display;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplayFailureReason;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.utils.audio.AppMuter;

// 「应用流转」入口（F1）：把某个 App 投到虚拟屏并保持运行（屏按「保留到空闲」策略留池），
// 任务结束不必带着 App 一起消失；可随时在设置页「释放所有虚拟屏」一键收回。
public class CastAppAction extends ExecuteAction {
    private final transient Pin appPin = new Pin(new PinApplication(PinSubType.SINGLE_APP), R.string.pin_app);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public CastAppAction() {
        super(ActionType.CAST_APP);
        addPins(appPin, elsePin);
    }

    public CastAppAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(appPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinApplication app = getPinValue(runnable, appPin);
        String packageName = app == null ? null : app.getPackageName();
        if (packageName == null || packageName.isEmpty()) {
            runnable.addLog("应用流转失败：未选择应用");
            executeNext(runnable, elsePin);
            return;
        }
        IDisplayService service = top.bogey.touch_tool.service.display.DisplayCapability.displayService();
        if (service == null) {
            runnable.recordDisplayFailure(DisplayFailureReason.NO_CHANNEL, "需要 Root 或 Shizuku 特权通道");
            runnable.addLog("应用流转失败：需要 Root 或 Shizuku 特权通道");
            executeNext(runnable, elsePin);
            return;
        }
        // 屏幕按「保留到空闲」租借：任务结束后留池，超时由屏池自动回收
        int displayId = runnable.requireDisplayForced(DisplayKeepAlivePolicy.keepUntilIdle());
        if (displayId == Display.DEFAULT_DISPLAY) {
            runnable.addLog("应用流转失败：建屏失败");
            executeNext(runnable, elsePin);
            return;
        }
        // 虚拟屏不再静音目标应用：投屏前把历史遗留的 PLAY_AUDIO=ignore 修回默认值
        AppMuter.ensureAudible(packageName);
        int code = service.startApp(displayId, packageName);
        if (code == IDisplayService.START_OK) {
            runnable.trackDisplayApp(packageName);
            runnable.applyDisplayRotation(packageName, null);
            runnable.probeRenderState(packageName);
            runnable.addLog("已把 " + packageName + " 投到虚拟屏 displayId=" + displayId
                    + "，任务结束后保留到空闲；可到虚拟屏设置里一键收回");
            executeNext(runnable, outPin);
            return;
        }
        if (code == IDisplayService.START_IN_USE_ON_MAIN) {
            runnable.recordDisplayFailure(DisplayFailureReason.MAIN_IN_USE, packageName);
            runnable.addLog("应用流转失败：你正在主屏使用 " + packageName + "，切走后重试");
        } else {
            runnable.recordDisplayFailure(DisplayFailureReason.fromStartCode(code), packageName);
            runnable.addLog("应用流转失败：启动返回 code=" + code);
        }
        executeNext(runnable, elsePin);
    }
}
