package top.bogey.touch_tool.ui.blueprint;

import android.content.Context;
import android.os.Trace;

import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/** 单卡物化：缓存 Card 构造器，未来占位卡/懒针脚物化策略也换在这里 */
public final class CardFactory {
    private final Map<Class<? extends ActionCard>, Constructor<? extends ActionCard>> ctorCache = new HashMap<>();

    public ActionCard create(Context context, Task task, Action action) {
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        if (info == null) {
            throw new IllegalStateException("未注册的动作类型，缺少 ActionInfo：type = "
                    + action.getType() + ", class = " + action.getClass().getName());
        }
        try {
            Constructor<? extends ActionCard> ctor = ctorCache.get(info.getCardClass());
            if (ctor == null) {
                ctor = info.getCardClass().getConstructor(Context.class, Task.class, Action.class);
                ctorCache.put(info.getCardClass(), ctor);
            }
            Trace.beginSection("card.create");              // Step 0 打点：单卡物化
            try {
                return ctor.newInstance(context, task, action);
            } finally {
                Trace.endSection();
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
