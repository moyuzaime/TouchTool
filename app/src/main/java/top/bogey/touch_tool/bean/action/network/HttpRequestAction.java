package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.HttpUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

public class HttpRequestAction extends ExecuteAction implements SyncAction {
    private final transient Pin methodPin = new Pin(new PinSingleSelect(R.array.http_method), R.string.http_request_action_method);
    private final transient Pin urlPin = new Pin(new PinSingleLineString(), R.string.http_request_action_url);
    private final transient Pin bodyPin = new Pin(new PinString(), R.string.http_request_action_body);
    private final transient Pin headerPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.http_request_action_header);
    private final transient Pin timeoutPin = new Pin(new PinInteger(30), R.string.http_request_action_timeout);
    private final transient Pin statusCodePin = new Pin(new PinInteger(), R.string.http_request_action_status_code, true);
    private final transient Pin respHeaderPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.http_request_action_resp_header, true);
    private final transient Pin respBodyPin = new Pin(new PinString(), R.string.http_request_action_resp_body, true);
    private final transient Pin ignoreSslPin = new Pin(new PinBoolean(false), R.string.http_request_action_ignore_ssl, false, false, true);
    private final transient Pin followRedirectPin = new Pin(new PinBoolean(true), R.string.http_request_action_follow_redirect, false, false, true);

    public HttpRequestAction() {
        super(ActionType.HTTP_REQUEST);
        addPins(methodPin, urlPin, bodyPin, headerPin, timeoutPin, statusCodePin, respHeaderPin, respBodyPin, ignoreSslPin, followRedirectPin);
    }

    public HttpRequestAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(methodPin, urlPin, bodyPin, headerPin, timeoutPin, statusCodePin, respHeaderPin, respBodyPin, ignoreSslPin, followRedirectPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect method = getPinValue(runnable, methodPin);
        PinString url = getPinValue(runnable, urlPin);
        PinString body = getPinValue(runnable, bodyPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinBoolean ignoreSsl = getPinValue(runnable, ignoreSslPin);
        PinBoolean followRedirect = getPinValue(runnable, followRedirectPin);

        // 请求头按 key/value 逐项取出
        Map<String, String> headers = new HashMap<>();
        PinMap headerMap = getPinValue(runnable, headerPin);
        for (Map.Entry<PinObject, PinObject> entry : headerMap.entrySet()) {
            headers.put(entry.getKey().toString(), entry.getValue().toString());
        }

        // 请求地址为空时记录错误并继续
        if (url.getValue() == null || url.getValue().isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, "请求地址为空"));
            executeNext(runnable, outPin);
            return;
        }

        AtomicReference<HttpUtil.HttpResponse> resultRef = new AtomicReference<>();
        AtomicBoolean pause = new AtomicBoolean(true);
        // 后台线程执行请求，避免阻塞任务线程
        ThreadUtil.execute(() -> {
            resultRef.set(HttpUtil.request(method.getValue(), url.getValue(), body.getValue(), headers, timeout.intValue(), ignoreSsl.getValue(), followRedirect.getValue()));
            pause.set(false);
            runnable.resume();
        });
        if (pause.get()) runnable.await();

        // 回到任务线程后再写结果针脚
        HttpUtil.HttpResponse response = resultRef.get();
        if (response == null) {
            statusCodePin.getValue(PinInteger.class).setValue(0);
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, "请求结果为空"));
            executeNext(runnable, outPin);
            return;
        }

        statusCodePin.getValue(PinInteger.class).setValue(response.code);
        PinMap respHeader = respHeaderPin.getValue(PinMap.class);
        respHeader.clear();
        response.headers.forEach((k, v) -> respHeader.put(new PinString(k), new PinString(v)));
        respBodyPin.getValue(PinString.class).setValue(response.body);

        // 有异常时记录错误信息，成功时记录状态码
        if (response.error != null && !response.error.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, response.error));
        } else {
            runnable.addLog("HTTP " + response.code);
        }

        executeNext(runnable, outPin);
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的配置项
    }
}
