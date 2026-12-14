package top.bogey.touch_tool.service.display;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.audio.AppMuter;

// 单屏池的音频操作按发生顺序串行执行，预览与无障碍回调无需等待特权命令。
final class DisplayAudio {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "display-audio"));
    private final Set<String> packages = new HashSet<>();
    private boolean running;
    private boolean previewing;

    // 只在任务持有控制权期间接管声音，留池的空闲屏不接管。
    synchronized void begin() {
        running = true;
    }

    // 启动前等待静音落地，避免自动播放先漏出一段声音。
    boolean prepare(String name) {
        Future<?> command;
        synchronized (this) {
            if (!running || name == null || name.isEmpty() || !packages.add(name)) return false;
            if (previewing) return true;
            command = WORKER.submit(() -> AppMuter.mute(name));
        }
        try {
            command.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            AppLog.e("虚拟屏", "启动前设置声音失败", e);
        }
        return true;
    }

    // 屏内跳转或迁移完成后接管新包，重复窗口事件不累加引用。
    synchronized void track(String name) {
        if (running && name != null && !name.isEmpty() && packages.add(name) && !previewing) {
            WORKER.execute(() -> AppMuter.mute(name));
        }
    }

    // 包已返回主屏，后续关闭预览也不能再次静音它。
    synchronized void forget(String name) {
        if (packages.remove(name)) WORKER.execute(() -> AppMuter.restore(name));
    }

    // 只在首个预览打开、最后一个预览关闭时切换。
    synchronized void preview(boolean visible) {
        if (previewing == visible) return;
        previewing = visible;
        for (String name : packages) {
            if (visible) WORKER.execute(() -> AppMuter.restore(name));
            else WORKER.execute(() -> AppMuter.mute(name));
        }
    }

    // 归还、作废与销毁可以重复发生。
    synchronized void end() {
        running = false;
        for (String name : packages) WORKER.execute(() -> AppMuter.restore(name));
        packages.clear();
    }
}
