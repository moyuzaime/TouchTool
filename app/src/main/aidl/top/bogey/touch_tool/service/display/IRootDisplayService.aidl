package top.bogey.touch_tool.service.display;

import android.view.Surface;

import top.bogey.touch_tool.service.display.WindowTaskInfo;

// Root 模式常驻显示服务：由 su 拉起的 app_process 进程实现，App 通过广播拿到 Binder
interface IRootDisplayService {
    int createDisplay(in Surface surface, int width, int height, int densityDpi);

    boolean resizeDisplay(int displayId, in Surface surface, int width, int height, int densityDpi);

    void releaseDisplay(int displayId);

    int releaseAllDisplays();

    int startApp(int displayId, String packageName);

    boolean moveTaskToDisplay(int taskId, int displayId);

    int topTaskId(int displayId);

    boolean injectTap(int displayId, int x, int y);

    boolean injectKey(int displayId, int keyCode);

    boolean injectStroke(int displayId, in int[] xs, in int[] ys, in long[] times);

    boolean setClipboardText(String text);

    String getClipboardText();

    void clearClipboard();

    boolean injectKeyCombination(int displayId, in int[] keyCodes);

    // 方案 v3 新增：建屏预设/释放策略、flags 回显、IME 状态、按屏命令、方向锁定
    int createDisplayEx(in Surface surface, int width, int height, int densityDpi, int flagsPreset, boolean destroyContent);

    int getDisplayFlags(int displayId);

    int getDisplayImePolicy(int displayId);

    String runCommandOnDisplay(int displayId, String command);

    boolean setDisplayRotation(int displayId, int rotation);

    // 指定屏顶部可见任务的窗口信息（P0）：小窗（freeform）检测用，取不到返回 null
    WindowTaskInfo topWindowTask(int displayId);
}
