package top.bogey.touch_tool.runtime.engine;

import android.app.UiAutomation;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.view.Surface;

import androidx.test.platform.app.InstrumentationRegistry;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.super_user.CmdResult;

/** 仅在隔离包使用自有内容私有虚拟屏。绝不投射用户屏幕，不切换应用、操作剪贴板或注入输入。 */
public final class PrivateDisplayChannel implements IDisplayService {
    final DisplayManager manager = Bench.app.getSystemService(DisplayManager.class);
    private VirtualDisplay display;
    private final int inputFlags;

    public PrivateDisplayChannel() {
        inputFlags = 0;
    }

    // 仅隔离业务页需要独立窗口焦点。屏幕始终私有，只展示本包自有内容。
    public PrivateDisplayChannel(boolean business) {
        inputFlags = business ? DisplayFlags.TRUSTED | DisplayFlags.SUPPORTS_TOUCH | DisplayFlags.OWN_FOCUS
                | DisplayFlags.STEAL_TOP_FOCUS_DISABLED : 0;
    }

    // DisplaySession 提供实际 ImageReader 的 Surface，本通道只负责创建和销毁自有屏幕。
    @Override public int createDisplay(Surface surface, int width, int height, int densityDpi) {
        if (display != null) throw new IllegalStateException("重复创建虚拟屏");
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION | inputFlags;
        if (inputFlags == 0) {
            display = manager.createVirtualDisplay("TouchTool-R15", width, height, densityDpi, surface, flags);
        } else {
            if (!"top.bogey.touch_tool.r0".equals(Bench.app.getPackageName()))
                throw new IllegalStateException("仅允许隔离包创建业务测试屏");
            UiAutomation automation = InstrumentationRegistry.getInstrumentation()
                    .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            // 限定为测试进程一次建屏。创建失败时也立即归还权限，不能降级为主屏输入。
            automation.adoptShellPermissionIdentity("android.permission.ADD_TRUSTED_DISPLAY");
            try {
                display = manager.createVirtualDisplay("TouchTool-R15", width, height, densityDpi, surface, flags);
            } finally {
                automation.dropShellPermissionIdentity();
            }
        }
        if (display == null) throw new IllegalStateException("无法创建私有虚拟屏");
        return display.getDisplay().getDisplayId();
    }

    @Override public void releaseDisplay(int id) {
        if (display != null && display.getDisplay().getDisplayId() == id) releaseAllDisplays();
    }

    @Override public int releaseAllDisplays() {
        if (display == null) return 0;
        display.release();
        display = null;
        return 1;
    }

    @Override public boolean resizeDisplay(int id, Surface s, int w, int h, int dpi) { return false; }
    @Override public int startApp(int id, String pkg) { return START_NO_SERVICE; }
    @Override public boolean moveTaskToDisplay(int taskId, int id) { return false; }
    @Override public int topTaskId(int id) { return -1; }
    @Override public boolean injectTap(int id, int x, int y) { return false; }
    @Override public boolean injectKey(int id, int key) { return false; }
    @Override public boolean injectStroke(int id, int[] xs, int[] ys, long[] times) { return false; }
    @Override public boolean injectKeyCombination(int id, int[] keys) { return false; }
    @Override public boolean setClipboardText(String text) { return false; }
    @Override public String getClipboardText() { return ""; }
    @Override public void clearClipboard() { }
    @Override public CmdResult runCommand(String cmd) { return new CmdResult(false, "测试通道不支持命令"); }
}
