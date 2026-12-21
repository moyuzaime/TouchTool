package top.bogey.touch_tool.ui.setting;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;
import android.widget.CompoundButton;

import androidx.appcompat.app.AlertDialog;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.utils.AppLog;

public class AppLogDialogDeviceTest {
    // 在独立测试进程内生成示例，避免截图包含用户任务或历史记录。
    @Test public void controlsAndRecording() throws Exception {
        var inst = InstrumentationRegistry.getInstrumentation();
        Activity activity = Bench.foreground(false);
        boolean landscape = InstrumentationRegistry.getArguments().containsKey("landscape");
        int previousOrientation = activity.getRequestedOrientation();
        boolean enabled = AppLog.isRecording();
        boolean events = SettingSaver.APP_LOG_EVENT.get();
        AlertDialog[] dialog = new AlertDialog[1];
        boolean[] exported = {false};
        try {
            if (landscape) {
                inst.runOnMainSync(() -> activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
                Thread.sleep(1100);
                inst.waitForIdleSync();
                assertEquals(android.content.res.Configuration.ORIENTATION_LANDSCAPE,
                        activity.getResources().getConfiguration().orientation);
            }
            inst.runOnMainSync(() -> {
                AppLog.setRecording(true);
                SettingSaver.APP_LOG_EVENT.set(false);
                AppLog.clear();
                for (int i = 0; i < (landscape ? AppLog.MAX_COUNT : 3); i++) {
                    AppLog.add(AppLog.CATEGORY_ACTIVITY, activity.getPackageName(), "android.widget.FrameLayout");
                }
                dialog[0] = AppLogDialog.show(activity, () -> exported[0] = true);
            });
            inst.waitForIdleSync();
            Thread.sleep(450);
            FutureTask<Void> test = new FutureTask<>(() -> {
                AlertDialog current = dialog[0];
                View decor = current.getWindow().getDecorView();
                for (int id : new int[]{R.id.recordSwitch, R.id.eventLogSwitch, R.id.recyclerView,
                        R.id.clearButton, R.id.exportButton, R.id.closeButton}) {
                    View control = current.findViewById(id);
                    Rect visible = new Rect();
                    assertTrue(control.getResources().getResourceEntryName(id), control.getGlobalVisibleRect(visible));
                    assertEquals(control.getHeight(), visible.height());
                    assertEquals(control.getWidth(), visible.width());
                }
                if (InstrumentationRegistry.getArguments().containsKey("captureLog")) {
                    Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
                    try (var stream = new FileOutputStream(new File(activity.getExternalFilesDir(null), "app-log.png"))) {
                        decor.draw(new Canvas(bitmap));
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
                    } finally {
                        bitmap.recycle();
                    }
                }
                CompoundButton record = current.findViewById(R.id.recordSwitch);
                CompoundButton event = current.findViewById(R.id.eventLogSwitch);
                event.performClick();
                record.performClick();
                assertFalse(SettingSaver.APP_LOG_ENABLED.get());
                assertFalse(event.isEnabled());
                var old = AppLog.getLogs();
                assertFalse(old.isEmpty());
                AppLog.add(AppLog.CATEGORY_ACTIVITY, "test", "ignored");
                AppLog.d("test", "ignored");
                assertEquals(old, AppLog.getLogs());
                current.findViewById(R.id.closeButton).performClick();
                assertFalse(current.isShowing());
                dialog[0] = AppLogDialog.show(activity, () -> exported[0] = true);
                current = dialog[0];
                record = current.findViewById(R.id.recordSwitch);
                assertFalse(record.isChecked());
                current.findViewById(R.id.clearButton).performClick();
                assertTrue(AppLog.getLogs().isEmpty());
                record.performClick();
                assertTrue(current.findViewById(R.id.eventLogSwitch).isEnabled());
                assertTrue(SettingSaver.APP_LOG_EVENT.get());
                AppLog.add(AppLog.CATEGORY_ACTIVITY, "test", "resumed");
                assertFalse(AppLog.getLogs().isEmpty());
                current.findViewById(R.id.exportButton).performClick();
                assertTrue(exported[0]);
                return null;
            });
            inst.runOnMainSync(test);
            test.get();
        } finally {
            inst.runOnMainSync(() -> {
                if (dialog[0] != null) dialog[0].dismiss();
                SettingSaver.APP_LOG_EVENT.set(events);
                SettingSaver.APP_LOG_ENABLED.set(enabled);
                AppLog.setRecording(enabled);
                if (landscape) activity.setRequestedOrientation(previousOrientation);
            });
        }
    }
}
