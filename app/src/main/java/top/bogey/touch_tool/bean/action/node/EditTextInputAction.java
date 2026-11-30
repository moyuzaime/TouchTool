package top.bogey.touch_tool.bean.action.node;

import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.ShowAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

public class EditTextInputAction extends ExecuteAction {
    private final transient Pin nodePin = new Pin(new PinNode(), R.string.edit_text_input_action_edit_text, false, false, true);
    private final transient Pin contentPin = new Pin(new PinString(), R.string.pin_string);
    private final transient Pin appendPin = new Pin(new PinBoolean(), R.string.edit_text_input_action_append, false, false, true);
    private final transient Pin enterPin = new EnterShowablePin(new PinBoolean(), R.string.edit_text_input_action_enter, false, false, true);
    private final transient Pin verifyPin = new Pin(new PinBoolean(true), R.string.edit_text_input_action_verify, false, false, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public EditTextInputAction() {
        super(ActionType.EDITTEXT_INPUT);
        addPins(nodePin, contentPin, appendPin, enterPin, verifyPin, elsePin);
    }

    public EditTextInputAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(nodePin, contentPin, appendPin, enterPin, verifyPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        NodeInfo nodeInfo = null;
        if (nodePin.isLinked()) {
            PinNode node = getPinValue(runnable, nodePin);
            nodeInfo = node.getNodeInfo();
        } else {
            for (NodeInfo window : NodeInfo.getWindows()) {
                NodeInfo child = window.findChild(EditText.class.getName());
                if (child != null) {
                    nodeInfo = child;
                    break;
                }
            }
        }
        PinObject content = getPinValue(runnable, contentPin);
        PinBoolean append = getPinValue(runnable, appendPin);
        PinBoolean enter = getPinValue(runnable, enterPin);
        PinBoolean verify = getPinValue(runnable, verifyPin);

        String contentValue = content.toString();
        boolean result = false;
        if (nodeInfo != null && nodeInfo.usable && nodeInfo.node != null && nodeInfo.node.isFocusable()) {
            nodeInfo.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);

            if (append.getValue() && nodeInfo.text != null) {
                contentValue = nodeInfo.text + contentValue;
            }

            Bundle bundle = new Bundle();
            bundle.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, contentValue);
            result = nodeInfo.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle);

            // 输入后再读一次节点校验；密码框读不到明文，跳过校验
            if (result && verify.getValue() && !nodeInfo.node.isPassword()) {
                result = verifyText(nodeInfo, contentValue);
            }

            if (result && enter.getValue() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                nodeInfo.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            }
        }
        executeNext(runnable, result ? outPin : elsePin);
    }

    // 重读节点文本并比对：刷新失败或文本不一致都按失败处理
    private boolean verifyText(NodeInfo nodeInfo, String expected) {
        if (!nodeInfo.node.refresh()) return false;
        CharSequence text = nodeInfo.node.getText();
        return text != null && expected.contentEquals(text);
    }

    private static class EnterShowablePin extends ShowAblePin {
        public EnterShowablePin(PinBase value, int titleId, boolean out, boolean dynamic, boolean hide) {
            super(value, titleId, out, dynamic, hide);
        }

        @Override
        public boolean showAble(Task context) {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
        }
    }
}
