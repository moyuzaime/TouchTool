package top.bogey.touch_tool.service;

import android.app.Notification;
import android.content.Intent;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.network.HttpServerResponseAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.BatteryStartAction;
import top.bogey.touch_tool.bean.action.start.BroadcastStartAction;
import top.bogey.touch_tool.bean.action.start.HttpServerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.NotificationStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.start.TimeStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.task.TaskSave;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.receiver.SystemEventReceiver;
import top.bogey.touch_tool.ui.InstantActivity;
import top.bogey.touch_tool.utils.mcp.McpToolRegistry;

import static org.junit.Assert.*;

/** R15 一次性隔离进程，只替换任务提交和闹钟重排，不注册系统服务、不读取实际通知。 */
public final class TriggerDeviceTest {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String PREFIX = "R15-" + UUID.randomUUID();

    private static <T> T main(Callable<T> job) throws Exception {
        FutureTask<T> result = new FutureTask<>(job);
        assertTrue(MAIN.post(result));
        return result.get(10, TimeUnit.SECONDS);
    }

    // 仅测试进程临时挂入带唯一 ID 的固定任务，避开真实存档写入和触发器注册。
    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Submitter extends MainAccessibilityService {
        final Map<String, TaskSave> fixtures = new LinkedHashMap<>();
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final BlockingQueue<TaskRunnable> runs = new LinkedBlockingQueue<>();
        final AtomicInteger unexpected = new AtomicInteger();
        int alarms;
        volatile boolean rejectStart;
        TaskInfoSummary.PendingHttpRequest lastHttp;

        @Override public boolean isEnabled() { return true; }

        @Override public void addAlarm(Task task, TimeStartAction action) {
            if (!fixtures.containsKey(task.getId())) unexpected.incrementAndGet();
            else alarms++;
        }

        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            if (!fixtures.containsKey(task.getId()) || Looper.myLooper() != Looper.getMainLooper()
                    || listener != null || parent != null) {
                unexpected.incrementAndGet();
                return null;
            }
            if (rejectStart) throw new IllegalStateException(PREFIX);
            TaskRunnable run = new TaskRunnable(task, start);
            run.setDebug(false);
            run.setFuture(worker.submit(run));
            runs.add(run);
            return run;
        }

        Task task(StartAction start) {
            Task task = new Task();
            task.setTitle(PREFIX + "-" + start.getType().name());
            task.addAction(start);
            if (start instanceof HttpServerStartAction) {
                HttpServerResponseAction reply = new HttpServerResponseAction();
                task.addAction(reply);
                start.getExecutePin().mutualAddLink(task, reply.getInPin());
                // 请求正文经真实数据连线进入响应正文，验证双向编解码。
                start.getPins().get(11).mutualAddLink(task, reply.getPins().get(4));
            } else {
                DelayAction delay = new DelayAction();
                delay.getDelay().setValue(new PinValueArea(0, 0));
                task.addAction(delay);
                start.getExecutePin().mutualAddLink(task, delay.getInPin());
            }
            TaskSave save = new TaskSave(null, task.getId());
            save.pin();
            save.setTaskInMemory(task);
            fixtures.put(task.getId(), save);
            return task;
        }

