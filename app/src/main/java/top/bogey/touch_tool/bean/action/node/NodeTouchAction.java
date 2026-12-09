package top.bogey.touch_tool.bean.action.node;

import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;

import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.gesture.GesturePacing;

public class NodeTouchAction extends ExecuteAction {
    private final transient Pin nodePin = new Pin(new PinNode(), R.string.pin_node);
    private final transient Pin ltPin = new Pin(new PinBoolean(), R.string.node_touch_action_long);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);
    private final transient Pin precisePin = new Pin(new PinBoolean(), R.string.node_touch_action_precise);
    private final transient Pin longTimePin = new Pin(new PinValueArea(1000, 1000), R.string.node_touch_action_long_time, false, false, true);

    public NodeTouchAction() {
        super(ActionType.NODE_TOUCH);
        addPins(nodePin, ltPin, elsePin, precisePin, longTimePin);
    }

    public NodeTouchAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(nodePin, ltPin, elsePin, precisePin, longTimePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinNode node = getPinValue(runnable, nodePin);
        if (node != null) {
            PinBoolean longTouch = getPinValue(runnable, ltPin);
            PinBoolean precise = getPinValue(runnable, precisePin);
            NodeInfo nodeInfo = node.getNodeInfo();
            if (nodeInfo != null) {
                // 精确模式直接点自身，否则取最近可用父控件
                NodeInfo targetInfo = precise.getValue() ? nodeInfo : nodeInfo.findUsableParent();
                AccessibilityNodeInfo targetNode = targetInfo != null ? targetInfo.node : null;
                if (targetNode != null) {
                    if (longTouch.getValue()) {
                        PinValueArea longTime = getPinValue(runnable, longTimePin);
                        int longTimeValue = longTime.getRandomValue();
                        if (longTimeValue > 0) {
                            // 按住目标控件中心持续 longTime 毫秒（落点/时长做拟人化）
                            GesturePacing.beforeGesture(runnable);
                            android.graphics.Point paced = GesturePacing.offsetInRect(targetInfo.area, 12);
                            int x = paced.x;
                            int y = paced.y;
                            int pressTime = GesturePacing.pressDuration(longTimeValue);
                            Path path = new Path();
                            path.moveTo(x, y);
                            path.lineTo(x + 1, y);
                            GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, pressTime);

                            AtomicBoolean pause = new AtomicBoolean(true);
                            AtomicBoolean success = new AtomicBoolean(false);
                            MainAccessibilityService service = MainApplication.getInstance().getService();
                            if (service != null) {
                                // 长按手势要下发到任务所在屏
                                service.runGesture(runnable.requireDisplay(), Collections.singleton(stroke), result -> {
                                    success.set(result);
                                    pause.set(false);
                                    runnable.resume();
                                });
                            } else {
                                pause.set(false);
                            }
                            if (pause.get()) runnable.await();
                            // 无障碍长按失败：虚拟屏上用特权通道按坐标补一次
                            if (!success.get() && runnable.getDisplayId() != Display.DEFAULT_DISPLAY
                                    && runnable.injectDisplayLongPress(x, y, pressTime).ok) {
                                executeNext(runnable, outPin);
                                return;
                            }
                            if (success.get()) {
                                executeNext(runnable, outPin);
                                return;
                            }
                        } else {
                            if (targetNode.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                                executeNext(runnable, outPin);
                                return;
                            }
                        }
                    } else {
                        GesturePacing.beforeGesture(runnable);
                        if (targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            executeNext(runnable, outPin);
                            return;
                        }
                    }
                }
            }
        }
        executeNext(runnable, elsePin);
    }

    public Pin getNodePin() {
        return nodePin;
    }
}
