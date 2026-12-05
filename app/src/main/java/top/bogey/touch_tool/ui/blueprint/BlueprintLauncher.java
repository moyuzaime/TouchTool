package top.bogey.touch_tool.ui.blueprint;

import androidx.navigation.NavController;

import top.bogey.touch_tool.BuildConfig;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.ui.task.TaskViewDirections;

/**
 * 任务编辑入口：主版本默认进 Compose 画布，noCompose 或用户关闭入口时走经典蓝图。
 */
public final class BlueprintLauncher {

    private BlueprintLauncher() {
    }

    public static void open(NavController controller, String taskId) {
        if (BuildConfig.ENABLE_COMPOSE_BLUEPRINT && SettingSaver.COMPOSE_BLUEPRINT.get()) {
            controller.navigate(TaskViewDirections.actionTaskToCompose(taskId));
        } else {
            controller.navigate(TaskViewDirections.actionTaskToBlueprint(taskId));
        }
    }
}
