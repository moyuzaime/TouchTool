package top.bogey.touch_tool.bean.action.logic;

import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.Set;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.tree.NodeFilter;
import top.bogey.touch_tool.utils.tree.NodeFilters;
import top.bogey.touch_tool.utils.tree.NodeSearchUtil;

// 阻塞式等待控件：出现/消失/界面稳定，超时走「未达成」
public class WaitNodeAction extends ExecuteAction {
    private final transient Pin modePin = new NotLinkAblePin(new PinSingleSelect(R.array.node_wait_mode), R.string.wait_node_action_mode);
    private final transient Pin textPin = new Pin(new PinString(), R.string.find_node_filter_text, false, false, true);
    private final transient Pin descPin = new Pin(new PinString(), R.string.find_node_filter_desc, false, false, true);
    private final transient Pin idPin = new Pin(new PinString(), R.string.find_node_filter_id, false, false, true);
    private final transient Pin classPin = new Pin(new PinString(), R.string.find_node_filter_class, false, false, true);
    private final transient Pin flagsPin = new Pin(new PinMultiSelect(new PinInteger()), R.string.find_node_filter_flags, false, false, true);
    private final transient Pin areaPin = new Pin(new PinArea(), R.string.pin_area, false, false, true);
    private final transient Pin timeoutPin = new Pin(new PinInteger(10), R.string.wait_node_action_timeout, false, false, true);
    private final transient Pin intervalPin = new Pin(new PinInteger(300), R.string.wait_node_action_interval, false, false, true);
    private final transient Pin nodePin = new Pin(new PinNode(), R.string.pin_node, true);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.wait_node_action_result, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public WaitNodeAction() {
        super(ActionType.WAIT_NODE);
        addPins(modePin, textPin, descPin, idPin, classPin, flagsPin, areaPin, timeoutPin, intervalPin, nodePin, resultPin, elsePin);
        initFlagSelection();
    }

    public WaitNodeAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(modePin, textPin, descPin, idPin, classPin, flagsPin, areaPin, timeoutPin, intervalPin, nodePin, resultPin, elsePin);
        initFlagSelection();
    }

    private void initFlagSelection() {
        PinMultiSelect multiSelect = flagsPin.getValue(PinMultiSelect.class);
        multiSelect.resetSelectObjects();
        String[] names = MainApplication.getInstance().getResources().getStringArray(R.array.node_filter_flags);
        for (int i = 0; i < names.length; i++) {
            multiSelect.addSelectObject(new PinMultiSelect.MultiSelectObject(names[i], "", i));
        }
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect mode = modePin.getValue();
        PinArea area = getPinValue(runnable, areaPin);

        Set<Integer> flags = new HashSet<>();
        PinList flagList = flagsPin.getValue(PinList.class);
        for (PinObject object : flagList) {
            if (object instanceof PinNumber<?> number) flags.add(number.intValue());
        }

        NodeFilter filter = NodeFilters.and(
                NodeFilters.text(getPinValue(runnable, textPin).toString()),
                NodeFilters.desc(getPinValue(runnable, descPin).toString()),
                NodeFilters.id(getPinValue(runnable, idPin).toString()),
                NodeFilters.clazz(getPinValue(runnable, classPin).toString()),
                NodeFilters.flags(flags),
                NodeFilters.area(area.getValue())
        );

        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinInteger interval = getPinValue(runnable, intervalPin);
        long deadline = System.currentTimeMillis() + Math.max(timeout.intValue(), 0) * 1000L;
        int waitInterval = Math.max(interval.intValue(), 50);

        NodeInfo found = null;
        boolean result = false;
        long lastFingerprint = NodeSearchUtil.fingerprint();

        while (true) {
            if (runnable.isCurrentInterrupt()) return;

            if (mode.getIndex() == 2) {
                // 界面稳定：内容指纹连续两次一致
                long current = NodeSearchUtil.fingerprint();
                if (current == lastFingerprint) {
                    result = true;
                    break;
                }
                lastFingerprint = current;
            } else {
                found = NodeSearchUtil.findFirstVerified(filter, false, 0, 1);
                if (mode.getIndex() == 0 && found != null) {
                    result = true;
                    break;
                }
                if (mode.getIndex() == 1 && found == null) {
                    result = true;
                    break;
                }
            }

            if (System.currentTimeMillis() >= deadline) break;
            runnable.sleep(waitInterval);
        }

        // 稳定模式没有具体节点，只输出布尔
        if (found != null) nodePin.setValue(new PinNode(found));
        resultPin.getValue(PinBoolean.class).setValue(result);
        executeNext(runnable, result ? outPin : elsePin);
    }
}
