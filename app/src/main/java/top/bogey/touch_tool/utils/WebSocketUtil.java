package top.bogey.touch_tool.utils;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.event.EventBus;
import top.bogey.touch_tool.utils.event.EventEmitter;

// WebSocket 连接池：键为「任务运行 + 连接名」，收件箱缓存收到的消息供接收卡取用
public class WebSocketUtil {
    // 单连接收件箱上限，超出丢弃最旧的（接收卡来不及取时不会无限堆内存）
    private final static int MAX_INBOX = 256;

    private static final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private static OkHttpClient client;

    private WebSocketUtil() {
    }

    // 一条收到的消息：文本消息进 text，二进制消息进 bytes
    public static class Message {
        public final boolean binary;
        public final String text;
        public final byte[] bytes;

        public Message(boolean binary, String text, byte[] bytes) {
            this.binary = binary;
            this.text = text;
            this.bytes = bytes;
        }
    }

    // 连接状态 + 收件箱
    public static class Connection {
        public final String key;

        private volatile WebSocket socket;
        private volatile boolean open = false;
        private volatile String error;
        private volatile int closeCode;
        private volatile boolean retired;
        private EventEmitter.Listener finishListener;
        private final Deque<Message> inbox = new ArrayDeque<>();

        public Connection(String key) {
            this.key = key;
        }

        // 同名重连只保留当前连接的监听，显式关闭也立即摘除。
        public synchronized void watchFinish(String runId) {
            if (retired || finishListener != null) return;
            finishListener = (event, args) -> {
                if (args.length > 1 && runId.equals(args[1])) discard(this);
            };
            EventBus.get().on(EventBus.EVENT_TASK_FINISHED, finishListener);
        }

        // 先撤销归属，再处理网络资源。迟到的 onOpen 不得复活已关闭或被替换的连接。
        private synchronized WebSocket retire() {
            retired = true;
            open = false;
            if (finishListener != null) {
                EventBus.get().off(EventBus.EVENT_TASK_FINISHED, finishListener);
                finishListener = null;
            }
            clearInbox();
            return socket;
        }

        private synchronized boolean attach(WebSocket value, boolean connected) {
            if (retired) return false;
            socket = value;
            if (connected) open = true;
            return true;
        }

        void offer(Message message) {
            synchronized (inbox) {
                if (retired) return;
                if (inbox.size() >= MAX_INBOX) inbox.pollFirst();
                inbox.addLast(message);
            }
        }

        public Message poll() {
            synchronized (inbox) {
                return inbox.pollFirst();
            }
        }

        public void clearInbox() {
            synchronized (inbox) {
                inbox.clear();
            }
        }

        public boolean isOpen() {
            return open;
        }

        public String getError() {
            return retired ? "连接已关闭" : error;
        }

        public int getCloseCode() {
            return closeCode;
        }
    }

    // 一次任务运行的连接键前缀：任务结束时按它批量释放
    public static String runPrefix(Object runnable) {
        if (runnable instanceof TaskRunnable task) {
            // 运行编号的末段是单调递增的代次。无需在连接键中保留任务标题。
            String id = task.getRunId();
            return "run" + id.substring(id.lastIndexOf('#') + 1) + ":";
        }
        return (runnable == null ? "0" : String.valueOf(System.identityHashCode(runnable))) + ":";
    }

    // 连接键：同一任务的同一次运行里同名连接共用一条；不同运行互不影响，任务结束各自释放
    public static String connectionKey(Object runnable, String name) {
        String connectionName = name == null || name.trim().isEmpty() ? "default" : name.trim();
        return runPrefix(runnable) + connectionName;
    }

