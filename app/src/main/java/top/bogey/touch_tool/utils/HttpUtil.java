package top.bogey.touch_tool.utils;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public class HttpUtil {
    // OkHttp 客户端单例，每次请求基于它派生客户端，共享连接池与调度器
    private static final OkHttpClient client = new OkHttpClient();
    // 空请求体：OkHttp 的 POST/PUT/PATCH 必须携带请求体对象
    private static final RequestBody EMPTY_BODY = RequestBody.create(new byte[0], null);

    // HTTP 请求结果
    public static class HttpResponse {
        public final int code;
        public final Map<String, String> headers;
        public final String body;
        // 异常信息，成功时为 null
        public final String error;

        public HttpResponse(int code, Map<String, String> headers, String body, String error) {
            this.code = code;
            this.headers = headers;
            this.body = body;
            this.error = error;
        }
    }

    // 发起一次同步 HTTP 请求，调用方需保证在后台线程执行
    public static HttpResponse request(String method, String url, String body, Map<String, String> headers, int timeoutSeconds, boolean ignoreSsl, boolean followRedirect) {
        // 连接与读取超时，<=0 时按 30 秒处理
        int timeout = timeoutSeconds <= 0 ? 30 : timeoutSeconds;
        OkHttpClient.Builder builder = client.newBuilder()
                .connectTimeout(timeout, TimeUnit.SECONDS)
                .readTimeout(timeout, TimeUnit.SECONDS)
                // 整体超时按原始值设置，<=0 表示不限制整体超时
                .callTimeout(Math.max(timeoutSeconds, 0), TimeUnit.SECONDS)
                .followRedirects(followRedirect)
                .followSslRedirects(followRedirect);

        // 忽略 SSL 校验时信任所有证书与主机名
        if (ignoreSsl) {
            X509TrustManager trustManager = new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            };
            try {
                SSLContext sslContext = SSLContext.getInstance("TLS");
                sslContext.init(null, new TrustManager[]{trustManager}, new SecureRandom());
                builder.sslSocketFactory(sslContext.getSocketFactory(), trustManager);
            } catch (GeneralSecurityException ignored) {
                // TLS 协议必然存在，忽略
            }
            builder.hostnameVerifier((hostname, session) -> true);
        }

        try {
            // 仅当 body 非空时构造请求体，Content-Type 优先取请求头里的值
            RequestBody requestBody = null;
            if (body != null && !body.isEmpty()) {
                String contentType = headers != null ? headers.get("Content-Type") : null;
                if (contentType == null || contentType.isEmpty()) contentType = "application/json; charset=utf-8";
                requestBody = RequestBody.create(body, MediaType.parse(contentType));
            }

            Request.Builder requestBuilder = new Request.Builder().url(url);
            switch (method) {
                case "GET" -> requestBuilder.get();
                case "HEAD" -> requestBuilder.head();
                // POST/PUT/PATCH 必须带请求体对象，body 为空时给空体
                case "POST" -> requestBuilder.post(requestBody == null ? EMPTY_BODY : requestBody);
                case "PUT" -> requestBuilder.put(requestBody == null ? EMPTY_BODY : requestBody);
                case "PATCH" -> requestBuilder.patch(requestBody == null ? EMPTY_BODY : requestBody);
                case "DELETE" -> requestBuilder.delete(requestBody);
                default -> requestBuilder.method(method, requestBody == null ? EMPTY_BODY : requestBody);
            }

            // 请求头逐项添加
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    requestBuilder.header(entry.getKey(), entry.getValue());
                }
            }

            // 同步执行请求，关闭响应时自动关闭响应体
            try (Response response = builder.build().newCall(requestBuilder.build()).execute()) {
                // 响应头遍历，同名头取第一个值
                Map<String, String> responseHeaders = new LinkedHashMap<>();
                Headers responseHeaderList = response.headers();
                for (int i = 0; i < responseHeaderList.size(); i++) {
                    String name = responseHeaderList.name(i);
                    if (!responseHeaders.containsKey(name)) {
                        responseHeaders.put(name, responseHeaderList.value(i));
                    }
                }
                // 读取响应体
                ResponseBody responseBody = response.body();
                String responseBodyText = responseBody == null ? "" : responseBody.string();
                return new HttpResponse(response.code(), responseHeaders, responseBodyText, null);
            }
        } catch (Exception e) {
            // 请求失败：状态码置 0，记录异常信息
            return new HttpResponse(0, new HashMap<>(), "", e.getMessage());
        }
    }
}
