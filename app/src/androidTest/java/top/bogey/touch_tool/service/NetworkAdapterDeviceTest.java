package top.bogey.touch_tool.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.security.NetworkSecurityPolicy;

import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.network.HttpRequestAction;
import top.bogey.touch_tool.bean.action.network.HttpServerResponseAction;
import top.bogey.touch_tool.bean.action.network.WebSocketCloseAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.system.SendBroadcastAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.utils.AppUtil;

import static org.junit.Assert.*;

/** R22 只访问隔离测试包和本机回环。后接零延时，区分收到回执、正常推进和停止。 */
public final class NetworkAdapterDeviceTest {
    private static final String MARKER = "r22-" + UUID.randomUUID();

    private static final class Probe extends TaskRunnable {
        final CountDownLatch ready = new CountDownLatch(1);
        final StringBuilder messages = new StringBuilder();

        Probe(Task task) {
            super(task, (ManualStartAction) task.getActions().get(0));
            setDebug(false);
        }

        @Override public void addLog(String text) { messages.append(text).append('\n'); }

        // 信号只标记回执到达，实际暂停、停止与消费走真实实现。
        @Override public <T> T consumeBusiness(AdapterRequest<T> request) {
            ready.countDown();
            return super.consumeBusiness(request);
        }

        void verify(String kind, String path, int steps, int calls, boolean stopped) throws Exception {
            assertTrue(isFinished());
            assertEquals(stopped, isStopped());
            assertEquals(getExecutionFallback(), path, getExecutionPath());
            assertEquals(steps, getProgress());
            assertEquals(calls, getBusinessCalls());
            assertEquals(stopped ? 0 : calls, getConsumedResults());
            // 请求已经发出时，停止不能证明对端没有执行。
            assertEquals(stopped ? 1 : 0, getUnknownResults());
            assertEquals(0, getCancelledResults() + getFailedResults());
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            // 顺序计划可以驻留，清理闲置缓存后仍在用的句柄才会暴露运行泄漏。
            EngineOptions.trim();
            assertEquals(0, RustCore.activeHandles());
            Bench.emit(new JSONObject().put("kind", "networkAdapter").put("case", kind)
                    .put("path", path).put("steps", steps).put("calls", getBusinessCalls())
                    .put("consumed", getConsumedResults()).put("unknown", getUnknownResults())
                    .put("waitNs", getBusinessWaitNanos()).put("stopped", stopped));
        }
    }

    private static Probe chain(ExecuteAction... actions) throws Exception {
        Task task = Bench.chain(0, false);
        var out = ((ManualStartAction) task.getActions().get(0)).getExecutePin();
        for (ExecuteAction action : actions) {
            task.addAction(action);
            out.mutualAddLink(task, action.getInPin());
            out = action.getOutPin();
        }
        DelayAction end = new DelayAction();
        end.getDelay().setValue(new PinValueArea(0, 0));
        task.addAction(end);
        out.mutualAddLink(task, end.getInPin());
        return new Probe(task);
    }

    // 即使没有对应服务器请求也只走一次响应卡；输出接数据线后要整图回退且禁止重发。
    private static void invalid(String path, boolean linked) throws Exception {
        HttpRequestAction request = new HttpRequestAction();
        request.getPins().get(3).getValue(PinString.class).setValue("invalid:" + MARKER);
        HttpServerResponseAction reply = new HttpServerResponseAction();
        Probe run = chain(request, reply);
        if (linked) {
            request.getPins().get(9).mutualAddLink(run.getTask(), reply.getPins().get(4));
            assertTrue(reply.getPins().get(4).isLinked());
        }
        run.run();
        String expected = linked && !path.equals("JAVA") ? "JAVA_FALLBACK" : path;
        run.verify(linked ? "linked" : "invalid", expected, 3, 2, false);
        var pins = run.getTask().getActions().get(1).getPins();
        assertEquals(0, pins.get(7).getValue(PinInteger.class).intValue());
        assertTrue(pins.get(9).getValue(PinString.class).getValue().isEmpty());
        assertFalse(run.messages.toString().contains(MARKER));
    }