        // 每个事件只允许一份执行结果，按任务、执行路径与动作步数核对。
        Task expect(Task task, String route, String path) throws Exception {
            TaskRunnable run = runs.poll(8, TimeUnit.SECONDS);
            assertNotNull(route, run);
            run.getDone().get(8, TimeUnit.SECONDS);
            assertTrue(run.isFinished());
            assertFalse(run.isStopped());
            assertEquals(task.getId(), run.getTask().getId());
            assertEquals(1, run.getProgress());
            assertEquals(path, run.getExecutionPath());
            assertEquals(0, unexpected.get());
            lastHttp = run.triggerInput(TaskInfoSummary.PendingHttpRequest.class);
            Bench.emit(new JSONObject().put("kind", "trigger").put("route", route)
                    .put("path", path).put("steps", run.getProgress()).put("task", task.getId()));
            return run.getTask();
        }
    }

    // 使用闭环 TCP 连接。接收对端必须就是本测试的客户端，绝不开放局域网监听。
    private static String exchange(HttpServerService server, ServerSocket listener, String verb, String path,
                                   String body, int expected) throws Exception {
        Method handle = HttpServerService.class.getDeclaredMethod("handleRequest", int.class, Socket.class);
        handle.setAccessible(true);
        try (Socket client = new Socket(listener.getInetAddress(), listener.getLocalPort());
             Socket peer = listener.accept()) {
            assertEquals(client.getLocalSocketAddress(), peer.getRemoteSocketAddress());
            client.setSoTimeout(10000);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            String head = verb + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: "
                    + bytes.length + "\r\nConnection: close\r\n\r\n";
            client.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
            client.getOutputStream().write(bytes);
            client.shutdownOutput();
            handle.invoke(server, listener.getLocalPort(), peer);
            String raw = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(raw.startsWith("HTTP/1.1 " + expected + " "));
            int split = raw.indexOf("\r\n\r\n");
            assertTrue(split > 0);
            return raw.substring(split + 4);
        }
    }

    private static void network(Submitter service, ServerSocket listener, Task manual, Task http) throws Exception {
        HttpServerService server = main(HttpServerService::new);
        String name = McpToolRegistry.toolName(manual.getId());
        String rpc = new JSONObject().put("jsonrpc", "2.0").put("id", 7).put("method", "tools/call")
                .put("params", new JSONObject().put("name", name).put("waitMs", 5000)).toString();
        exchange(server, listener, "GET", "/mcp", "", 400);
        exchange(server, listener, "GET", "/run?task=" + PREFIX, "", 404);
        JSONObject invalid = new JSONObject(exchange(server, listener, "POST", "/mcp",
                rpc.replace(name, PREFIX), 200));
        assertEquals(-32602, invalid.getJSONObject("error").getInt("code"));
        assertTrue(service.runs.isEmpty());
        JSONObject ok = new JSONObject(exchange(server, listener, "POST", "/mcp", rpc, 200));
        assertEquals(7, ok.getInt("id"));
        JSONObject result = ok.getJSONObject("result");
        assertFalse(result.getBoolean("isError"));
        assertTrue(result.getJSONArray("content").getJSONObject(0).getString("text").contains("任务已完成"));
        service.expect(manual, "mcp", "RUST_VM");
        assertEquals("OK", exchange(server, listener, "GET", "/run?task=" + manual.getId(), "", 200));
        service.expect(manual, "httpRun", "RUST_VM");
        String payload = "回环 🧭 " + PREFIX;
        assertEquals(payload, exchange(server, listener, "POST", "/" + PREFIX, payload, 200));
        Task executed = service.expect(http, "httpResponse", "JAVA_FALLBACK");
        assertNull(main(() -> TaskInfoSummary.getInstance().getHttpServerInfo()));
        var info = service.lastHttp;
        assertNotNull(info);
        assertEquals(listener.getLocalPort(), info.port);
        assertEquals("/" + PREFIX, info.path);
        assertEquals("POST", info.method);
        assertEquals(payload, executed.getActions().get(0).getPins().get(11).getValue(PinString.class).getValue());
    }

    // 与闹钟同一接收入口，主线程定时投递。测试不申请精确闹钟权限、不设置真实闹钟。
    private static void timer(Submitter service, Task task, TimeStartAction start) throws Exception {
        SystemEventReceiver receiver = new SystemEventReceiver(Bench.app);
        Intent alarm = new Intent(InstantActivity.INTENT_KEY_DO_ACTION)
                .putExtra(InstantActivity.TASK_ID, task.getId()).putExtra(InstantActivity.ACTION_ID, start.getId());
        main(() -> {
            start.setEnable(false);
            receiver.onReceive(Bench.app, alarm);
            start.setEnable(true);
            return null;
        });
        assertEquals(0, service.alarms);
        assertTrue(service.runs.isEmpty());
        long due = SystemClock.uptimeMillis() + 120;
        FutureTask<Void> fire = new FutureTask<>(() -> {
            assertTrue(SystemClock.uptimeMillis() >= due);
            receiver.onReceive(Bench.app, alarm);
            return null;
        });
        try {
            assertTrue(MAIN.postAtTime(fire, due));
            fire.get(5, TimeUnit.SECONDS);
        } finally {
            MAIN.removeCallbacks(fire);
        }
        service.expect(task, "timer", "JAVA_FALLBACK");
        assertEquals(1, service.alarms);
    }

    // 通知匹配时保留相邻两次投递，电量状态密集上报只触发一次。
    private static void events(Submitter service, Task notice, Task broadcast, Task battery) throws Exception {
        TaskInfoSummary state = TaskInfoSummary.getInstance();
        String app = Bench.app.getPackageName();
        main(() -> {
            state.setNotification(TaskInfoSummary.NotificationType.TOAST, app, Map.of(Notification.EXTRA_TEXT, "skip"));
            state.setBroadcastInfo(PREFIX + "-skip", "", Map.of());
            return null;
        });
        assertTrue(service.runs.isEmpty());
        for (int i = 1; i <= 2; i++) {
            String value = PREFIX + "/" + i;
            main(() -> {
                state.setNotification(TaskInfoSummary.NotificationType.NOTIFICATION, app,
                        Map.of(Notification.EXTRA_TEXT, value));
                return null;
            });
            Task copy = service.expect(notice, "notification" + i, "JAVA_FALLBACK");
            assertEquals(value, copy.getActions().get(0).getPins().get(8).getValue(PinString.class).getValue());
        }
        main(() -> {
            state.setBroadcastInfo(PREFIX, "", Map.of("marker", PREFIX));
            return null;
        });
        service.expect(broadcast, "broadcast", "JAVA_FALLBACK");
        main(() -> {
            SystemEventReceiver receiver = new SystemEventReceiver(Bench.app);
            Intent changed = new Intent(Intent.ACTION_BATTERY_CHANGED)
                    .putExtra(BatteryManager.EXTRA_LEVEL, 37).putExtra(BatteryManager.EXTRA_SCALE, 100)
                    .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING);
            receiver.onReceive(Bench.app, changed);
            receiver.onReceive(Bench.app, changed);
            return null;
        });
        Task copy = service.expect(battery, "battery", "JAVA_FALLBACK");
        assertEquals(37, copy.getActions().get(0).getPins().get(6).getValue(PinInteger.class).intValue());
        assertTrue(service.runs.isEmpty());
    }

    // 先阻塞工作线程；两批入口都已提交后再消费，暴露延迟取全局最近事件造成的串扰。
    private static void queuedEvents(Submitter service, int port, Task notice, Task broadcast, Task http)
            throws Exception {
        TaskInfoSummary state = TaskInfoSummary.getInstance();
        TaskInfoSummary.PendingHttpRequest[] requests = new TaskInfoSummary.PendingHttpRequest[2];
        CountDownLatch gate = new CountDownLatch(1);
        Future<Boolean> held = service.worker.submit(() -> gate.await(12, TimeUnit.SECONDS));
        try {
            main(() -> {
                for (int i = 0; i < requests.length; i++) {
                    String marker = PREFIX + "-" + i;
                    state.setNotification(TaskInfoSummary.NotificationType.NOTIFICATION, Bench.app.getPackageName(),
                            Map.of(Notification.EXTRA_TEXT, marker));
                    assertNull(state.getNotification(notice.getActions().get(0).getId()));
                    state.setBroadcastInfo(PREFIX, "", Map.of("marker", marker));
                    requests[i] = new TaskInfoSummary.PendingHttpRequest(port, "POST", "/" + PREFIX, Map.of(), marker);
                    state.setHttpServerInfo(requests[i]);
                    assertNull(state.getHttpServerInfo());
                }
                return null;
            });
            assertEquals(6, service.runs.size());
            for (var request : requests) assertTrue(request.isPending());
        } finally {
            gate.countDown();
        }
        assertTrue(held.get(3, TimeUnit.SECONDS));
        for (int i = 0; i < requests.length; i++) {
            String marker = PREFIX + "-" + i;
            Task message = service.expect(notice, "notice" + i, "JAVA_FALLBACK");
            assertEquals(marker, message.getActions().get(0).getPins().get(8).getValue(PinString.class).getValue());
            Task intent = service.expect(broadcast, "broadcast" + i, "JAVA_FALLBACK");
            PinMap extras = intent.getActions().get(0).getPins().get(6).getValue(PinMap.class);
            assertEquals(marker, extras.get(new PinString("marker")).toString());
            Task copy = service.expect(http, "http" + i, "JAVA_FALLBACK");
            assertSame(requests[i], service.lastHttp);
            assertEquals(marker, copy.getActions().get(0).getPins().get(11).getValue(PinString.class).getValue());
            var reply = requests[i].await(100);
            assertNotNull(reply);
            assertEquals(200, reply.code());
            assertEquals(marker, reply.content());
        }
        assertTrue(service.runs.isEmpty());
    }

    // 持有四个真实 tools/call 等待名额，排队停止必须唤醒调用方，超时不得擅自停止任务。
    private static void queuedMcp(Submitter service, Task manual) throws Exception {
        String body = new JSONObject().put("jsonrpc", "2.0").put("id", 22).put("method", "tools/call")
                .put("params", new JSONObject().put("name", McpToolRegistry.toolName(manual.getId()))
                        .put("waitMs", 10000)).toString();
        service.rejectStart = true;
        try {
            var failure = McpEndpoint.handle(body, PREFIX);
            assertEquals(200, failure.code());
            assertEquals(-32603, failure.body().getAsJsonObject("error").get("code").getAsInt());
            assertFalse(failure.body().toString().contains(PREFIX));
            assertTrue(service.runs.isEmpty());
            assertTrue(McpEndpoint.debugSnapshot().startsWith("running=0,"));
        } finally {
            service.rejectStart = false;
        }
        CountDownLatch gate = new CountDownLatch(1);
        Future<Boolean> held = service.worker.submit(() -> gate.await(20, TimeUnit.SECONDS));
        ExecutorService clients = Executors.newFixedThreadPool(4);
        List<TaskRunnable> queued = new ArrayList<>();
        List<Future<McpEndpoint.Result>> replies = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) replies.add(clients.submit(() -> McpEndpoint.handle(body, PREFIX)));
            for (int i = 0; i < 4; i++) {
                TaskRunnable run = service.runs.poll(5, TimeUnit.SECONDS);
                assertNotNull(run);
                queued.add(run);
                assertEquals(manual.getId(), run.getTask().getId());
                assertFalse(run.isFinished());
            }
            assertTrue(McpEndpoint.debugSnapshot().startsWith("running=4,"));
            assertEquals(429, McpEndpoint.handle(body, PREFIX).code());
            assertTrue(service.runs.isEmpty());
            queued.forEach(TaskRunnable::stop);
            for (var reply : replies) {
                var result = reply.get(3, TimeUnit.SECONDS);
                assertEquals(200, result.code());
                assertTrue(result.body().getAsJsonObject("result").toString().contains("任务已停止"));
            }
            JSONObject quick = new JSONObject(body);
            quick.getJSONObject("params").put("waitMs", 1);
            var result = McpEndpoint.handle(quick.toString(), PREFIX);
            assertEquals(200, result.code());
            assertTrue(result.body().getAsJsonObject("result").toString().contains("任务仍在运行"));
            TaskRunnable pending = service.runs.poll(3, TimeUnit.SECONDS);
            assertNotNull(pending);
            queued.add(pending);
            assertFalse(pending.isStopped());
            assertFalse(pending.isFinished());
            pending.stop();
            quick.getJSONObject("params").put("waitMs", 0);
            var accepted = McpEndpoint.handle(quick.toString(), PREFIX);
            assertEquals(200, accepted.code());
            assertTrue(accepted.body().getAsJsonObject("result").toString().contains("已启动任务"));
            TaskRunnable async = service.runs.poll(3, TimeUnit.SECONDS);
            assertNotNull(async);
            queued.add(async);
            assertFalse(async.isFinished());
            async.stop();
            for (var run : queued) {
                run.getDone().get(3, TimeUnit.SECONDS);
                assertTrue(run.isStopped());
                assertEquals(0, run.getProgress());
            }
        } finally {
            for (var run : queued) if (!run.isFinished()) run.stop();
            clients.shutdownNow();
            gate.countDown();
            assertTrue(clients.awaitTermination(5, TimeUnit.SECONDS));
        }
        assertTrue(held.get(3, TimeUnit.SECONDS));
        assertTrue(service.runs.isEmpty());
        assertTrue(McpEndpoint.debugSnapshot().startsWith("running=0,"));
    }

    // 使用独立回环监听与不完整请求，关闭端口要立即唤醒 read，不能残留服务线程或发起任务。
    @SuppressWarnings("unchecked")
    private static void closeActiveRequest(Submitter service) throws Exception {
        HttpServerService server = main(HttpServerService::new);
        Method open = HttpServerService.class.getDeclaredMethod("startAcceptThread", int.class, ServerSocket.class);
        Method close = HttpServerService.class.getDeclaredMethod("closePort", int.class);
        open.setAccessible(true);
        close.setAccessible(true);
        var sockets = (Map<Integer, ServerSocket>) field(HttpServerService.class, "sockets").get(server);
        var threads = (Map<Integer, Thread>) field(HttpServerService.class, "threads").get(server);
        var active = (Map<ServerSocket, Socket>) field(HttpServerService.class, "active").get(server);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            int port = listener.getLocalPort();
            sockets.put(port, listener);
            open.invoke(server, port, listener);
            Thread worker = threads.get(port);
            assertNotNull(worker);
            try (Socket client = new Socket(listener.getInetAddress(), port)) {
                client.getOutputStream().write("POST / HTTP/1.1\r\n".getBytes(StandardCharsets.US_ASCII));
                long until = SystemClock.uptimeMillis() + 3000;
                while (!active.containsKey(listener) && SystemClock.uptimeMillis() < until) SystemClock.sleep(10);
                assertTrue(active.containsKey(listener));
                close.invoke(server, port);
                worker.join(3000);
                assertFalse(worker.isAlive());
                assertTrue(listener.isClosed());
                assertTrue(active.isEmpty() && sockets.isEmpty() && threads.isEmpty());
                assertTrue(service.runs.isEmpty());
            } finally {
                close.invoke(server, port);
            }
        }
    }

    @Test public void isolatedEntries() throws Exception {
        Bench.require("triggers");
        runEntries(false);
    }

    @Test public void queuedEntries() throws Exception {
        Bench.require("r22");
        runEntries(true);
    }

    @SuppressWarnings("unchecked")
    private static void runEntries(boolean queued) throws Exception {
        Bench.foreground(true);
        Bench.environment();
        MainApplication app = MainApplication.getInstance();
        assertNull("测试进程已连接实际服务", app.getService());
        assertFalse(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        Submitter service = main(Submitter::new);
        TaskSaver saver = TaskSaver.getInstance();
        Map<String, TaskSave> saves = (Map<String, TaskSave>) field(TaskSaver.class, "saves").get(saver);
        Map<String, LogSave> logs = (Map<String, LogSave>) field(LogSaver.class, "saves").get(LogSaver.getInstance());
        Field state = field(TaskInfoSummary.class, "instance");
        TaskInfoSummary previous = TaskInfoSummary.getInstance();
        TaskInfoSummary sandbox = new TaskInfoSummary();
        var before = EngineDiagnostics.snapshot();
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(5000);
            Task manual = service.task(new ManualStartAction());
            HttpServerStartAction web = new HttpServerStartAction();
            web.getPins().get(5).getValue(PinInteger.class).setValue(listener.getLocalPort());
            web.getPins().get(6).getValue(PinString.class).setValue("/" + PREFIX);
            Task http = service.task(web);
            TimeStartAction time = new TimeStartAction();
            Task timed = service.task(time);
            NotificationStartAction notice = new NotificationStartAction();
            notice.getPins().get(6).getValue(PinSingleSelect.class).setIndex(0);
            Task notification = service.task(notice);
            BroadcastStartAction receiver = new BroadcastStartAction();
            receiver.getPins().get(5).getValue(PinString.class).setValue(PREFIX);
            Task broadcast = service.task(receiver);
            Task battery = service.task(new BatteryStartAction());
            main(() -> {
                for (String id : service.fixtures.keySet()) {
                    assertFalse(saves.containsKey(id));
                    assertFalse(logs.containsKey(id));
                }
                service.fixtures.forEach((id, save) -> assertNull(saves.putIfAbsent(id, save)));
                state.set(null, sandbox);
                app.setService(service);
                EngineOptions.configure(true);
                return null;
            });
            if (queued) {
                queuedEvents(service, listener.getLocalPort(), notification, broadcast, http);
                timer(service, timed, time);
                queuedMcp(service, manual);
                service.rejectStart = true;
                try {
                    HttpServerService server = main(HttpServerService::new);
                    assertEquals("Internal Server Error", exchange(server, listener, "POST", "/" + PREFIX, PREFIX, 500));
                    assertNull(main(sandbox::getHttpServerInfo));
                    assertTrue(service.runs.isEmpty());
                } finally {
                    service.rejectStart = false;
                }
                closeActiveRequest(service);
            } else {
                network(service, listener, manual, http);
                timer(service, timed, time);
                events(service, notification, broadcast, battery);
            }
            var after = EngineDiagnostics.snapshot();
            assertEquals(queued ? 0 : 2, after.nativeRuns() - before.nativeRuns());
            assertEquals(queued ? 7 : 6, after.javaRuns() - before.javaRuns());
            assertEquals(queued ? 7 : 6, after.fallbacks() - before.fallbacks());
            assertEquals(before.errors(), after.errors());
        } finally {
            main(() -> {
                if (app.getService() == service) app.setService(null);
                if (state.get(null) == sandbox) state.set(null, previous);
                service.fixtures.forEach((id, save) -> saves.remove(id, save));
                EngineOptions.configure(false);
                return null;
            });
            service.worker.shutdownNow();
            assertTrue(service.worker.awaitTermination(10, TimeUnit.SECONDS));
            for (var item : service.fixtures.entrySet()) {
                item.getValue().unpin();
                assertNull(saver.getTask(item.getKey()));
                LogSave generated = logs.remove(item.getKey());
                if (generated != null) generated.destroy();
            }
        }
        assertSame(previous, TaskInfoSummary.getInstance());
        assertNull(app.getService());
        assertEquals(0, service.unexpected.get());
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, RustCore.activeHandles());
        if (queued) {
            Bench.emit(new JSONObject().put("kind", "queuedFinish").put("routes", 7).put("mcpCancelled", 6)
                    .put("mcpRejected", 1).put("alarmReschedules", service.alarms).put("handles", RustCore.activeHandles()));
            return;
        }
        Bench.emit(new JSONObject().put("kind", "triggerFinish").put("routes", 8).put("native", 2)
                .put("fallback", 6).put("alarmReschedules", service.alarms).put("fixturesRemoved", 6)
                .put("handles", RustCore.activeHandles()));
    }
}
