package top.bogey.touch_tool.utils.float_window_manager;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.tool.log.LogFloatView;

import static org.junit.Assert.*;

/** 区分 Activity 内容、受控拒绝与已有授权下的系统悬浮窗。无权限申请、无真实手势。 */
public final class LogWindowBoundaryDeviceTest {
    private static <T> T main(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        assertTrue(new Handler(Looper.getMainLooper()).post(task));
        return task.get(8, TimeUnit.SECONDS);
    }

    // 读取实际绑定的可见文字，不能只用适配器条目数代替面板已刷新。
    private static void visible(LogFloatView panel, String marker) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (!main(() -> {
            RecyclerView list = panel.findViewById(R.id.recyclerView);
            if (!panel.isAttachedToWindow() || !panel.isShown() || list.getAdapter().getItemCount() != 1)
                return false;
            var row = list.findViewHolderForAdapterPosition(0);
            if (row == null) return false;
            TextView title = row.itemView.findViewById(R.id.title);
            return title != null && marker.contentEquals(title.getText()) && title.getGlobalVisibleRect(new Rect());
        })) {
            if (SystemClock.uptimeMillis() > deadline) fail("未显示当前代次的日志");
            SystemClock.sleep(20);
        }
    }

    // 清空后立即复用根编号，第二次显示必须替换旧值。
    private static void messages(Task task, LogFloatView panel) throws Exception {
        var saver = LogSaver.getInstance();
        var save = saver.getLogSave(task.getId());
        for (String marker : List.of("R22-A", "R22-B")) {
            saver.clearLog(task.getId());
            saver.addMessage(task.getId(), marker);
            visible(panel, marker);
            save.drain();
            assertEquals(1, save.getLogCount());
            assertEquals(marker, save.getLog("1").getLog());
            assertTrue(save.livePath().isEmpty());
        }
    }

    @Test public void activityContent() throws Exception {
        Bench.require("r22");
        Activity activity = Bench.foreground(false);
        Task task = new Task();
        LogFloatView panel = main(() -> new LogFloatView(activity, task));
        try {
            main(() -> {
                activity.addContentView(panel, new ViewGroup.LayoutParams(-1, -1));
                return null;
            });
            messages(task, panel);
            assertTrue(main(() -> panel.getWindowToken() == activity.getWindow().getDecorView().getWindowToken()));
        } finally {
            main(() -> {
                if (panel.getParent() instanceof ViewGroup parent) parent.removeView(panel);
                assertFalse(panel.isAttachedToWindow());
                return null;
            });
            LogSaver.getInstance().clearLog(task.getId());
        }
        Bench.emit(new JSONObject().put("kind", "logWindow").put("host", "activityContent")
                .put("visible", 2).put("detached", true));
    }

    // 已获授权才真实加窗。窗口不获取焦点、不接收触摸，不借用无障碍服务令牌。
    @Test public void overlayAvailability() throws Exception {
        Bench.require("r22");
        Activity activity = Bench.foreground(false);
        boolean permitted = Settings.canDrawOverlays(Bench.app);
        if (permitted) {
            Task task = new Task();
            String tag = "r22-" + task.getId();
            LogFloatView panel = main(() -> new LogFloatView(activity, task));
            try {
                main(() -> {
                    assertTrue(activity.hasWindowFocus());
                    assertTrue(FloatWindow.with(activity).setTag(tag).setLayout(panel)
                            .setFlag(LayoutParams.FLAG_NOT_TOUCHABLE).show());
                    var params = FloatWindow.getHelper(tag).params;
                    assertEquals(LayoutParams.TYPE_APPLICATION_OVERLAY, params.type);
                    assertTrue((params.flags & LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
                    assertTrue((params.flags & LayoutParams.FLAG_NOT_TOUCHABLE) != 0);
                    return null;
                });
                messages(task, panel);
                assertTrue(main(() -> activity.hasWindowFocus() && panel.getWindowToken() != null
                        && panel.getWindowToken() != activity.getWindow().getDecorView().getWindowToken()));
            } finally {
                main(() -> {
                    FloatWindow.dismiss(tag);
                    assertNull(FloatWindow.getHelper(tag));
                    return null;
                });
                long end = SystemClock.uptimeMillis() + 3000;
                while (main(panel::isAttachedToWindow)) {
                    if (SystemClock.uptimeMillis() > end) fail("系统悬浮窗未移除");
                    SystemClock.sleep(20);
                }
                LogSaver.getInstance().clearLog(task.getId());
            }
        }
        assertEquals(permitted, Settings.canDrawOverlays(Bench.app));
        Bench.emit(new JSONObject().put("kind", "logWindow").put("host", "systemOverlay")
                .put("permitted", permitted).put("visible", permitted ? 2 : 0)
                .put("state", permitted ? "detached" : "notAuthorized"));
    }

    // 仅本地代理拒绝加窗。重复使用相同 Builder 和 View，验证没有残留标签或未挂载父容器。
    @Test public void deniedRetry() throws Exception {
        Bench.require("r22");
        Activity activity = Bench.foreground(false);
        Task task = new Task();
        try {
            main(() -> {
                List<Integer> types = new ArrayList<>();
                List<View> rejected = new ArrayList<>(), removed = new ArrayList<>();
                var proxy = (WindowManager) Proxy.newProxyInstance(WindowManager.class.getClassLoader(),
                        new Class<?>[]{WindowManager.class}, (ignored, method, args) -> {
                            switch (method.getName()) {
                                case "addView" -> {
                                    types.add(((LayoutParams) args[1]).type);
                                    rejected.add((View) args[0]);
                                    throw new SecurityException("R22 window denied");
                                }
                                case "removeViewImmediate" -> {
                                    removed.add((View) args[0]);
                                    return null;
                                }
                                default -> throw new UnsupportedOperationException(method.getName());
                            }
                        });
                var app = new ContextWrapper(activity) {
                    @Override public Object getSystemService(String name) {
                        return WINDOW_SERVICE.equals(name) ? proxy : super.getSystemService(name);
                    }
                };
                var service = new MainAccessibilityService() {
                    @Override public Object getSystemService(String name) {
                        return WINDOW_SERVICE.equals(name) ? proxy : activity.getSystemService(name);
                    }
                };
                LogFloatView panel = new LogFloatView(activity, task);
                String tag = "r22-" + task.getId();
                for (Context source : List.of(app, service)) {
                    var builder = FloatWindow.with(source).setTag(tag).setLayout(panel);
                    for (int i = 0; i < 2; i++) {
                        assertFalse(builder.show());
                        assertFalse(panel.isAttachedToWindow());
                        assertNull(panel.getParent());
                        assertNull(FloatWindow.getHelper(tag));
                        assertFalse(FloatWindow.tags.contains(tag));
                    }
                }
                var resource = FloatWindow.with(app).setTag(tag).setLayout(android.R.layout.simple_list_item_1);
                assertFalse(resource.show());
                assertFalse(resource.show());
                assertNull(FloatWindow.getHelper(tag));
                assertFalse(FloatWindow.tags.contains(tag));
                int overlay = LayoutParams.TYPE_APPLICATION_OVERLAY, a11y = LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
                assertEquals(List.of(overlay, overlay, a11y, overlay, a11y, overlay, overlay, overlay), types);
                assertEquals(rejected, removed);
                for (View item : rejected) assertEquals(0, ((FloatViewParent) item).getChildCount());
                return null;
            });
        } finally {
            LogSaver.getInstance().clearLog(task.getId());
        }
        Bench.emit(new JSONObject().put("kind", "logWindow").put("host", "deniedProxy")
                .put("shows", 6).put("appAttempts", 6).put("accessibilityAttempts", 2).put("cleanup", 8));
    }
}
