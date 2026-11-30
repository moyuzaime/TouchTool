package top.bogey.touch_tool.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

// MCP 端点的协议分支：只覆盖不依赖 Android 的路径（解析错误、未知方法、通知）
public class McpEndpointTest {

    @Test
    public void parseErrorReturnsJsonRpcError() {
        McpEndpoint.Result result = McpEndpoint.handle("not-json", "127.0.0.1");

        assertEquals(400, result.code());
        assertNotNull(result.body());
        JsonObject error = result.body().getAsJsonObject("error");
        assertEquals(-32700, error.get("code").getAsInt());
    }

    @Test
    public void unknownMethodReturnsMethodNotFound() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/unknown\"}";

        McpEndpoint.Result result = McpEndpoint.handle(body, "127.0.0.2");

        assertEquals(200, result.code());
        JsonObject response = result.body();
        assertEquals(7, response.get("id").getAsInt());
        assertEquals(-32601, response.getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void notificationAcceptedWithoutBody() {
        String body = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}";

        McpEndpoint.Result result = McpEndpoint.handle(body, "127.0.0.3");

        assertEquals(202, result.code());
        assertNull(result.body());
    }

    @Test
    public void missingMethodReturnsInvalidRequest() {
        McpEndpoint.Result result = McpEndpoint.handle("{\"jsonrpc\":\"2.0\",\"id\":1}", "127.0.0.4");

        assertEquals(400, result.code());
        assertEquals(-32600, result.body().getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void rateLimitedClientGets429() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"unknown\"}";
        String address = "10.0.0.9";

        // 连续打满一分钟额度，之后再请求应被限流
        int lastCode = 200;
        for (int i = 0; i < 130; i++) {
            lastCode = McpEndpoint.handle(body, address).code();
            if (lastCode == 429) break;
        }

        assertEquals(429, lastCode);
    }

    @Test
    public void responseBodyIsUtf8Json() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"nope\"}";
        McpEndpoint.Result result = McpEndpoint.handle(body, "127.0.0.5");

        assertNotNull(result.body());
        assertTrue(result.body().toString().contains("\"jsonrpc\":\"2.0\""));
        assertTrue(new String(result.body().toString().getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)
                .contains("\"id\":2"));
    }
}
