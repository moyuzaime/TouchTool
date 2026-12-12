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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppLog;

// 任务录制（C4）：低成本 JPEG 序列 + 时间戳清单，与任务日志对齐时间轴；默认关闭，录制目录在应用外部缓存。
// 取帧走 DisplaySession 的帧监听（系统最高帧率），有界队列吸收编码跟不上产生的积压，队列满时丢最旧一帧。
public final class DisplayRecorder {
    private static final String TAG = "虚拟屏";
    // 队列容量：编码 3200×1440 的 JPEG 一帧约 20~40ms，4 帧足够吸收短时抖动
    private static final int QUEUE_CAPACITY = 4;
    private static final int JPEG_QUALITY = 80;

    private final TaskRunnable runnable;
    private final LinkedBlockingQueue<Bitmap> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final DisplaySession.FrameListener frameListener = this::onFrame;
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
            // 录制是帧消费者：帧监听按系统最高帧率收帧，编码在录制线程做
            runnable.addFrameListener(frameListener);
            runnable.setMaxFps(0);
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

    // 收帧线程回调：只拷贝一帧入队，编码/写盘放到录制线程，避免堵住 ImageReader 的收帧
    private void onFrame(Bitmap frame, int version) {
        if (!running || frame == null || frame.isRecycled()) return;
        Bitmap copy = frame.copy(Bitmap.Config.ARGB_8888, false);
        if (copy == null) return;
        if (!queue.offer(copy)) {
            Bitmap old = queue.poll();
            if (old != null && !old.isRecycled()) old.recycle();
            queue.offer(copy);
        }
    }

    private void loop() {
        int index = 0;
        while (running) {
            Bitmap bitmap;
            try {
                bitmap = queue.poll(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                return;
            }
            if (bitmap == null) continue;
            long frameTime = System.currentTimeMillis();
            try {
                File file = new File(directory, String.format(Locale.ROOT, "frame_%05d.jpg", index));
                try (FileOutputStream output = new FileOutputStream(file)) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output);
                }
                if (timeline != null) {
                    JSONObject object = new JSONObject();
                    object.put("frame", file.getName());
                    object.put("wallTime", frameTime);
                    object.put("displayId", runnable.getDisplayId());
                    timeline.write(object.toString());
                    timeline.write('\n');
                    timeline.flush();
                }
                index++;
            } catch (Throwable e) {
                AppLog.e(TAG, "录制帧失败", e);
            } finally {
                if (!bitmap.isRecycled()) bitmap.recycle();
            }
        }
    }

    public void stop() {
        running = false;
        Thread current = thread;
        thread = null;
        if (current != null) current.interrupt();
        runnable.removeFrameListener(frameListener);
        runnable.setMaxFps(0);
        Bitmap leftover;
        while ((leftover = queue.poll()) != null) {
            if (!leftover.isRecycled()) leftover.recycle();
        }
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
