package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import android.os.Process;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.action.app.MoveAppDisplayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest;
import top.bogey.touch_tool.runtime.adapter.BusinessCall;
import top.bogey.touch_tool.service.TaskRunnable;

/** 两次独立 instrumentation 验证跨进程请求隔离。仅在测试缓存留一个无业务正文的标识。 */
public final class RestartRequestDeviceTest {
    private static final String NAME = "r16-restart-receipt.json";

    // 在第一个进程模拟提交后失去回执。业务只记一次计数，不移动任何窗口。
    @Test public void send() throws Exception {
        Bench.require("restart");
        File receipt = new File(Bench.app.getCacheDir(), NAME);
        assertFalse("存在未核验的上次记录", receipt.exists());
        Task task = Bench.chain(0, false);
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0));
        var request = run.<Integer>beginBusiness(new MoveAppDisplayAction(), 1, 2, ignored -> { }, 0, System::nanoTime);
        assertNotNull(request);
        try (request) {
            var row = new JSONObject().put("epoch", request.key().runId()).put("pid", Process.myPid())
                    .put("sent", run.getBusinessCalls());
            Files.write(receipt.toPath(), row.toString().getBytes(StandardCharsets.UTF_8));
        } finally { run.finishBusiness(request, BusinessCall.Outcome.UNKNOWN, 0); }
        assertEquals(1, run.getUnknownResults());
        Bench.emit(new JSONObject().put("kind", "restartSend").put("pid", Process.myPid())
                .put("unknown", run.getUnknownResults()).put("sent", run.getBusinessCalls()));
    }

    // 新进程以当前请求其余全部字段构造冲突回执，单独证明进程代次阻断复用。
    @Test public void receive() throws Exception {
        Bench.require("restart");
        File receipt = new File(Bench.app.getCacheDir(), NAME);
        var previous = new JSONObject(new String(Files.readAllBytes(receipt.toPath()), StandardCharsets.UTF_8));
        assertNotEquals(previous.getInt("pid"), Process.myPid());
        assertEquals(1, previous.getInt("sent"));
        Task task = Bench.chain(0, false);
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0));
        assertEquals(0, run.getBusinessCalls());
        AtomicInteger freed = new AtomicInteger();
        var request = run.<Integer>beginBusiness(new MoveAppDisplayAction(), 1, 2, v -> freed.incrementAndGet(), 0, System::nanoTime);
        assertNotNull(request);
        try (request) {
            var key = request.key();
            var stale = new AdapterRequest.Key(previous.getString("epoch"), key.generation(), key.branch(),
                    key.frame(), key.step(), key.sequence(), key.action());
            assertFalse(request.complete(stale, 100));
            assertEquals(1, freed.get());
            assertTrue(request.complete(key, 200));
            assertEquals(Integer.valueOf(200), run.consumeBusiness(request));
        } finally { run.finishBusiness(request, BusinessCall.Outcome.SUCCESS, 0); }
        assertEquals(1, run.getBusinessCalls());
        Files.delete(receipt.toPath());
        Bench.emit(new JSONObject().put("kind", "restartReceive").put("pid", Process.myPid())
                .put("discarded", freed.get()).put("delivered", run.getConsumedResults()));
    }
}
