package top.bogey.touch_tool.runtime.adapter;

import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.service.TaskRunnable;

/** 单步业务出口。由当前运行线程调用，业务执行一次并交还控制，不再推进后续卡片。 */
public interface BusinessAction {
    Pin perform(TaskRunnable runnable);

    // Java 路径沿用当前业务步。控制帧和顺序 VM 额外传入各自的帧号与步号。
    default Pin dispatch(TaskRunnable run) {
        return dispatch(run, 0, run.getProgress());
    }

    // 业务提交和回执消费分开。调用失败不重放，停止后也不再把出口交给执行器。
    default Pin dispatch(TaskRunnable run, long frame, long step) {
        ExecuteAction action = (ExecuteAction) this;
        BusinessCall<?> call = run.prepareBusiness(action);
        if (call != null) return call.dispatch(run, action, frame, step);
        // 出口针脚属于当前任务副本。拒收时不回收卡片。
        AdapterRequest<Pin> request = run.beginBusiness(action, frame, step, ignored -> { }, 0, System::nanoTime);
        if (request == null) return null;
        boolean unknown = true;
        try (request) {
            Pin out = perform(run);
            checkExit(action, out);
            unknown = false;
            if (!request.complete(request.key(), out)) return null;
            return run.consumeBusiness(request);
        } finally {
            run.finishBusiness(request, unknown ? BusinessCall.Outcome.UNKNOWN
                    : request.status() == AdapterRequest.State.CONSUMED
                    ? BusinessCall.Outcome.SUCCESS : BusinessCall.Outcome.CANCELLED, 0);
        }
    }

    // 真实出口必须来自当前副本，不能拿同 ID 的旧针脚或任意地址推进。
    static void checkExit(ExecuteAction action, Pin out) {
        if (out == null || (out != action.getOutPin()
                && (ActionAdapters.find(action) != ActionAdapters.DISPLAY || out != action.getPins().get(5))))
            throw new IllegalStateException("业务出口无效 action=" + action.getId());
    }
}
