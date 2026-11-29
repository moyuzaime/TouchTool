package top.bogey.touch_tool.bean.task;

import android.os.Handler;
import android.os.Looper;

import top.bogey.touch_tool.service.TaskInfoSummary;

/**
 * 变量变化事件中心：运行期变量赋值后从这里通知出去，不侵入 Variable 基类。
 * 通知统一切到主线程再分发，保证 tryStartActions 与事件读取的主线程语义。
 */
public class VariableChangeBus {
    private static final Handler handler = new Handler(Looper.getMainLooper());

    // 变量被运行中的任务赋新值时调用：varId 为变量 id，value 为值的字符串形式
    public static void notify(String varId, String value) {
        handler.post(() -> TaskInfoSummary.getInstance().setVariableChangeInfo(varId, value));
    }
}
