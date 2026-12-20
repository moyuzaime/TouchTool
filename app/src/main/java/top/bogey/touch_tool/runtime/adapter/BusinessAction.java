package top.bogey.touch_tool.runtime.adapter;

import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.service.TaskRunnable;

/** 同步业务出口。由当前运行线程调用，业务执行一次并交还控制，不再推进后续卡片。 */
public interface BusinessAction {
    Pin perform(TaskRunnable runnable);

    // Java 路径沿用当前业务步。控制帧和顺序 VM 额外传入各自的帧号与步号。
    default Pin dispatch(TaskRunnable run) {
        return dispatch(run, 0, run.getProgress());
    }

    // 业务提交和回执消费分开。调用失败不重放，停止后也不再把出口交给执行器。
    default Pin dispatch(TaskRunnable run, long frame, long step) {
        ExecuteAction action = (ExecuteAction) this;
        AdapterRequest<Pin> request = run.beginBusiness(action, frame, step);
        if (request == null) return null;
        boolean unknown = true;
        try (request) {
            Pin out = perform(run);
            if (out != action.getOutPin()
                    && (ActionAdapters.find(action) != ActionAdapters.DISPLAY || out != action.getPins().get(5)))
                throw new IllegalStateException("业务出口无效 action=" + action.getId());
            unknown = false;
            if (!request.complete(request.key(), out)) return null;
            return run.consumeBusiness(request);
        } finally {
            run.finishBusiness(request, unknown);
        }
    }
}
