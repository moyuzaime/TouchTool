package top.bogey.touch_tool.bean.save.log;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;

public class LogSaver {
    // 两个引擎分别验收，用户的详细日志设置不受影响。
    public static volatile boolean FAST_DETAIL_LOG;
    public static volatile boolean FAST_RUST_DETAIL_LOG;

    // 类初始化保证单例发布。每条通知无需再次进入全局监视器。
    private static final class Holder {
        static final LogSaver INSTANCE = new LogSaver();
    }

    public static LogSaver getInstance() {
        return Holder.INSTANCE;
    }

    private final static String LOG_DIR = MainApplication.getInstance().getCacheDir().getAbsolutePath() + "/" + AppUtil.LOG_DIR_NAME;
    private final Map<String, LogSave> saves = new ConcurrentHashMap<>();
    // 新日志可能由分支线程写入，监听集合要并发安全
    private final Set<LogSaveListener> listeners = Collections.newSetFromMap(new ConcurrentHashMap<>());

    // 业务通知逐个交付。重复出现的存储、快照及监听故障按阶段计数，诊断只记录次数和类型。
    enum Failure {
        OPEN("打开日志失败"), APPEND("追加日志失败"), FINISH("更新日志失败"),
        CLEAR("清空日志失败"), LISTENER("日志通知失败");

        final String label;

        Failure(String label) {
            this.label = label;
        }
    }

    private final AtomicLongArray errors = new AtomicLongArray(Failure.values().length);

    long failureCount(Failure stage) {
        return errors.get(stage.ordinal());
    }

    // 每阶段第 1、2、4、8… 次诊断。禁止携带任务名、异常文本、针脚或正文。
    private void report(Failure stage, RuntimeException error) {
        long count = errors.incrementAndGet(stage.ordinal());
        if ((count & (count - 1)) != 0) return;
        String type = error.getClass().getSimpleName();
        if (type.length() > 80) type = "RuntimeException";
        AppLog.e("任务日志", stage.label + " 累计 " + count + " 次 " + type);
    }

    public LogSave getLogSave(String key) {
        return saves.computeIfAbsent(key, k -> new LogSave(key, LOG_DIR));
    }

    // 打开存储失败也只影响本次日志，不能阻断任务、分支收尾或后续重新打开。
    private LogSave openForWrite(String key) {
        try {
            return getLogSave(key);
        } catch (RuntimeException e) {
            report(Failure.OPEN, e);
            return null;
        }
    }

    // 预定触发等服务消息独立显示在根层。
    public void addMessage(String key, String message) {
        append(key, new LogInfo(new NormalLog(message)), null, false);
    }

    // 普通日志、计算结果和动作开始共用一个追加入口。
    public void append(String key, LogInfo log, LogInfo parent, boolean executing) {
        LogSave save = openForWrite(key);
        if (save == null) return;
        try {
            if (save.append(log, parent, executing)) notifyChanged(save);
        } catch (RuntimeException e) {
            // 针脚快照异常不能阻断当前动作或分支提交。
            report(Failure.APPEND, e);
        }
    }

    public void finish(String key, LogInfo log) {
        LogSave save = openForWrite(key);
        if (save == null) return;
        try {
            if (!save.finish(log)) return;
        } catch (RuntimeException e) {
            // 即使最终快照写入失败，也要刷新执行状态并继续分支收尾。
            report(Failure.FINISH, e);
        }
        notifyChanged(save);
    }

    public void clearLog(String key) {
        LogSave save = openForWrite(key);
        if (save == null) return;
        try {
            save.clearLog();
        } catch (RuntimeException e) {
            // 运行节点和代次已清空，仍要通知观察者重读磁盘实际状态。
            report(Failure.CLEAR, e);
        }
        notifyChanged(save);
    }

    // 切换实现前排空已接收记录。运行中节点仍按入栈时的格式完成。
    public void configureFastDetail(boolean java, boolean rust) {
        FAST_DETAIL_LOG = java;
        FAST_RUST_DETAIL_LOG = rust;
        for (LogSave save : saves.values()) save.drain();
    }

    // 只通知数据变化，悬浮窗按批读取当前快照。
    private void notifyChanged(LogSave save) {
        DetailTrace trace = DetailTrace.active;
        if (trace == null && listeners.isEmpty()) return;
        long start = trace == null ? 0 : System.nanoTime();
        for (LogSaveListener listener : listeners) {
            try {
                listener.onLogsChanged(save);
            } catch (RuntimeException e) {
                // 单个观察者故障不能阻断其余交付，也不重放已通知的回调。
                report(Failure.LISTENER, e);
            }
        }
        if (trace != null) trace.add(trace.notifyUi, start);
    }

    public void addListener(LogSaveListener listener) {
        listeners.add(listener);
    }

    public void removeListener(LogSaveListener listener) {
        listeners.remove(listener);
    }
}
