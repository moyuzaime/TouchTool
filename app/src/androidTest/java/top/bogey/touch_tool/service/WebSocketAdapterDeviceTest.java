package top.bogey.touch_tool.service;

import android.security.NetworkSecurityPolicy;

import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.network.WebSocketCloseAction;
import top.bogey.touch_tool.bean.action.network.WebSocketConnectAction;
import top.bogey.touch_tool.bean.action.network.WebSocketReceiveAction;
import top.bogey.touch_tool.bean.action.network.WebSocketSendAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.utils.WebSocketUtil;
import top.bogey.touch_tool.utils.event.EventBus;

import static org.junit.Assert.*;

/** R22 真实 WebSocket 升级及单帧对照。只访问测试自建的回环监听。 */
public final class WebSocketAdapterDeviceTest {
    private enum Case { TEXT, BINARY, TIMEOUT, REJECT, STOP_CONNECT, STOP_RECEIVE }

    private static final String MARKER = UUID.randomUUID().toString();
    private static final byte[] BINARY = {0, 1, (byte) 0xfe, (byte) 0xff};
    private static final String TEXT = "回环 🧭";

    private static final class Probe extends TaskRunnable {
        final CountDownLatch waiting = new CountDownLatch(1);
        int logs;

        Probe(Task task) {
            super(task, (ManualStartAction) task.getActions().get(0));
            setDebug(false);
        }

        @Override public void addLog(String log) { logs++; }

        @Override public void sleep(long millis) {
            if (getProgress() == 3) waiting.countDown();
            super.sleep(millis);
        }
    }

    // 失败出口独立接线。连接被拒时，发送与接收也应各自命中失败出口。
    private static Probe task(int port, Case test) throws Exception {
        Task task = Bench.chain(0, false);
        WebSocketConnectAction connect = new WebSocketConnectAction();
        connect.getPins().get(3).getValue(PinString.class).setValue("ws://127.0.0.1:" + port + "/" + MARKER);
        PinMap headers = connect.getPins().get(4).getValue(PinMap.class);
        headers.put(null, new PinString("ignored"));
        headers.put(new PinString("X-Absent"), null);
        headers.put(new PinString("X-Empty"), new PinString(""));
        headers.put(new PinString("X-R22"), new PinString(MARKER));
        connect.getPins().get(5).getValue(PinInteger.class).setValue(8);
        WebSocketSendAction send = new WebSocketSendAction();
        boolean binary = test == Case.BINARY;
        send.getPins().get(3).getValue(PinString.class).setValue(binary ? Base64.getEncoder().encodeToString(BINARY) : TEXT);
        send.getPins().get(4).getValue(PinBoolean.class).setValue(binary);
        WebSocketReceiveAction receive = new WebSocketReceiveAction();
        receive.getPins().get(3).getValue(PinInteger.class).setValue(test == Case.TIMEOUT ? 1 : 8);
        WebSocketCloseAction close = new WebSocketCloseAction();
        DelayAction end = new DelayAction();
        end.getDelay().setValue(new PinValueArea(0, 0));
        task.addAction(connect);
        task.addAction(send);
        task.addAction(receive);
        task.addAction(close);
        task.addAction(end);
        ((ManualStartAction) task.getActions().get(0)).getExecutePin().mutualAddLink(task, connect.getInPin());
        boolean rejected = test == Case.REJECT;
        (rejected ? connect.getPins().get(8) : connect.getOutPin()).mutualAddLink(task, send.getInPin());
        (rejected ? send.getPins().get(5) : send.getOutPin()).mutualAddLink(task, receive.getInPin());
        (rejected || test == Case.TIMEOUT ? receive.getPins().get(6) : receive.getOutPin())
                .mutualAddLink(task, close.getInPin());
        close.getOutPin().mutualAddLink(task, end.getInPin());
        return new Probe(task);
    }

