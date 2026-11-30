package top.bogey.touch_tool.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.Socket;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.mcp.McpToolRegistry;

// MCP（Streamable HTTP）端点：JSON-RPC 2.0，initialize / tools/list / tools/call / ping
public class McpEndpoint {
    // MCP 协议版本：2024-11-05 的 streamable HTTP 传输
    private final static String PROTOCOL_VERSION = "2024-11-05";
    // C3 限额：并发上限、单客户端每分钟请求上限、请求体上限由 HTTP 服务统一处理
    private final static int MAX_CONCURRENCY = 4;
    private final static int RATE_LIMIT_PER_MINUTE = 120;

    private static final AtomicInteger running = new AtomicInteger(0);
    // 客户端地址 → [窗口起始毫秒, 本窗口内请求数]
    private static final Map<String, long[]> rateLimit = new ConcurrentHashMap<>();

    private McpEndpoint() {
    }

    // 处理一次 MCP 请求；body 为 JSON-RPC 文本，返回要回写的 JSON 文本（null 表示只回状态码）
    public static Result handle(String body, String remoteAddress) {
        if (running.get() >= MAX_CONCURRENCY) {
            return new Result(429, null, error(null, -32000, "busy", "并发调用超过上限"));
        }
        if (!allow(remoteAddress)) {
            return new Result(429, null, error(null, -32000, "rate_limited", "请求过于频繁"));
        }

        JsonObject request;
        try {
            JsonElement element = JsonParser.parseString(body);
            if (!element.isJsonObject()) throw new IllegalArgumentException("not object");
            request = element.getAsJsonObject();
        } catch (Exception e) {
            return new Result(400, null, error(null, -32700, "parse_error", "请求不是合法的 JSON-RPC 对象"));
        }

        String method = request.has("method") ? request.get("method").getAsString() : null;
        JsonElement id = request.get("id");
        if (method == null) {
            return new Result(400, null, error(id, -32600, "invalid_request", "缺少 method"));
        }

        // 通知类消息不需要回 result，按 MCP 约定回 202
        if (method.startsWith("notifications/")) {
            return new Result(202, null, null);
        }

        running.incrementAndGet();
        try {
            return switch (method) {
                case "initialize" -> new Result(200, sessionId(), result(id,
                        initializeResult()));
                case "ping" -> new Result(200, null, result(id, new JsonObject()));
                case "tools/list" -> new Result(200, null, result(id, toolsListResult()));
                case "tools/call" -> callTool(request, id);
                default -> new Result(200, null, error(id, -32601, "method_not_found", "不支持的方法：" + method));
            };
        } catch (Throwable e) {
            AppLog.e("MCP", "处理请求失败", e);
            return new Result(500, null, error(id, -32603, "internal_error", String.valueOf(e.getMessage())));
        } finally {
            running.decrementAndGet();
        }
    }

    // tools/call：任务在主线程启动，工具参数暂不映射针脚
    private static Result callTool(JsonObject request, JsonElement id) {
        JsonObject params = request.has("params") && request.get("params").isJsonObject()
                ? request.getAsJsonObject("params") : new JsonObject();
        String name = params.has("name") ? params.get("name").getAsString() : null;

        Task task = McpToolRegistry.find(name);
        if (task == null) {
            return new Result(200, null, error(id, -32602, "invalid_params", "未找到工具：" + name));
        }
        ManualStartAction startAction = McpToolRegistry.findStartAction(task);
        if (startAction == null) {
            return new Result(200, null, error(id, -32602, "invalid_params", "任务没有手动执行入口：" + name));
        }

        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) {
            return new Result(200, null, error(id, -32000, "service_unavailable", "无障碍服务不可用"));
        }

        // runTask 必须在主线程入口调用
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> service.runTask(task, startAction));

        JsonObject content = new JsonObject();
        content.addProperty("type", "text");
        content.addProperty("text", "已启动任务：" + task.getTitle() + "（id=" + task.getId() + "）");
        JsonArray contents = new JsonArray();
        contents.add(content);

        JsonObject resultBody = new JsonObject();
        resultBody.add("content", contents);
        resultBody.addProperty("isError", false);
        return new Result(200, null, result(id, resultBody));
    }

    private static JsonObject initializeResult() {
        JsonObject result = new JsonObject();
        result.addProperty("protocolVersion", PROTOCOL_VERSION);

        JsonObject tools = new JsonObject();
        tools.addProperty("listChanged", false);
        JsonObject capabilities = new JsonObject();
        capabilities.add("tools", tools);
        result.add("capabilities", capabilities);

        result.add("serverInfo", McpToolRegistry.serverInfo());
        return result;
    }

    private static JsonObject toolsListResult() {
        JsonObject result = new JsonObject();
        result.add("tools", McpToolRegistry.buildToolList());
        return result;
    }

    private static synchronized String sessionId() {
        return UUID.randomUUID().toString();
    }

    // 简单令牌桶：按客户端地址每分钟限流，超限直接 429
    private static boolean allow(String address) {
        if (address == null) return true;
        long now = System.currentTimeMillis();
        long[] window = rateLimit.computeIfAbsent(address, key -> new long[]{now, 0});
        synchronized (window) {
            if (now - window[0] > 60_000) {
                window[0] = now;
                window[1] = 0;
            }
            window[1]++;
            return window[1] <= RATE_LIMIT_PER_MINUTE;
        }
    }

    private static JsonObject result(JsonElement id, JsonObject result) {
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id == null ? com.google.gson.JsonNull.INSTANCE : id);
        response.add("result", result);
        return response;
    }

    private static JsonObject error(JsonElement id, int code, String message, String data) {
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        if (data != null) error.addProperty("data", data);

        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id == null ? com.google.gson.JsonNull.INSTANCE : id);
        response.add("error", error);
        return response;
    }

    // 端点处理结果：状态码、附加响应头、JSON 响应体
    public record Result(int code, String sessionId, JsonObject body) {
    }

    // 调试/自检用：当前并发与限流表大小
    public static String debugSnapshot() {
        return "running=" + running.get() + ", clients=" + rateLimit.size();
    }

    // 服务端工具摘要，供控制页展示
    public static String buildSummary() {
        return MainApplication.getInstance().getString(R.string.mcp_endpoint_summary, McpToolRegistry.size());
    }

    // 供 HttpServerService 回写：把结果写成 HTTP 响应
    public static void write(Socket socket, Result result) throws IOException {
        String contentType = "application/json; charset=utf-8";
        byte[] contentBytes = result.body() == null ? new byte[0] : result.body().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(result.code()).append(' ').append(reason(result.code())).append("\r\n");
        head.append("Content-Type: ").append(contentType).append("\r\n");
        head.append("Content-Length: ").append(contentBytes.length).append("\r\n");
        if (result.sessionId() != null) head.append("Mcp-Session-Id: ").append(result.sessionId()).append("\r\n");
        head.append("Connection: close\r\n\r\n");
        socket.getOutputStream().write(head.toString().getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        socket.getOutputStream().write(contentBytes);
        socket.getOutputStream().flush();
    }

    private static String reason(int code) {
        return switch (code) {
            case 200 -> "OK";
            case 202 -> "Accepted";
            case 400 -> "Bad Request";
            case 404 -> "Not Found";
            case 429 -> "Too Many Requests";
            case 500 -> "Internal Server Error";
            default -> "OK";
        };
    }
}
