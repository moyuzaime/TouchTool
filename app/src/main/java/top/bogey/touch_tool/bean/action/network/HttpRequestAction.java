package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.CollectionOutput;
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
import top.bogey.touch_tool.runtime.adapter.AdapterRequest;
import top.bogey.touch_tool.runtime.adapter.BusinessAction;
import top.bogey.touch_tool.runtime.adapter.BusinessCall;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.HttpUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

public class HttpRequestAction extends ExecuteAction implements SyncAction, BusinessAction, BusinessCall.Factory {
    // 大响应自动落盘阈值（G1）：未填保存路径且响应超过 1MB 时自动写缓存目录，避免整块进内存
    private final static long AUTO_SAVE_THRESHOLD = 1024 * 1024;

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
    // 文件上传：表单字段名 → 文件路径；保存响应：目标文件路径（留空表示按文本读出）
    private final transient Pin filesPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.http_request_action_files, false, false, true);
    private final transient Pin savePathPin = new Pin(new PinString(), R.string.http_request_action_save_path, false, false, true);
    private final transient Pin savedFilePin = new Pin(new PinString(), R.string.http_request_action_saved_file, true);

    public HttpRequestAction() {
        super(ActionType.HTTP_REQUEST);
        addPins(methodPin, urlPin, bodyPin, headerPin, timeoutPin, statusCodePin, respHeaderPin, respBodyPin, ignoreSslPin, followRedirectPin, filesPin, savePathPin, savedFilePin);
    }

    public HttpRequestAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(methodPin, urlPin, bodyPin, headerPin, timeoutPin, statusCodePin, respHeaderPin, respBodyPin, ignoreSslPin, followRedirectPin, filesPin, savePathPin, savedFilePin);
    }

    // 旧响应头可能已交给变量或其他集合，不能在下一轮清空它的底层字典。
    @Override public void resetReturnValue(TaskRunnable runnable, Pin pin) {
        if (pin == inPin) CollectionOutput.detach(respHeaderPin);
        super.resetReturnValue(runnable, pin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        executeNext(runnable, dispatch(runnable));
    }

    private static final AtomicLong downloads = new AtomicLong();

    // 后台只接收已经求值的普通数据，不能在任务返回后继续读写动作或针脚。
    private record Input(String method, String url, String body, Map<String, String> headers, int timeout,
                         boolean ignoreSsl, boolean followRedirect, Map<String, HttpUtil.FilePart> files,
                         String savePath, File autoSaveFile) {
        Result request(HttpUtil.RequestControl control) {
            HttpUtil.HttpResponse response;
            if (url == null || url.isEmpty()) response = error("请求地址为空");
            else if (autoSaveFile == null)
                response = HttpUtil.downloadToFile(method, url, body, headers, timeout, ignoreSsl, followRedirect,
                        new File(savePath), control);
            else response = HttpUtil.requestWithAutoSave(method, url, body, headers, timeout, ignoreSsl, followRedirect,
                    files, AUTO_SAVE_THRESHOLD, autoSaveFile, control);
            return new Result(response, autoSaveFile);
        }
    }

    // 自动缓存文件在针脚成功接管前属于回执。用户指定的目标文件绝不能随迟到回执删除。
    private static final class Result implements BusinessCall.Value {
        final HttpUtil.HttpResponse response;
        final File temporary;
        boolean kept;

        Result(HttpUtil.HttpResponse response, File temporary) {
            this.response = response;
            this.temporary = temporary;
        }

        @Override public void close() {
            if (!kept && temporary != null && (response.code == 0 || response.savedFilePath != null))
                temporary.delete();
        }
    }

    private static HttpUtil.HttpResponse error(String message) {
        return new HttpUtil.HttpResponse(0, Map.of(), "", message);
    }

    // 独立工作函数不捕获动作或任务。队列拒绝、网络异常和停止均有确定的收尾路径。
    private static void submitRequest(Input input, HttpUtil.RequestControl control,
                                      AdapterRequest.Key key, BusinessCall.Completion completion) {
        if (control.isCancelled()) return;
        Result result;
        try {
            result = input.request(control);
        } catch (RuntimeException failure) {
            result = new Result(error("请求失败 " + failure.getClass().getSimpleName()), input.autoSaveFile);
        } catch (Error failure) {
            completion.deliver(key, new BusinessCall.Reply(BusinessCall.Outcome.UNKNOWN, null));
            throw failure;
        }
        completion.deliver(key, new BusinessCall.Reply(BusinessCall.Outcome.SUCCESS, result));
    }

    @Override public BusinessCall<?> prepare(TaskRunnable runnable) {
        if (runnable.isCurrentInterrupt()) return null;
        Input input = readInput(runnable);
        // 原设置 <=0 不限制总时长。有限请求先由 OkHttp 报告业务超时，调度层另留回执交付时间。
        long deadline = input.timeout <= 0 ? Long.MAX_VALUE : TimeUnit.SECONDS.toNanos(input.timeout + 5L);
        return new BusinessCall<Result>(Result.class, deadline) {
            private final HttpUtil.RequestControl control = new HttpUtil.RequestControl();
            private Future<?> worker;

            @Override protected void submit(AdapterRequest.Key key, Completion completion) {
                HttpUtil.RequestControl token = control;
                Input data = input;
                try {
                    worker = ThreadUtil.getExecutorService().submit(() -> submitRequest(data, token, key, completion));
                } catch (RejectedExecutionException rejected) {
                    completion.deliver(key, new Reply(Outcome.SUCCESS, new Result(error("请求队列已满"), null)));
                }
            }

            @Override protected Pin apply(Result value) { return writeResult(runnable, input, value); }

            @Override protected void cancel() {
                control.cancel();
                if (worker != null) worker.cancel(true);
            }
        };
    }

    // 保留宿主直接调用单步的同步语义；正常任务统一走 prepare 的异步回执。
    @Override public Pin perform(TaskRunnable runnable) {
        Input input = readInput(runnable);
        try (Result result = input.request(new HttpUtil.RequestControl())) {
            return writeResult(runnable, input, result);
        }
    }

    private Input readInput(TaskRunnable runnable) {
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
            if (entry.getKey() == null || entry.getValue() == null) continue;
            headers.put(entry.getKey().toString(), entry.getValue().toString());
        }

        // 文件上传：字段名 → 文件，文件不存在时记日志并跳过该项
        Map<String, HttpUtil.FilePart> files = new LinkedHashMap<>();
        PinMap fileMap = getPinValue(runnable, filesPin);
        for (Map.Entry<PinObject, PinObject> entry : fileMap.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            String field = entry.getKey().toString();
            String path = entry.getValue().toString();
            if (field.isEmpty() || path == null || path.isEmpty()) continue;
            File file = new File(path);
            if (!file.exists() || !file.isFile()) {
                runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, "上传文件不存在"));
                continue;
            }
            files.put(field, new HttpUtil.FilePart(file));
        }

        PinString savePathValue = getPinValue(runnable, savePathPin);
        String savePath = savePathValue.getValue();
        File temporary = null;
        if (savePath == null || savePath.isEmpty()) {
            File cacheDir = new File(MainApplication.getInstance().getCacheDir(), AppUtil.DOCUMENT_DIR_NAME);
            temporary = new File(cacheDir, "http_download_" + System.currentTimeMillis() + "_" + downloads.incrementAndGet());
        }
        return new Input(method.getValue(), url.getValue(), body.getValue(), headers, timeout.intValue(),
                ignoreSsl.getValue(), followRedirect.getValue(), files, savePath, temporary);
    }

    // 回到任务线程后才写结果针脚。
    private Pin writeResult(TaskRunnable runnable, Input input, Result result) {
        HttpUtil.HttpResponse response = result.response;
        savedFilePin.getValue(PinString.class).setValue("");
        statusCodePin.getValue(PinInteger.class).setValue(response.code);
        // 宿主直接 perform 时可能没有经过 resetReturnValue，也不能复用旧容器。
        CollectionOutput.detach(respHeaderPin);
        PinMap respHeader = respHeaderPin.getValue(PinMap.class);
        response.headers.forEach((k, v) -> respHeader.put(new PinString(k), new PinString(v)));
        respBodyPin.getValue(PinString.class).setValue(response.body);
        if (input.autoSaveFile == null && response.code != 0 && response.error == null) {
            savedFilePin.getValue(PinString.class).setValue(input.savePath);
        } else if (response.savedFilePath != null) {
            // G1：自动落盘时同样输出「已保存文件」，响应体为「已保存到 …（N 字节）」摘要
            savedFilePin.getValue(PinString.class).setValue(response.savedFilePath);
            result.kept = true;
        }

        // 有异常时记录错误信息，成功时记录状态码
        if (response.code == 0 || response.error != null && !response.error.isEmpty()) {
            String detail = response.error == null || response.error.isEmpty() ? "请求失败" : response.error;
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_request_action_error, detail));
        } else {
            runnable.addLog("HTTP " + response.code);
        }

        return outPin;
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        // 设计期就提示配置的上传文件是否还在，免得运行期静默跳过
        PinMap fileMap = filesPin.getValue(PinMap.class);
        for (Map.Entry<PinObject, PinObject> entry : fileMap.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            String path = entry.getValue().toString();
            if (path == null || path.isEmpty()) continue;
            if (!new File(path).exists()) {
                result.addResult(ActionCheckResult.ResultType.ERROR, R.string.http_request_action_file_missing);
                return;
            }
        }
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的配置项
    }
}
