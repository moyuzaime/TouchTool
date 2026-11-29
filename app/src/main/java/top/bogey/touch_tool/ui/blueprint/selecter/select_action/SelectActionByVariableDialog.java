package top.bogey.touch_tool.ui.blueprint.selecter.select_action;

import android.content.Context;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.callback.ResultCallback;

/**
 * 只列变量的选择对话框：供变量针脚选「监听变量」用。
 * 点击变量时适配器返回 GetOrSetVariableAction，回调里取其 varId。
 */
public class SelectActionByVariableDialog extends SelectActionDialog {

    public SelectActionByVariableDialog(@NonNull Context context, Task task, ResultCallback<Action> callback) {
        super(context, task, callback);
    }

    @Override
    protected GroupType[] getGroupTypes() {
        return new GroupType[]{GroupType.VARIABLE};
    }
}
