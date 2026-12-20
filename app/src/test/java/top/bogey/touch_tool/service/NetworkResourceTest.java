package top.bogey.touch_tool.service;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.utils.HttpUtil;
import top.bogey.touch_tool.utils.WebSocketUtil;
import top.bogey.touch_tool.utils.event.EventBus;

import static org.junit.Assert.*;

/** 只使用当前测试拥有的本机回环端口，覆盖生产 OkHttp 的真实连接和关闭回调。 */
public class NetworkResourceTest {
    private static ServerSocket local() throws Exception {
        ServerSocket socket = new ServerSocket(0, 3, InetAddress.getByName("127.0.0.1"));
        socket.setSoTimeout(5000);
        return socket;
    }

    // 不使用外部服务，按 WebSocket 标准握手后交付一条文本消息。
    private static void handshake(Socket peer) throws Exception {
        peer.setSoTimeout(3000);
        var input = new BufferedReader(new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
        String nonce = null;
        for (String line; (line = input.readLine()) != null && !line.isEmpty(); )
            if (line.startsWith("Sec-WebSocket-Key:")) nonce = line.substring(line.indexOf(':') + 1).trim();
        assertNotNull(nonce);
        String source = nonce + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
        String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                .digest(source.getBytes(StandardCharsets.US_ASCII)));
        String upgrade = "HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        peer.getOutputStream().write(upgrade.getBytes(StandardCharsets.US_ASCII));
        peer.getOutputStream().write(new byte[]{(byte) 0x81, 2, 'o', 'k'});
        peer.getOutputStream().flush();
    }

    private static void message(WebSocketUtil.Connection connection) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        WebSocketUtil.Message message;
        while ((message = connection.poll()) == null && System.nanoTime() < end) Thread.sleep(5);
        assertNotNull(connection.getError(), message);
        assertEquals("ok", message.text);
        assertTrue(connection.isOpen());
    }

    @Test public void websocketsReconnectAndFinishByOwnerWithoutGrowingListeners() throws Exception {
        String key = WebSocketUtil.connectionKey(new Object(), "run");
        int baseline = WebSocketUtil.connectionCount();
        int listeners = EventBus.get().listenerCount(EventBus.EVENT_TASK_FINISHED);
        try (ServerSocket listener = local()) {
            String url = "ws://127.0.0.1:" + listener.getLocalPort() + "/fixture";
            WebSocketUtil.Connection first = WebSocketUtil.open(key, url, Map.of());
            try (Socket a = listener.accept()) {
                handshake(a);
                message(first);
                first.watchFinish("test-one");
                first.watchFinish("test-one");
                assertEquals(listeners + 1, EventBus.get().listenerCount(EventBus.EVENT_TASK_FINISHED));
                WebSocketUtil.Connection next = WebSocketUtil.open(key, url, Map.of());
                try (Socket b = listener.accept()) {
                    handshake(b);
                    message(next);
                    assertFalse(first.isOpen());
                    next.watchFinish("test-two");
                    WebSocketUtil.discard(first);
                    EventBus.emit(EventBus.EVENT_TASK_FINISHED, "ignored", "test-one", false);
                    assertSame(next, WebSocketUtil.get(key));
                    assertEquals(listeners + 1, EventBus.get().listenerCount(EventBus.EVENT_TASK_FINISHED));
                    assertTrue(WebSocketUtil.sendText(key, "回环"));
                    EventBus.emit(EventBus.EVENT_TASK_FINISHED, "ignored", "test-two", true);
                    assertFalse(next.isOpen());
                    assertNull(WebSocketUtil.get(key));
                }
            }
        } finally {
            WebSocketUtil.closeSilently(key);
        }
        assertEquals(listeners, EventBus.get().listenerCount(EventBus.EVENT_TASK_FINISHED));
        assertEquals(baseline, WebSocketUtil.connectionCount());
    }

    @Test public void invalidWebSocketAddressAndCloseCodeDoNotLeak() throws Exception {
        String key = WebSocketUtil.connectionKey(new Object(), null);
        int baseline = WebSocketUtil.connectionCount();
        assertNotNull(WebSocketUtil.open(key, "invalid", Map.of()).getError());
        assertNull(WebSocketUtil.get(key));
        try (ServerSocket listener = local()) {
            WebSocketUtil.Connection con = WebSocketUtil.open(key, "ws://127.0.0.1:" + listener.getLocalPort(), Map.of());
            try (Socket peer = listener.accept()) {
                handshake(peer);
                message(con);
                assertThrows(IllegalArgumentException.class, () -> WebSocketUtil.close(key, 1, ""));
                assertNull(WebSocketUtil.get(key));
                assertFalse(con.isOpen());
                assertEquals(-1, peer.getInputStream().read());
            }
        } finally {
            WebSocketUtil.closeSilently(key);
        }
        assertEquals(baseline, WebSocketUtil.connectionCount());
    }

    @Test public void cancelledHttpReadClosesTheSocketAndReturns() throws Exception {
        var target = Files.createTempFile("tt-http-", ".bin");
        var token = new HttpUtil.RequestControl();
        try (ServerSocket listener = local()) {
            String url = "http://127.0.0.1:" + listener.getLocalPort() + "/";
            FutureTask<HttpUtil.HttpResponse> work = new FutureTask<>(() -> HttpUtil.downloadToFile(
                    "GET", url, "", Map.of(), 0, false, false, target.toFile(), token));
            new Thread(work, "R22-local-http").start();
            try (Socket peer = listener.accept()) {
                peer.setSoTimeout(3000);
                var input = new BufferedReader(new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
                assertTrue(input.readLine().startsWith("GET / "));
                while (!input.readLine().isEmpty()) { }
                token.cancel();
                assertEquals(0, work.get(3, TimeUnit.SECONDS).code);
                assertEquals(-1, input.read());
            }
            assertEquals(0, HttpUtil.downloadToFile("GET", "invalid", "", Map.of(), 1, false, false, target.toFile()).code);
        } finally {
            token.cancel();
            Files.deleteIfExists(target);
        }
    }

    @Test public void triggerCopiesAndHttpCompletionRemainIsolated() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("v", "first");
        var broadcast = new TaskInfoSummary.BroadcastInfo("event", "", values);
        var notice = new TaskInfoSummary.Notification(TaskInfoSummary.NotificationType.NOTIFICATION, "self", values);
        var first = new TaskInfoSummary.PendingHttpRequest(1, "GET", "/", values, "");
        values.put("v", "last");
        var second = new TaskInfoSummary.PendingHttpRequest(1, "GET", "/", values, "");
        assertEquals("first", broadcast.extras().get("v"));
        assertEquals("first", notice.content().get("v"));
        assertEquals("first", first.headers.get("v"));
        assertEquals("last", second.headers.get("v"));
        assertNull(first.await(1));
        assertFalse(first.isPending());
        first.respond(200, "text/plain", "late");
        assertNull(first.await(1));
        second.respond(201, "text/plain", "second");
        second.respond(202, "text/plain", "duplicate");
        assertEquals(201, second.await(1).code());
    }
}
