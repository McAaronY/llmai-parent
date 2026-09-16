package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yangyun.llmai.ai.config.HttpToolProperties;
import com.yangyun.llmai.ai.config.ToolCacheProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP 工具测试：用 JDK 自带的本地 HttpServer（不连外网、不引新依赖）。
 *
 * <p>覆盖三件事：① 安全闸门（内网/黑白名单/开关）；② 资源闸门（字节、字符、请求体、重定向跳数、超时）；
 * ③ 回喂给大模型的文案是否带着「下一步该怎么做」，以及老实现里那几个必挂的坑
 * （数字型 header/queryParam、GET 带 body、POST 不带 body）。</p>
 */
class OkHttpToolTest {

    /** 每个请求在服务端侧被记录下来的样子 */
    private record Seen(String method, String path, String query, Map<String, String> headers, String body) {
    }

    private HttpServer server;
    private String base;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final AtomicInteger hits = new AtomicInteger();

    /** 默认放行内网：测试服务在 127.0.0.1 上；需要验证 SSRF 拦截时另建一份配置 */
    private HttpToolProperties props;
    private OkHttpTool tool;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        server.createContext("/echo", exchange -> {
            hits.incrementAndGet();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> headers = new java.util.LinkedHashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), String.join(",", v)));
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getRawQuery(), headers, body));
            respond(exchange, 200, "application/json",
                    "{\"ok\":true,\"method\":\"" + exchange.getRequestMethod()
                            + "\",\"query\":\"" + nullToEmpty(exchange.getRequestURI().getRawQuery())
                            + "\",\"path\":\"" + exchange.getRequestURI().getPath()
                            + "\",\"body\":" + jsonString(body)
                            + ",\"xCustom\":" + jsonString(headers.getOrDefault("x-custom", "")) + "}");
        });

        server.createContext("/text", exchange -> {
            hits.incrementAndGet();
            respond(exchange, 200, "text/plain; charset=utf-8", "正文内容 OK");
        });

        server.createContext("/huge", exchange -> {
            hits.incrementAndGet();
            respond(exchange, 200, "text/plain", "x".repeat(300_000));
        });

        server.createContext("/image", exchange -> {
            hits.incrementAndGet();
            respond(exchange, 200, "image/png", new String(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));
        });

        server.createContext("/server-error", exchange -> {
            hits.incrementAndGet();
            respond(exchange, 503, "application/json", "{\"error\":\"upstream down\"}");
        });

        server.createContext("/redirect-once", exchange -> {
            hits.incrementAndGet();
            exchange.getResponseHeaders().add("Location", base + "/echo?hop=2");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        server.createContext("/redirect-loop", exchange -> {
            hits.incrementAndGet();
            exchange.getResponseHeaders().add("Location", base + "/redirect-loop");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        server.createContext("/slow", exchange -> {
            hits.incrementAndGet();
            try {
                Thread.sleep(2500);
                respond(exchange, 200, "text/plain", "太晚了");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (java.io.IOException e) {
                // 客户端已经超时断开，这里正常，别再往上抛
            }
        });

        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        if (tool != null) {
            tool.shutdown();
        }
    }

    /** 换配置时把上一个客户端的连接池收掉，别在测试里留线程 */
    private void setUpWith(HttpToolProperties p) {
        if (tool != null) {
            tool.shutdown();
        }
        props = p;
        tool = new OkHttpTool(props, new ObjectMapper());
    }

    @BeforeEach
    void setUpTool() {
        setUpWith(defaultProps());
    }

    private static HttpToolProperties defaultProps() {
        HttpToolProperties p = new HttpToolProperties();
        p.setAllowPrivateNetwork(true);
        return p;
    }

    // ==================== 安全闸门 ====================

    @Test
    @DisplayName("默认配置拦住本机地址（防 SSRF），并说明怎么放开")
    void blocksPrivateAddressByDefault() {
        setUpWith(new HttpToolProperties()); // allowPrivateNetwork 默认 false

        String out = tool.httpGet(base + "/text", null, null);

        assertThat(out).startsWith(OkHttpTool.PREFIX_BLOCKED);
        assertThat(out).contains("内网/回环").contains("allow-private-network");
        assertThat(hits.get()).as("被拦下就不能真的发出去").isZero();
    }

    @Test
    @DisplayName("黑名单命中直接拒绝；白名单之外的域名也拒绝")
    void denyAndAllowHostLists() {
        HttpToolProperties p = defaultProps();
        p.setDenyHosts(List.of("*.internal.com"));
        HttpUrlGuard denyGuard = new HttpUrlGuard(p);
        assertThat(denyGuard.check("https", "aone.internal.com")).contains("黑名单");
        assertThat(denyGuard.check("https", "example.com")).isNull();

        p.setAllowHosts(List.of("api.example.com"));
        HttpUrlGuard allowGuard = new HttpUrlGuard(p);
        assertThat(allowGuard.check("https", "evil.com")).contains("白名单");
        assertThat(allowGuard.check("https", "api.example.com")).isNull();
    }

    @Test
    @DisplayName("只允许 http/https：file:// 之类直接拒绝")
    void onlyAllowedSchemes() {
        HttpUrlGuard guard = new HttpUrlGuard(defaultProps());

        assertThat(guard.check("file", "/etc/passwd")).contains("协议");
        assertThat(guard.check("http", "127.0.0.1")).isNull();

        HttpToolProperties p = defaultProps();
        p.setAllowedSchemes(List.of("https"));
        assertThat(new HttpUrlGuard(p).check("http", "127.0.0.1")).contains("协议");
    }

    @Test
    @DisplayName("工具开关关掉：一个请求都不发，只回「未启用」")
    void disabledToolNeverSends() {
        HttpToolProperties p = defaultProps();
        p.setEnabled(false);
        setUpWith(p);

        assertThat(tool.httpGet(base + "/text", null, null)).startsWith(OkHttpTool.PREFIX_DISABLED);
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("模型传入的 Host / Content-Length 头被忽略，普通头照发")
    void blockedHeadersAreDropped() {
        String out = tool.httpGet(base + "/echo",
                Map.of("Host", "evil.example.com", "Content-Length", "0", "X-Custom", "kept"), Map.of("page", 1));

        Seen seen0 = seen.get(0);
        assertThat(seen0.headers().get("host")).doesNotContain("evil.example.com").contains("127.0.0.1");
        assertThat(seen0.headers()).doesNotContainKey("content-length");
        assertThat(out).as("自定义头确实送到了服务端").contains("\"xCustom\":\"kept\"");
    }

    // ==================== 资源闸门 ====================

    @Test
    @DisplayName("正文超过字符上限：截断并明确告诉模型「后面没了」")
    void capsResponseChars() {
        HttpToolProperties p = defaultProps();
        p.setMaxResponseChars(500);
        setUpWith(p);

        String out = tool.httpGet(base + "/huge", null, null);

        assertThat(out).contains("【HTTP 200】").contains("正文过长");
        assertThat(out).hasSizeLessThan(2000);
    }

    @Test
    @DisplayName("响应超过字节上限：停止读取，不把 30 万字读进内存")
    void capsResponseBytes() {
        HttpToolProperties p = defaultProps();
        p.setMaxResponseBytes(1000);
        p.setMaxResponseChars(0); // 只看字节闸门
        setUpWith(p);

        String out = tool.httpGet(base + "/huge", null, null);

        assertThat(out).contains("正文过长");
        assertThat(out).hasSizeLessThan(5000);
    }

    @Test
    @DisplayName("二进制响应只回类型，不吐乱码")
    void binaryContentSkipped() {
        String out = tool.httpGet(base + "/image", null, null);

        assertThat(out).contains("二进制").doesNotContain("响应正文");
    }

    @Test
    @DisplayName("请求体超过上限直接拒绝（不截半截发出去）")
    void oversizedRequestBodyRejected() {
        HttpToolProperties p = defaultProps();
        p.setMaxRequestChars(100);
        setUpWith(p);

        String out = tool.httpRequest(base + "/echo", "POST", null, null, Map.of("text", "y".repeat(500)), null);

        assertThat(out).startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("max-request-chars");
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("重定向逐跳跟随，并在结果里写明经过几跳")
    void followsRedirectHopByHop() {
        String out = tool.httpRequest(base + "/redirect-once", "GET", null, null, null, null);

        assertThat(out).contains("经过 1 次重定向").contains("hop=2");
        assertThat(hits.get()).as("首跳 + 重定向一跳").isEqualTo(2);
        assertThat(seen).as("只有第二跳落到 /echo").hasSize(1);
    }

    @Test
    @DisplayName("重定向环最多跟 max-redirects 跳就停")
    void stopsAfterMaxRedirects() {
        HttpToolProperties p = defaultProps();
        p.setMaxRedirects(2);
        setUpWith(p);

        String out = tool.httpGet(base + "/redirect-loop", null, null);

        assertThat(out).as("跟到上限后把 3xx 原样回给模型").contains("【HTTP 302】");
        assertThat(hits.get()).isEqualTo(3); // 首跳 + 2 次跟随
    }

    @Test
    @DisplayName("读超时给「网络超时」而不是裸异常")
    void timeoutGivesReadableReason() {
        HttpToolProperties p = defaultProps();
        p.setReadTimeoutSeconds(1);
        p.setCallTimeoutSeconds(0);
        setUpWith(p);

        String out = tool.httpGet(base + "/slow", null, null);

        assertThat(out).startsWith(OkHttpTool.PREFIX_FAILED).contains("超时").contains("不要再");
    }

    // ==================== 入参校验（老实现的三个必挂点） ====================

    @Test
    @DisplayName("url 为空 / 不是 http(s) 地址：给可读的补参提示")
    void validatesUrl() {
        assertThat(tool.httpGet(null, null, null)).startsWith(OkHttpTool.PREFIX_BAD_ARGS);
        assertThat(tool.httpGet("   ", null, null)).startsWith(OkHttpTool.PREFIX_BAD_ARGS);
        assertThat(tool.httpGet("example.com/api", null, null))
                .startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("http://");
    }

    @Test
    @DisplayName("queryParams / headers 的值是数字或数组也不会炸（老实现 ClassCastException）")
    void coercesNonStringParamValues() {
        String out = tool.httpGet(base + "/echo", Map.of("X-Retry", 3),
                Map.of("page", 1, "tags", List.of("a", "b")));

        assertThat(out).contains("【HTTP 200】").contains("\"ok\":true");
        assertThat(seen.get(0).query()).contains("page=1").contains("tags=a").contains("tags=b");
    }

    @Test
    @DisplayName("不支持的 method 直接拒绝，不会打到 OkHttp 的 IllegalArgumentException")
    void rejectsUnsupportedMethod() {
        String out = tool.httpRequest(base + "/echo", "TRACE", null, null, null, null);

        assertThat(out).startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("TRACE");
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("GET 带请求体 / body 与 formParams 同时给：都拒绝且不发请求")
    void rejectsBadBodyCombinations() {
        assertThat(tool.httpRequest(base + "/echo", "GET", null, null, Map.of("a", 1), null))
                .startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("不能带请求体");
        assertThat(tool.httpRequest(base + "/echo", "POST", null, null, Map.of("a", 1), Map.of("b", 2)))
                .startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("二选一");
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("POST 不带 body 也能发出去（老实现会被 OkHttp 抛「must have a request body」）")
    void postWithoutBodySendsEmptyBody() {
        String out = tool.httpRequest(base + "/echo", "POST", null, null, null, null);

        assertThat(out).contains("【HTTP 200】");
        assertThat(seen.get(0).method()).isEqualTo("POST");
    }

    // ==================== 正常链路 ====================

    @Test
    @DisplayName("httpGet 拿到 JSON：状态、content-type、用时、正文一起回喂")
    void getReturnsReadableResult() {
        String out = tool.httpGet(base + "/echo?page=2", null, null);

        assertThat(out).contains("【HTTP 200】").contains("GET").contains(base.replace("http://", ""));
        assertThat(out).contains("content-type: application/json").contains("\"ok\":true");
        assertThat(out).contains("page=2");
    }

    @Test
    @DisplayName("httpPostJson：JSON 体原样送到服务端")
    void postJsonSendsBody() {
        String out = tool.httpRequest(base + "/echo", "POST", null, null, Map.of("title", "博客标题"), null);

        assertThat(out).contains("【HTTP 200】");
        Seen seen0 = seen.get(0);
        assertThat(seen0.method()).isEqualTo("POST");
        assertThat(seen0.body()).contains("\"title\"").contains("博客标题");
        assertThat(seen0.headers().get("content-type")).contains("application/json");
    }

    @Test
    @DisplayName("formParams 走 x-www-form-urlencoded 编码")
    void postFormSendsFormEncoding() {
        String out = tool.httpRequest(base + "/echo", "POST", null, null, null, Map.of("user", "abc123"));

        assertThat(out).contains("【HTTP 200】");
        Seen seen0 = seen.get(0);
        assertThat(seen0.headers().get("content-type")).contains("application/x-www-form-urlencoded");
        assertThat(seen0.body()).isEqualTo("user=abc123");
    }

    @Test
    @DisplayName("服务端 5xx：把错误原文和「不要重发」一起回喂")
    void serverErrorGivesNextStep() {
        String out = tool.httpGet(base + "/server-error", null, null);

        assertThat(out).contains("【HTTP 503】").contains("upstream down").contains("不要");
    }

    // ==================== 与 functionCall 缓存的配合 ====================

    @Test
    @DisplayName("httpGet 结果进缓存；httpRequest（写操作）第二次仍真发")
    void writeToolNeverUsesCache() {
        ObjectMapper om = new ObjectMapper();
        ToolCacheProperties cacheProps = new ToolCacheProperties(); // 默认开启，ttl 300s
        ToolFactory factory = new ToolFactory(om, cacheProps);
        new AgentToolAnnotationProcessor(factory, om)
                .postProcessAfterInitialization(tool, "okHttpTool");

        String url = base + "/echo?k=1";
        // 同一参数调两次 httpGet：第二次命中缓存，服务端只被打一次
        factory.invoke(OkHttpTool.TOOL_GET, "{\"url\":\"" + url + "\"}");
        factory.invoke(OkHttpTool.TOOL_GET, "{\"url\":\"" + url + "\"}");
        assertThat(hits.get()).as("httpGet 命中 functionCall 缓存").isEqualTo(1);

        // httpRequest 标了 cacheable=false：两次都真发
        factory.invoke(OkHttpTool.TOOL_REQUEST, "{\"url\":\"" + url + "\",\"method\":\"DELETE\"}");
        factory.invoke(OkHttpTool.TOOL_REQUEST, "{\"url\":\"" + url + "\",\"method\":\"DELETE\"}");
        assertThat(hits.get()).as("httpRequest 有副作用，绝不能复用缓存").isEqualTo(3);
        factory.toolCache().clear();
    }

    @Test
    @DisplayName("两个 function 的 schema 必须是合法 JSON（注解扫描阶段就会解析）")
    void schemasAreValidJson() throws Exception {
        ObjectMapper om = new ObjectMapper();
        int checked = 0;
        for (java.lang.reflect.Method m : OkHttpTool.class.getDeclaredMethods()) {
            com.yangyun.llmai.annotation.AgentTool at = m.getAnnotation(com.yangyun.llmai.annotation.AgentTool.class);
            if (at == null) {
                continue;
            }
            var node = om.readTree(at.schema());
            assertThat(node.path("type").asText()).isEqualTo("object");
            assertThat(node.path("properties").isEmpty()).isFalse();
            // 形参顺序与 schema 属性顺序一一对应（都是按名字取值，顺序对齐只为可读性）
            assertThat(node.path("required").isArray()).isTrue();
            checked++;
        }
        assertThat(checked).as("两个 function 都检查到").isEqualTo(2);
    }

    // ==================== 辅助 ====================

    private static void respond(HttpExchange exchange, int status, String contentType, String body)
            throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 把任意文本安全地塞进 JSON 字符串值里 */
    private static String jsonString(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "").replace("\n", "\\n") + "\"";
    }
}
