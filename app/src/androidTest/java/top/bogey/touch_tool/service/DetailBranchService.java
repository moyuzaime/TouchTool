package top.bogey.touch_tool.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.task.Task;

/** 在测试进程代替系统服务提交任务，沿用生产分支日志的挂载和收尾。 */
public final class DetailBranchService extends MainAccessibilityService implements AutoCloseable {
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final List<TaskRunnable> pending = new ArrayList<>();

    private final BiFunction<Task, StartAction, TaskRunnable> create;

    public DetailBranchService() {
        this(TaskRunnable::new);
    }

    // 回放测试仅替换观测分支，沿用原有分支挂载、线程池和完成监听。
    public DetailBranchService(BiFunction<Task, StartAction, TaskRunnable> create) {
        this.create = create;
    }

    @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
        TaskRunnable branch = create.apply(task, start);
        branch.setRoot(parent);
        branch.addListener(listener);
        branch.prepareBranchLog(parent);
        pending.add(branch);
        branch.setFuture(pool.submit(branch));
        return branch;
    }

    // 确认所有异步日志完成后再读取。
    @Override public void close() throws Exception {
        pool.shutdown();
        if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
            pool.shutdownNow();
            throw new AssertionError("分支未退出");
        }
        if (pending.size() != 2) throw new AssertionError("提交分支数异常 " + pending.size());
        for (TaskRunnable branch : pending) {
            if (!branch.isFinished() || branch.isStopped()) throw new AssertionError("分支未正常完成");
        }
    }
}