    private static synchronized OkHttpClient getClient() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    // 长连接不设读超时，用 ping 探活
                    .readTimeout(0, TimeUnit.SECONDS)
                    .pingInterval(30, TimeUnit.SECONDS)
                    .build();
        }
        return client;
    }

    // 发起连接：返回连接对象，调用方轮询 isOpen()/getError() 等待结果
    public static Connection open(String key, String url, Map<String, String> headers) {
        Connection connection = new Connection(key);
        Connection previous = connections.put(key, connection);
        if (previous != null) cancel(previous);
        try {
            connect(connection, url, headers);
        } catch (IllegalArgumentException invalid) {
            connections.remove(key, connection);
            connection.error = "连接参数无效";
        } catch (RuntimeException | Error failure) {
            discard(connection);
            throw failure;
        }
        return connection;
    }

    private static void connect(Connection connection, String url, Map<String, String> headers) {
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                builder.header(entry.getKey(), entry.getValue());
            }
        }

        WebSocket socket = getClient().newWebSocket(builder.build(), new WebSocketListener() {
            @Override
            public void onOpen(WebSocket webSocket, Response response) {
                if (!connection.attach(webSocket, true)) webSocket.cancel();
            }

            @Override
            public void onMessage(WebSocket webSocket, String text) {
                connection.offer(new Message(false, text, null));
            }

            @Override
            public void onMessage(WebSocket webSocket, ByteString bytes) {
                connection.offer(new Message(true, null, bytes.toByteArray()));
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                webSocket.close(code == 1005 ? 1000 : code, reason);
                connection.open = false;
                connection.closeCode = code;
            }

            @Override
            public void onClosed(WebSocket webSocket, int code, String reason) {
                connection.open = false;
                connection.closeCode = code;
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                connection.open = false;
                connection.error = t == null ? "连接失败" : "连接失败 " + t.getClass().getSimpleName();
            }
        });

        if (!connection.attach(socket, false)) socket.cancel();
    }

    public static Connection get(String key) {
        return key == null ? null : connections.get(key);
    }

    public static boolean sendText(String key, String text) {
        Connection connection = get(key);
        if (connection == null || connection.socket == null || !connection.open) return false;
        return connection.socket.send(text == null ? "" : text);
    }

    public static boolean sendBytes(String key, byte[] data) {
        Connection connection = get(key);
        if (connection == null || connection.socket == null || !connection.open) return false;
        return connection.socket.send(ByteString.of(data == null ? new byte[0] : data));
    }

    public static boolean close(String key, int code, String reason) {
        Connection connection = connections.remove(key);
        if (connection == null) return false;
        WebSocket socket = connection.retire();
        if (socket == null) return false;
        boolean closing = false;
        try {
            closing = socket.close(code, reason == null ? "" : reason);
            return closing;
        } finally {
            if (!closing) socket.cancel();
        }
    }

    // 任务结束/重连前的静默释放
    public static void closeSilently(String key) {
        Connection connection = connections.remove(key);
        if (connection != null) cancel(connection);
    }

    private static void cancel(Connection connection) {
        WebSocket socket = connection.retire();
        if (socket != null) socket.cancel();
    }

    // 旧请求失败或被停止时只能收回自己的连接，同名的新连接仍独立有效。
    public static void discard(Connection connection) {
        if (connections.remove(connection.key, connection)) cancel(connection);
    }

    // 按运行释放全部连接：连接键前缀是运行标识
    public static void closeByPrefix(String prefix) {
        if (prefix == null || prefix.isEmpty()) return;
        connections.forEach((key, connection) -> {
            if (key.startsWith(prefix)) discard(connection);
        });
    }

    // 二进制消息转 base64，供文本输出针脚使用
    public static String toBase64(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
    }

    // base64 文本流转回字节
    public static byte[] fromBase64(String text) {
        if (text == null || text.isEmpty()) return new byte[0];
        try {
            return android.util.Base64.decode(text, android.util.Base64.DEFAULT);
        } catch (Exception e) {
            return new byte[0];
        }
    }

    // 调试用：当前连接数
    public static int connectionCount() {
        return connections.size();
    }
}
