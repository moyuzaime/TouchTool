package top.bogey.touch_tool.runtime.engine;

import android.app.Activity;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.display.BusinessScreen;
import top.bogey.touch_tool.ui.play.PlayFloatView;

import static org.junit.Assert.*;

/** 独立于 T12 的综合业务长测。只在隔离包与专用虚拟屏内执行。 */
public final class BusinessSoakDeviceTest {
    private static final String[] INPUT = {"imageHits", "imageMisses", "colorHits", "colorMisses",
            "ocrHits", "ocrMisses", "clicks", "swipes", "pageChecks", "dataChecks", "logs", "simulated"};
    private static final String[] OUTPUT = {"imageHit", "imageMiss", "colorHit", "colorMiss",
            "ocrHit", "ocrMiss", "clicks", "swipes", "pageChecks", "dataChecks", "logs", "simulated"};
    private long start;
    private int cycles;
    private int displayId = -1;

    // 在本包 Activity 上挂独立的应用面板窗口，不申请跨应用悬浮权限。
    private static final class Panel implements AutoCloseable {
        final PlayFloatView view;
        final WindowManager manager;

        private static <T> T ui(Callable<T> job) throws Exception {
            FutureTask<T> task = new FutureTask<>(job);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
            return task.get(10, TimeUnit.SECONDS);
        }

        Panel(Activity activity) throws Exception {
            manager = activity.getWindowManager();
            view = ui(() -> {
                PlayFloatView item = new PlayFloatView(activity);
                var p = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT);
                p.token = activity.getWindow().getDecorView().getWindowToken();
                p.gravity = Gravity.TOP | Gravity.END;
                manager.addView(item, p);
                return item;
            });
        }

        boolean visible() throws Exception {
            return ui(() -> view.isAttachedToWindow() && view.isShown()
                    && view.getWidth() > 0 && view.getHeight() > 0);
        }

        @Override public void close() throws Exception {
            ui(() -> {
                manager.removeViewImmediate(view);
                assertFalse(view.isAttachedToWindow());
                return null;
            });
        }
    }

    @Test public void continuous() throws Exception {
        Bench.require("business");
        int seconds = Integer.parseInt(Bench.args.getString("seconds", "28800"));
        int interval = Integer.parseInt(Bench.args.getString("restartSeconds", "600"));
        assertTrue((seconds == 120 && interval == 60) || (seconds == 28800 && interval == 600));
        Activity activity = Bench.foreground(true);
        Bench.environment();
        assertTrue(RustCore.isAvailable());
        boolean diagnostics = RustCore.DIAGNOSTICS;
        var saver = LogSaver.getInstance();
        var power = (PowerManager) Bench.app.getSystemService(Context.POWER_SERVICE);
        var wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TouchTool:business");
        wake.acquire((seconds + 180L) * 1000L);
        JSONObject finalState;
        try {
            RustCore.DIAGNOSTICS = true;
            EngineOptions.configure(true);
            saver.configureFastDetail(true, true);
            try (Panel panel = new Panel(activity); BusinessScreen screen = BusinessScreen.open();
                 BusinessTasks tasks = new BusinessTasks(screen)) {
                displayId = screen.displayId();
                assertTrue(displayId > 0);
                assertEquals(0, screen.sequence());
                assertTrue(panel.visible());
                start = SystemClock.elapsedRealtime();
                Bench.emit(row("start", 0, tasks.snapshot(), true).put("fixture", "business-v1"));
                for (int target = 60; target <= seconds; target += 60) {
                    minute(tasks, screen, panel, target);
                    if (target % interval == 0) {
                        checkpoint(tasks.stop(), target, target / interval, panel, false);
                        checkpoint(tasks.restart(), target, target / interval, panel, true);
                    }
                }
                finalState = tasks.stop();
                assertTrue(finalState.getBoolean("stopVerified"));
                assertFalse(finalState.getBoolean("running"));
                assertEquals(0, finalState.getLong("pending"));
            }
        } finally {
            try {
                saver.configureFastDetail(false, false);
            } finally {
                EngineOptions.configure(false);
                RustCore.DIAGNOSTICS = diagnostics;
                if (wake.isHeld()) wake.release();
            }
        }
        assertNull(activity.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(displayId));
        displayId = -1;
        assertEquals(0, RustCore.activeHandles());
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        Bench.emit(row("finish", seconds, finalState, false));
    }

    // 每轮同时核验动作与页面进度。不同引擎和回退原因不合并。
    private void minute(BusinessTasks tasks, BusinessScreen screen, Panel panel, int target) throws Exception {
        long[] counts = new long[INPUT.length];
        JSONArray durations = new JSONArray();
        JSONObject paths = new JSONObject();
        while (SystemClock.elapsedRealtime() - start < target * 1000L) {
            long before = SystemClock.elapsedRealtime();
            JSONObject cycle = tasks.cycle(cycles + 1);
            durations.put(Math.max(1L, SystemClock.elapsedRealtime() - before));
            cycles++;
            assertEquals(cycles * 2, screen.sequence());
            assertEquals(displayId, screen.displayId());
            assertEquals(0, cycle.getLong("errors"));
            assertEquals(0, cycle.getLong("lost"));
            for (int i = 0; i < INPUT.length; i++) {
                long value = cycle.getLong(INPUT[i]);
                if (INPUT[i].equals("logs")) assertTrue(value > 0);
                else assertEquals(INPUT[i], i == 8 ? 2 : i == 11 ? 0 : 1, value);
                counts[i] += value;
            }
            for (String key : new String[]{"visionPath", "dataPath", "visionFallback", "dataFallback"}) {
                String label = key + "=" + cycle.getString(key);
                paths.put(label, paths.optLong(label) + 1);
            }
        }
        assertTrue(durations.length() > 0);
        JSONObject sample = row("minute", target, tasks.snapshot(), panel.visible())
                .put("cycleMs", durations).put("paths", paths);
        for (int i = 0; i < OUTPUT.length; i++) sample.put(OUTPUT[i], counts[i]);
        Bench.emit(sample);
    }

    // 停止和重启均在同一进程中，保留两个独立的资源快照。
    private void checkpoint(JSONObject state, int target, int number, Panel panel, boolean running) throws Exception {
        assertEquals(running, state.getBoolean("running"));
        assertTrue(state.getBoolean(running ? "restartVerified" : "stopVerified"));
        Bench.emit(row(running ? "restart" : "stop", target, state, panel.visible())
                .put("restartNo", number).put("verified", true));
    }

    private JSONObject row(String kind, int target, JSONObject state, boolean overlay) throws Exception {
        assertEquals(displayId > 0, overlay);
        assertEquals(0, state.getLong("errors"));
        assertEquals(0, state.getLong("lost"));
        return new JSONObject().put("kind", kind).put("pid", Process.myPid()).put("targetSec", target)
                .put("elapsedMs", target == 0 ? 0L : SystemClock.elapsedRealtime() - start)
                .put("cycles", cycles).put("resources", SoakSample.capture()).put("displayId", displayId)
                .put("ocrBackend", state.getString("ocrBackend")).put("overlay", overlay).put("overlayType", "applicationPanel")
                .put("running", state.getBoolean("running")).put("pending", state.getLong("pending"))
                .put("lost", state.getLong("lost")).put("issues", state.getLong("errors"));
    }
}
