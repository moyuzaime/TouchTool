package top.bogey.touch_tool.service.display;

import android.graphics.Bitmap;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppLog;

// 任务录制（C4）：低成本 JPEG 序列 + 时间戳清单，与任务日志对齐时间轴；默认关闭，录制目录在应用缓存。
// 使用 ImageReader 帧（不抢 Surface），所以可以和预览同时开；窗口化模式（A6）下不录制。
public final class DisplayRecorder {
    private static final String TAG = "虚拟屏";
    private static final long INTERVAL_MS = 500;
    private static final int JPEG_QUALITY = 80;

    private final TaskRunnable runnable;
    private final Object consumerToken = new Object();
    private volatile boolean running;
    private Thread thread;
    private File directory;
    private FileWriter timeline;

    public DisplayRecorder(TaskRunnable runnable) {
        this.runnable = runnable;
    }

    public boolean isRunning() {
        return running;
    }

    public File getDirectory() {
        return directory;
    }

    public void start() {
        if (running) return;
        int displayId = runnable.getDisplayId();
        if (displayId == android.view.Display.DEFAULT_DISPLAY) return;
        try {
            // 优先写应用外部目录（可直接用文件管理器/adb pull 取），不可用时退回内部缓存
            File base = MainApplication.getInstance().getExternalFilesDir("display_record");
            if (base == null) base = new File(MainApplication.getInstance().getCacheDir(), "display_record");
            String name = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
            directory = new File(base, runnable.getRunId().replaceAll("[^0-9A-Za-z_\\-]", "_") + "_" + name);
            if (!directory.mkdirs()) {
                AppLog.e(TAG, "创建录制目录失败：" + directory);
                return;
            }
            timeline = new FileWriter(new File(directory, "timeline.jsonl"), true);
            // 录制是帧消费者：持有期间才拷贝整帧（C1）
            runnable.addFrameConsumer(consumerToken);
            running = true;
            thread = new Thread(this::loop, "display-recorder");
            thread.setDaemon(true);
            thread.start();
            AppLog.d(TAG, "开始录制虚拟屏：" + directory);
        } catch (Throwable e) {
            AppLog.e(TAG, "开始录制虚拟屏失败", e);
            stop();
        }
    }

    private void loop() {
        long startedAt = System.currentTimeMillis();
        int index = 0;
        while (running) {
            long frameTime = System.currentTimeMillis();
            try {
                Bitmap bitmap = runnable.getPreviewFrame();
                if (bitmap != null && !bitmap.isRecycled()) {
                    File file = new File(directory, String.format(Locale.ROOT, "frame_%05d.jpg", index));
                    try (FileOutputStream output = new FileOutputStream(file)) {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output);
                    } finally {
                        bitmap.recycle();
                    }
                    if (timeline != null) {
                        JSONObject object = new JSONObject();
                        object.put("frame", file.getName());
                        object.put("wallTime", frameTime);
                        object.put("offsetMs", frameTime - startedAt);
                        object.put("displayId", runnable.getDisplayId());
                        timeline.write(object.toString());
                        timeline.write('\n');
                        timeline.flush();
                    }
                    index++;
                }
            } catch (Throwable e) {
                AppLog.e(TAG, "录制帧失败", e);
            }
            try {
                Thread.sleep(INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    public void stop() {
        running = false;
        Thread current = thread;
        thread = null;
        if (current != null) current.interrupt();
        runnable.removeFrameConsumer(consumerToken);
        if (timeline != null) {
            try {
                timeline.close();
            } catch (IOException ignored) {
            }
            timeline = null;
        }
        if (directory != null) AppLog.d(TAG, "录制结束：" + directory);
    }
}
