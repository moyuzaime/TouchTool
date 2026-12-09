package top.bogey.touch_tool.bean.action;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardFactory;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

// 全部卡片挂载冒烟：236 种动作逐一在真机上物化成蓝图卡片视图，检查布局/针脚控件反射不崩
@RunWith(AndroidJUnit4.class)
public class AllCardsMountDeviceTest {
    // 与 ActionInfoContractTest 同一份非卡片动作豁免表
    private static final Set<ActionType> NON_CARD_TYPES = Set.of(
            ActionType.INNER_START,
            ActionType.GET_VARIABLE,
            ActionType.SET_VARIABLE,
            ActionType.GET_OR_SET_VARIABLE
    );

    @Test
    public void everyCardMountsOnDevice() {
        assertNotNull(ApplicationProvider.getApplicationContext());
        assertNotNull(MainApplication.getInstance());
        List<String> problems = new ArrayList<>();

        // 卡片构造里有动画/RecyclerView，必须在有 Looper 的主线程建卡，否则会抛「Animators may only be run on Looper threads」
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = new ContextThemeWrapper(MainApplication.getInstance(), R.style.Theme_TouchTool);
            Task task = new Task();
            task.setTitle("all-cards-mount-test");
            CardFactory factory = new CardFactory();

            for (ActionType type : ActionType.values()) {
                if (NON_CARD_TYPES.contains(type)) continue;
                ActionInfo info = ActionInfo.getActionInfo(type);
                if (info == null) {
                    problems.add(type + " 未注册 ActionInfo");
                    continue;
                }
                Action action = info.getAction();
                if (action == null) {
                    problems.add(type + " 实例化为 null");
                    continue;
                }
                task.addAction(action);
                try {
                    ActionCard card = factory.create(context, task, action);
                    if (card == null) problems.add(type + " 建卡返回 null");
                } catch (Throwable e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    problems.add(type + " 建卡异常：" + cause.getClass().getSimpleName() + " " + cause.getMessage());
                }
            }
        });

        assertTrue(problems.toString(), problems.isEmpty());
    }
}