    // 对端按标准 WebSocket 握手计算接受值，握手完成前客户端不会发送消息。
    private static void handshake(Socket peer, Case test) throws Exception {
        peer.setSoTimeout(4500);
        assertTrue(peer.getInetAddress().isLoopbackAddress());
        var input = new BufferedReader(new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
        assertEquals("GET /" + MARKER + " HTTP/1.1", input.readLine());
        String nonce = null;
        boolean marker = false, empty = false;
        for (String line; (line = input.readLine()) != null && !line.isEmpty(); ) {
            if (line.startsWith("Sec-WebSocket-Key:")) nonce = line.substring(line.indexOf(':') + 1).trim();
            assertFalse(line.startsWith("X-Absent:"));
            if (line.trim().equals("X-Empty:")) empty = true;
            if (line.equalsIgnoreCase("X-R22: " + MARKER)) marker = true;
        }
        assertNotNull(nonce);
        assertTrue(marker && empty);
        if (test == Case.STOP_CONNECT) return;
        String response = "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        if (test != Case.REJECT) {
            String source = nonce + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
            String value = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest(source.getBytes(StandardCharsets.US_ASCII)));
            response = "HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
                    + "Sec-WebSocket-Accept: " + value + "\r\n\r\n";
        }
        peer.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
        peer.getOutputStream().flush();
    }

    // 仅接收夹具约定的小消息。核对终包、类型、掩码与原文后按需返回一帧。
    private static byte[] clientFrame(Socket peer, int opcode) throws Exception {
        var stream = new DataInputStream(peer.getInputStream());
        assertEquals(0x80 | opcode, stream.readUnsignedByte());
        int length = stream.readUnsignedByte();
        assertTrue((length & 0x80) != 0);
        length &= 0x7f;
        assertTrue(length < 126);
        byte[] mask = new byte[4];
        stream.readFully(mask);
        byte[] payload = new byte[length];
        stream.readFully(payload);
        for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
        return payload;
    }

    private static void serverFrame(Socket peer, int opcode, byte[] payload) throws Exception {
        var out = peer.getOutputStream();
        out.write(0x80 | opcode);
        out.write(payload.length);
        out.write(payload);
        out.flush();
    }

    private static void verify(String path, Case test) throws Exception {
        int sockets = WebSocketUtil.connectionCount();
        int listeners = EventBus.get().listenerCount(EventBus.EVENT_TASK_FINISHED);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(5000);
            URI endpoint = URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/" + MARKER);
            assertTrue(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(endpoint.getHost()));
            ProxySelector selector = ProxySelector.getDefault();
            assertTrue(selector == null || selector.select(endpoint).stream().allMatch(p -> p.type() == Proxy.Type.DIRECT));
            Probe run = task(listener.getLocalPort(), test);
            FutureTask<Void> work = new FutureTask<>(run, null);
            new Thread(work, "r22-ws").start();
            try (Socket peer = listener.accept()) {
                handshake(peer, test);
                boolean stopped = test == Case.STOP_CONNECT || test == Case.STOP_RECEIVE;
                boolean updated = test != Case.STOP_CONNECT && test != Case.REJECT;
                boolean binary = test == Case.BINARY;
                if (updated) {
                    int opcode = binary ? 2 : 1;
                    assertArrayEquals(binary ? BINARY : TEXT.getBytes(StandardCharsets.UTF_8), clientFrame(peer, opcode));
                    if (test == Case.STOP_RECEIVE) assertTrue(run.waiting.await(3, TimeUnit.SECONDS));
                    else {
                        if (test != Case.TIMEOUT) serverFrame(peer, opcode, binary ? BINARY : "确认".getBytes(StandardCharsets.UTF_8));
                        byte[] close = clientFrame(peer, 8);
                        assertArrayEquals(new byte[]{3, (byte) 232}, close);
                        serverFrame(peer, 8, close);
                    }
                }
                if (stopped) run.stop();
                work.get(5, TimeUnit.SECONDS);
                assertTrue(run.isFinished());
                assertEquals(stopped, run.isStopped());
                assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
                assertEquals(test == Case.STOP_CONNECT ? 1 : stopped ? 3 : 5, run.getProgress());
                assertEquals(stopped ? 0 : 1, run.getBusinessCalls());
                assertEquals(run.getBusinessCalls(), run.getConsumedResults());
                var actions = run.getTask().getActions();
                assertEquals(updated, actions.get(1).getPins().get(7).getValue(PinBoolean.class).getValue());
                var result = actions.get(3).getPins();
                assertEquals(binary, result.get(5).getValue(PinBoolean.class).getValue());
                assertEquals(binary ? Base64.getEncoder().encodeToString(BINARY) : test == Case.TEXT ? "确认" : "",
                        result.get(4).getValue(PinString.class).toString());
                if (test == Case.REJECT) assertTrue(run.logs >= 3);
                if (stopped) {
                    try {
                        assertEquals(-1, peer.getInputStream().read());
                    } catch (SocketException reset) { /* TCP 复位表示连接已撤销 */ }
                }
                assertNull(WebSocketUtil.get(WebSocketUtil.connectionKey(run, "default")));
                assertEquals(sockets, WebSocketUtil.connectionCount());
                assertEquals(listeners, EventBus.get().listenerCount(EventBus.EVENT_TASK_FINISHED));
                assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
                EngineOptions.trim();
                assertEquals(0, EngineOptions.leasedBytes());
                assertEquals(0, RustCore.activeHandles());
                Bench.emit(new JSONObject().put("kind", "websocket").put("case", test.name()).put("path", path)
                        .put("steps", run.getProgress()).put("calls", run.getBusinessCalls())
                        .put("stopped", stopped).put("sockets", sockets).put("listeners", listeners));
            } finally {
                if (!work.isDone()) run.stop();
                work.get(5, TimeUnit.SECONDS);
                WebSocketUtil.closeByPrefix(WebSocketUtil.runPrefix(run));
            }
        }
    }

    @Test public void loopback() throws Exception {
        Bench.require("r22");
        Bench.foreground(true);
        Bench.environment();
        assertNull(MainApplication.getInstance().getService());
        assertFalse(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        try {
            for (String path : new String[]{"JAVA", "JAVA_FALLBACK"}) {
                EngineOptions.configure(!path.equals("JAVA"));
                for (Case test : Case.values()) verify(path, test);
            }
        } finally {
            EngineOptions.configure(false);
        }
    }
}