    // 上次响应头及通过 sync 共享底层字典的持有者，在重置和直接调用时均保留原值。
    private static void retainedHeaders() throws Exception {
        HttpRequestAction request = new HttpRequestAction();
        Probe run = chain(request);
        var header = request.getPins().get(8);
        PinMap first = header.getValue(PinMap.class);
        PinString key = new PinString("marker");
        first.put(key, new PinString(MARKER));
        PinMap shared = new PinMap();
        shared.sync(first);
        request.resetReturnValue(run, request.getInPin());
        PinMap second = header.getValue(PinMap.class);
        assertNotSame(first, second);
        assertTrue(second.isEmpty());
        second.put(key, new PinString("direct"));
        assertSame(request.getOutPin(), request.perform(run));
        assertNotSame(second, header.getValue());
        assertTrue(header.getValue(PinMap.class).isEmpty());
        assertEquals("direct", second.get(key).toString());
        assertEquals(MARKER, first.get(key).toString());
        assertEquals(MARKER, shared.get(key).toString());
    }

    // 使用真实动态接收器；应用针脚带活动名，投递必须只限制包名。
    private static void broadcast(String path) throws Exception {
        String pkg = Bench.app.getPackageName();
        String action = pkg + "." + MARKER + "." + path;
        var received = new LinkedBlockingQueue<Intent>();
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { received.add(intent); }
        };
        Bench.app.registerReceiver(receiver, new IntentFilter(action), Context.RECEIVER_NOT_EXPORTED);
        try {
            SendBroadcastAction send = new SendBroadcastAction();
            send.getPins().get(2).setValue(new PinApplication(pkg, pkg + ".Fixture"));
            send.getPins().get(3).getValue(PinString.class).setValue(action);
            PinMap extras = send.getPins().get(6).getValue(PinMap.class);
            extras.put(null, new PinString("ignored"));
            extras.put(new PinString("absent"), null);
            extras.put(new PinString("empty"), new PinString(""));
            extras.put(new PinString("marker"), new PinString(MARKER));
            Probe run = chain(send, new WebSocketCloseAction());
            run.run();
            run.verify("broadcast", path, 3, 2, false);
            Intent intent = received.poll(4, TimeUnit.SECONDS);
            assertNotNull(intent);
            assertEquals(pkg, intent.getPackage());
            assertEquals(action, intent.getAction());
            assertFalse(intent.hasExtra("absent"));
            assertFalse(intent.hasExtra("empty"));
            assertEquals(MARKER, intent.getStringExtra("marker"));
            assertNull(received.poll(100, TimeUnit.MILLISECONDS));
        } finally {
            Bench.app.unregisterReceiver(receiver);
        }
    }

    private enum Case { TIMEOUT, STOP, PAUSED_AUTO, PAUSED_TARGET }

    private static Set<File> downloads() {
        File cache = new File(Bench.app.getCacheDir(), AppUtil.DOCUMENT_DIR_NAME);
        File[] files = cache.listFiles((folder, name) -> name.startsWith("http_download_"));
        return files == null ? new HashSet<>() : new HashSet<>(Arrays.asList(files));
    }

    // 请求到达后按用例控制回包，暂停期间停止只能回收自动文件，显式目标需保留。
    private static void loopback(String path, Case test) throws Exception {
        File target = new File(Bench.app.getCacheDir(), MARKER + path);
        assertFalse(target.exists());
        Set<File> before = downloads();
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(5000);
            URI endpoint = URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/" + MARKER);
            assertTrue(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(endpoint.getHost()));
            ProxySelector selector = ProxySelector.getDefault();
            assertTrue(selector == null || selector.select(endpoint).stream().allMatch(p -> p.type() == Proxy.Type.DIRECT));
            HttpRequestAction request = new HttpRequestAction();
            request.getPins().get(3).getValue(PinString.class).setValue(endpoint.toString());
            PinMap headers = request.getPins().get(5).getValue(PinMap.class);
            headers.put(null, new PinString("ignored"));
            headers.put(new PinString("X-Absent"), null);
            headers.put(new PinString("X-Empty"), new PinString(""));
            headers.put(new PinString("X-R22"), new PinString(MARKER));
            PinMap files = request.getPins().get(12).getValue(PinMap.class);
            files.put(null, new PinString("ignored"));
            files.put(new PinString("absent"), null);
            files.put(new PinString("empty"), new PinString(""));
            request.getPins().get(6).getValue(PinInteger.class).setValue(test == Case.TIMEOUT ? 1 : 10);
            if (test == Case.PAUSED_TARGET) request.getPins().get(13).getValue(PinString.class).setValue(target.getPath());
            Probe run = chain(request);
            FutureTask<Void> work = new FutureTask<>(run, null);
            new Thread(work, "r22-loopback").start();
            try (Socket peer = listener.accept()) {
                peer.setSoTimeout(4000);
                assertTrue(peer.getInetAddress().isLoopbackAddress());
                var reader = new BufferedReader(new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
                assertEquals("GET /" + MARKER + " HTTP/1.1", reader.readLine());
                String header;
                boolean empty = false, marker = false;
                while ((header = reader.readLine()) != null && !header.isEmpty()) {
                    assertFalse(header.startsWith("X-Absent:"));
                    if (header.trim().equals("X-Empty:")) empty = true;
                    if (header.equals("X-R22: " + MARKER)) marker = true;
                }
                assertNotNull(header);
                assertTrue(empty && marker);
                boolean paused = test == Case.PAUSED_AUTO || test == Case.PAUSED_TARGET;
                if (paused) {
                    run.forcePause();
                    int bytes = 1024 * 1024 + 1;
                    String head = "HTTP/1.1 200 OK\r\nContent-Length: " + bytes + "\r\nConnection: close\r\n\r\n";
                    peer.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
                    peer.getOutputStream().write(new byte[bytes]);
                    assertTrue(run.ready.await(4, TimeUnit.SECONDS));
                    assertTrue(run.isForcePaused());
                    assertEquals(0, run.getConsumedResults());
                    if (test == Case.PAUSED_AUTO) {
                        Set<File> cached = downloads();
                        cached.removeAll(before);
                        assertEquals(1, cached.size());
                        assertEquals(bytes, cached.iterator().next().length());
                    } else assertEquals(bytes, target.length());
                }
                boolean stopped = test != Case.TIMEOUT;
                if (stopped) run.stop();
                work.get(5, TimeUnit.SECONDS);
                run.verify(test.name(), path, stopped ? 1 : 2, 1, stopped);
                assertTrue(run.getBusinessWaitNanos() > 0);
                var pins = run.getTask().getActions().get(1).getPins();
                assertEquals(0, pins.get(7).getValue(PinInteger.class).intValue());
                assertTrue(pins.get(14).getValue(PinString.class).toString().isEmpty());
                if (test == Case.PAUSED_TARGET) assertEquals(1024 * 1024 + 1, target.length());
                assertEquals(before, downloads());
                if (!paused) {
                    try {
                        assertEquals(-1, reader.read());
                    } catch (SocketException reset) { /* 本机 TCP 复位也表示对端已关闭 */ }
                }
            } finally {
                if (!work.isDone()) run.stop();
                work.get(5, TimeUnit.SECONDS);
            }
        } finally {
            Files.deleteIfExists(target.toPath());
        }
    }

    @Test public void dispatchAndRelease() throws Exception {
        Bench.require("r22");
        Bench.foreground(true);
        Bench.environment();
        assertNull(MainApplication.getInstance().getService());
        assertFalse(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        try {
            retainedHeaders();
            for (String path : new String[]{"JAVA", "RUST_VM"}) {
                EngineOptions.configure(path.equals("RUST_VM"));
                invalid(path, false);
                invalid(path, true);
                broadcast(path);
                for (Case test : Case.values()) loopback(path, test);
            }
        } finally {
            EngineOptions.configure(false);
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(0, RustCore.activeHandles());
        }
    }
}
