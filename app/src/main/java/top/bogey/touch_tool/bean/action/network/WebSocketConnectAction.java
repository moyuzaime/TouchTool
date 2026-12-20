package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.WebSocketUtil;

// WebSocket 连接：同名连接在该次任务运行内共用，任务结束时自动释放
public class WebSocketConnectAction extends ExecuteAction {
    private final transient Pin namePin = new Pin(new PinString("default"), R.string.ws_action_name);
    private final transient Pin urlPin = new Pin(new PinSingleLineString(), R.string.ws_action_url);
    private final transient Pin headerPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.ws_action_header, false, false, true);
    private final transient Pin timeoutPin = new Pin(new PinInteger(10), R.string.ws_action_timeout, false, false, true);
    private final transient Pin retryPin = new Pin(new PinInteger(0), R.string.ws_action_retry, false, false, true);
    private final transient Pin successPin = new Pin(new PinBoolean(), R.string.ws_action_success, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public WebSocketConnectAction() {
        super(ActionType.WS_CONNECT);
        addPins(namePin, urlPin, headerPin, timeoutPin, retryPin, successPin, elsePin);
    }

    public WebSocketConnectAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(namePin, urlPin, headerPin, timeoutPin, retryPin, successPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString name = getPinValue(runnable, namePin);
        PinSingleLineString url = getPinValue(runnable, urlPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinInteger retry = getPinValue(runnable, retryPin);

        Map<String, String> headers = new HashMap<>();
        PinMap headerMap = getPinValue(runnable, headerPin);
        for (Map.Entry<PinObject, PinObject> entry : headerMap.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            headers.put(entry.getKey().toString(), entry.getValue().toString());
        }

        successPin.getValue(PinBoolean.class).setValue(false);

        String address = url.getValue();
        if (address == null || address.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.ws_action_error, "地址为空"));
            executeNext(runnable, elsePin);
            return;
        }

        String key = WebSocketUtil.connectionKey(runnable, name.getValue());
        int maxRetry = Math.max(retry.intValue(), 0);
        long timeoutMs = Math.max(timeout.intValue(), 1) * 1000L;
        for (long i = 0; i <= maxRetry; i++) {
            if (runnable.isCurrentInterrupt()) return;
            WebSocketUtil.Connection connection = WebSocketUtil.open(key, address, headers);
            boolean connected = false;
            try {
                long deadline = android.os.SystemClock.uptimeMillis() + timeoutMs;
                while (!connection.isOpen() && connection.getError() == null && connection.getCloseCode() == 0
                        && !runnable.isCurrentInterrupt() && android.os.SystemClock.uptimeMillis() < deadline) {
                    runnable.sleep(50);
                }
                if (runnable.isCurrentInterrupt()) return;
                if (connection.isOpen()) {
                    connection.watchFinish(runnable.getRunId());
                    successPin.getValue(PinBoolean.class).setValue(true);
                    connected = true;
                    break;
                }
                runnable.addLog(MainApplication.getInstance().getString(R.string.ws_action_error,
                        connection.getError() == null ? "连接超时" : connection.getError()));
            } finally {
                if (!connected) WebSocketUtil.discard(connection);
            }
        }
        executeNext(runnable, successPin.getValue(PinBoolean.class).getValue() ? outPin : elsePin);
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        String url = urlPin.getValue(PinSingleLineString.class).getValue();
        if (url != null && !url.isEmpty() && !url.startsWith("ws://") && !url.startsWith("wss://")) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.ws_action_url_invalid);
        }
    }
}
