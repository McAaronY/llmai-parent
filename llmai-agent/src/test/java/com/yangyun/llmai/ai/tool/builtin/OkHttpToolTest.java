package com.yangyun.llmai.ai.tool.builtin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yangyun.llmai.ai.config.HttpToolProperties;
import com.yangyun.llmai.ai.config.ToolCacheProperties;
import com.yangyun.llmai.ai.tool.AgentToolAnnotationProcessor;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP 工具测试：用 JDK 自带的本地 HttpServer（不连外网、不引新依赖）。
 *
 * <p>覆盖三件事：① 安全闸门（内网/黑白名单/开关）；② 资源闸门（字节、字符、请求体、重定向跳数、超时）；
 * ③ 回喂给大模型的文案是否带着「下一步该怎么做」、以及 {@link ToolOutcome} 的可重试标记是否正确
 * ——2026-09-16 那次「一个拼错的域名被绕成 9 轮」就是因为失败结果没标成不可重试。</p>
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
            Map<String, String> headers = new LinkedHashMap<>();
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

        // 两跳：POST → 302 降级成 GET → 第二跳再回 307。
        // 回归 2026-09-16 的 bug：第二跳 307 时把原 body 挂到 GET 上，OkHttp 直接抛
        // "method GET must not have a request body."
        server.createContext("/redirect-post", exchange -> {
            hits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestURI().getPath().equals("/redirect-post")) {
                exchange.getResponseHeaders().add("Location", base + "/redirect-post/final");
                exchange.sendResponseHeaders(302, -1);
            } else {
                exchange.getResponseHeaders().add("Location", base + "/echo?last=1");
                exchange.sendResponseHeaders(307, -1);
            }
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
        tool = new OkHttpTool(defaultProps(), new ObjectMapper());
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

    private static HttpToolProperties defaultProps() {
        HttpToolProperties p = new HttpToolProperties();
        p.setAllowPrivateNetwork(true);
        return p;
    }

    private String get(String url) {
        return tool.httpGet(url, null, null).textOrEmpty();
    }

    private String post(String url, Object body, Map<String, Object> form) {
        return tool.httpRequest(url, "POST", null, null, body, form).textOrEmpty();
    }

    // ==================== 安全闸门 ====================

    @Test
    @DisplayName("默认配置拦住本机地址（防 SSRF），且标成不可重试")
    void blocksPrivateAddressByDefault() {
        setUpWith(new HttpToolProperties()); // allowPrivateNetwork 默认 false

        ToolOutcome out = tool.httpGet(base + "/text", null, null);

        assertThat(out.text()).startsWith(OkHttpTool.PREFIX_BLOCKED).contains("allow-private-network");
        assertThat(out.error()).isTrue();
        assertThat(out.terminate()).as("被安全策略拦下 = 再试也没用，必须能掐掉循环").isTrue();
        assertThat(hits.get()).as("被拦下就不能真的发出去").isZero();
    }

    @Test
    @DisplayName("域名不存在：文案要求「请用户核对网址」，绝不出现「换个地址再试」")
    void unknownHostTellsUserToCheckAddress() {
        setUpWith(new HttpToolProperties()); // 解析不了 → 按不可重试处理

        ToolOutcome out = tool.httpGet("https://this-host-should-not-resolve.invalid/", null, null);

        assertThat(out.text()).contains("解析不到地址").contains("核对网址");
        assertThat(out.text()).as("旧文案里的「换一个公网地址」是 9 轮循环的导火索")
                .doesNotContain("换一个公网地址");
        assertThat(out.terminate()).isTrue();
    }

    @Test
    @DisplayName("黑名单命中直接拒绝；白名单之外的域名也拒绝")
    void denyAndAllowHostLists() {
        HttpToolProperties p = defaultProps();
        p.setDenyHosts(List.of("*.internal.com"));
        HttpUrlGuard denyGuard = new HttpUrlGuard(p);
        assertThat(denyGuard.check("https", "aone.internal.com").reason()).contains("黑名单");
        assertThat(denyGuard.check("https", "example.com").blocked()).isFalse();

        p.setAllowHosts(List.of("api.example.com"));
        HttpUrlGuard allowGuard = new HttpUrlGuard(p);
        assertThat(allowGuard.check("https", "evil.com").reason()).contains("白名单");
        assertThat(allowGuard.check("https", "api.example.com").blocked()).isFalse();
    }

    @Test
    @DisplayName("只允许 http/https：file:// 之类直接拒绝")
    void onlyAllowedSchemes() {
        HttpUrlGuard guard = new HttpUrlGuard(defaultProps());
        assertThat(guard.check("file", "/etc/passwd").reason()).contains("协议");
        assertThat(guard.check("http", "127.0.0.1").blocked()).isFalse();

        HttpToolProperties p = defaultProps();
        p.setAllowedSchemes(List.of("https"));
        assertThat(new HttpUrlGuard(p).check("http", "127.0.0.1").reason()).contains("协议");
    }

    @Test
    @DisplayName("工具开关关掉：一个请求都不发，只回「未启用」且不可重试")
    void disabledToolNeverSends() {
        HttpToolProperties p = defaultProps();
        p.setEnabled(false);
        setUpWith(p);

        ToolOutcome out = tool.httpGet(base + "/text", null, null);

        assertThat(out.text()).startsWith(OkHttpTool.PREFIX_DISABLED);
        assertThat(out.terminate()).isTrue();
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("模型传入的 Host / Content-Length 头被忽略，普通头照发")
    void blockedHeadersAreDropped() {
        String out = tool.httpGet(base + "/echo",
                Map.of("Host", "evil.example.com", "Content-Length", "0", "X-Custom", "kept"),
                Map.of("page", 1)).textOrEmpty();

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

        String out = get(base + "/huge");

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

        String out = get(base + "/huge");

        assertThat(out).contains("正文过长");
        assertThat(out).hasSizeLessThan(5000);
    }

    @Test
    @DisplayName("二进制响应只回类型，不吐乱码")
    void binaryContentSkipped() {
        String out = get(base + "/image");

        assertThat(out).contains("二进制").doesNotContain("响应正文");
    }

    @Test
    @DisplayName("请求体超过上限直接拒绝（不截半截发出去）")
    void oversizedRequestBodyRejected() {
        HttpToolProperties p = defaultProps();
        p.setMaxRequestChars(100);
        setUpWith(p);

        ToolOutcome out = tool.httpRequest(base + "/echo", "POST", null, null, Map.of("text", "y".repeat(500)), null);

        assertThat(out.text()).startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("max-request-chars");
        assertThat(out.terminate()).isTrue();
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("重定向逐跳跟随，并在结果里写明经过几跳")
    void followsRedirectHopByHop() {
        String out = tool.httpRequest(base + "/redirect-once", "GET", null, null, null, null).textOrEmpty();

        assertThat(out).contains("经过 1 次重定向").contains("hop=2");
        assertThat(hits.get()).as("首跳 + 重定向一跳").isEqualTo(2);
        assertThat(seen).as("只有第二跳落到 /echo").hasSize(1);
    }

    @Test
    @DisplayName("POST→GET 降级之后，后续跳绝不能再把 body 挂到 GET 上（回归 307 崩溃）")
    void redirectAfterMethodDowngradeKeepsNoBody() {
        String out = post(base + "/redirect-post", Map.of("query", "hellogithub.com java项目"), null);

        assertThat(out).doesNotContain("must not have a request body");
        assertThat(out).as("最终落到 /echo，方法仍是 POST 还是 GET 都算通过，关键是没崩").contains("【HTTP 200】");
        assertThat(out).contains("last=1");
    }

    @Test
    @DisplayName("重定向环最多跟 max-redirects 跳就停")
    void stopsAfterMaxRedirects() {
        HttpToolProperties p = defaultProps();
        p.setMaxRedirects(2);
        setUpWith(p);

        String out = get(base + "/redirect-loop");

        assertThat(out).as("跟到上限后把 3xx 原样回给模型").contains("【HTTP 302】");
        assertThat(hits.get()).isEqualTo(3); // 首跳 + 2 次跟随
    }

    @Test
    @DisplayName("读超时是「可重试的失败」，但不算不可重试（不掐循环）")
    void timeoutGivesReadableRetryableError() {
        HttpToolProperties p = defaultProps();
        p.setReadTimeoutSeconds(1);
        p.setCallTimeoutSeconds(0);
        setUpWith(p);

        ToolOutcome out = tool.httpGet(base + "/slow", null, null);

        assertThat(out.text()).startsWith(OkHttpTool.PREFIX_FAILED).contains("超时").contains("不要再");
        assertThat(out.error()).isTrue();
        assertThat(out.terminate()).as("超时可能只是抖动，别掐死整轮").isFalse();
    }

    // ==================== 入参校验（老实现的三个必挂点） ====================

    @Test
    @DisplayName("url 为空 / 不是 http(s) 地址：给可读的补参提示")
    void validatesUrl() {
        assertThat(tool.httpGet(null, null, null).text()).startsWith(OkHttpTool.PREFIX_BAD_ARGS);
        assertThat(tool.httpGet("   ", null, null).text()).startsWith(OkHttpTool.PREFIX_BAD_ARGS);
        assertThat(tool.httpGet("example.com/api", null, null).text())
                .startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("http://");
    }

    @Test
    @DisplayName("queryParams / headers 的值是数字或数组也不会炸（老实现 ClassCastException）")
    void coercesNonStringParamValues() {
        String out = tool.httpGet(base + "/echo", Map.of("X-Retry", 3),
                Map.of("page", 1, "tags", List.of("a", "b"))).textOrEmpty();

        assertThat(out).contains("【HTTP 200】").contains("\"ok\":true");
        assertThat(seen.get(0).query()).contains("page=1").contains("tags=a").contains("tags=b");
    }

    @Test
    @DisplayName("不支持的 method 直接拒绝，不会打到 OkHttp 的 IllegalArgumentException")
    void rejectsUnsupportedMethod() {
        ToolOutcome out = tool.httpRequest(base + "/echo", "TRACE", null, null, null, null);

        assertThat(out.text()).startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("TRACE");
        assertThat(out.terminate()).isTrue();
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("GET 带请求体 / body 与 formParams 同时给：都拒绝且不发请求")
    void rejectsBadBodyCombinations() {
        assertThat(tool.httpRequest(base + "/echo", "GET", null, null, Map.of("a", 1), null).text())
                .startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("不能带请求体");
        assertThat(tool.httpRequest(base + "/echo", "POST", null, null, Map.of("a", 1), Map.of("b", 2)).text())
                .startsWith(OkHttpTool.PREFIX_BAD_ARGS).contains("二选一");
        assertThat(hits.get()).isZero();
    }

    @Test
    @DisplayName("POST 不带 body 也能发出去（老实现会被 OkHttp 抛「must have a request body」）")
    void postWithoutBodySendsEmptyBody() {
        String out = post(base + "/echo", null, null);

        assertThat(out).contains("【HTTP 200】");
        assertThat(seen.get(0).method()).isEqualTo("POST");
    }

    // ==================== 正常链路 ====================

    @Test
    @DisplayName("httpGet 拿到 JSON：状态、content-type、用时、正文一起回喂")
    void getReturnsReadableResult() {
        String out = get(base + "/echo?page=2");

        assertThat(out).contains("【HTTP 200】").contains("GET").contains(base.replace("http://", ""));
        assertThat(out).contains("content-type: application/json").contains("\"ok\":true");
        assertThat(out).contains("page=2");
    }

    @Test
    @DisplayName("POST JSON：JSON 体原样送到服务端")
    void postJsonSendsBody() {
        String out = post(base + "/echo", Map.of("title", "博客标题"), null);

        assertThat(out).contains("【HTTP 200】");
        Seen seen0 = seen.get(0);
        assertThat(seen0.method()).isEqualTo("POST");
        assertThat(seen0.body()).contains("\"title\"").contains("博客标题");
        assertThat(seen0.headers().get("content-type")).contains("application/json");
    }

    @Test
    @DisplayName("formParams 走 x-www-form-urlencoded 编码")
    void postFormSendsFormEncoding() {
        String out = post(base + "/echo", null, Map.of("user", "abc123"));

        assertThat(out).contains("【HTTP 200】");
        Seen seen0 = seen.get(0);
        assertThat(seen0.headers().get("content-type")).contains("application/x-www-form-urlencoded");
        assertThat(seen0.body()).isEqualTo("user=abc123");
    }

    @Test
    @DisplayName("服务端 5xx：错误码 + 原文 + 「不要重发」一起回喂，并标不可重试")
    void serverErrorGivesNextStep() {
        ToolOutcome out = tool.httpGet(base + "/server-error", null, null);

        assertThat(out.text()).contains("【HTTP 503】").contains("upstream down").contains("不要");
        assertThat(out.terminate()).as("对端明确回了 5xx，同一轮里再发一次也没用").isTrue();
    }

    // ==================== 与 functionCall 缓存的配合 ====================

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
            assertThat(node.path("required").isArray()).isTrue();
            checked++;
        }
        assertThat(checked).as("两个 function 都检查到").isEqualTo(2);
    }

    @Test
    @DisplayName("httpGet 结果进缓存；httpRequest（写操作）第二次仍真发")
    void writeToolNeverUsesCache() {
        ObjectMapper om = new ObjectMapper();
        ToolFactory factory = new ToolFactory(om, new ToolCacheProperties()); // 默认开启，ttl 300s
        new AgentToolAnnotationProcessor(factory, om)
                .postProcessAfterInitialization(tool, "okHttpTool");

        String url = base + "/echo?k=1";
        factory.invoke(OkHttpTool.TOOL_GET, "{\"url\":\"" + url + "\"}");
        factory.invoke(OkHttpTool.TOOL_GET, "{\"url\":\"" + url + "\"}");
        assertThat(hits.get()).as("httpGet 命中 functionCall 缓存").isEqualTo(1);

        factory.invoke(OkHttpTool.TOOL_REQUEST, "{\"url\":\"" + url + "\",\"method\":\"DELETE\"}");
        factory.invoke(OkHttpTool.TOOL_REQUEST, "{\"url\":\"" + url + "\",\"method\":\"DELETE\"}");
        assertThat(hits.get()).as("httpRequest 有副作用，绝不能复用缓存").isEqualTo(3);

        // 失败结果一律不进缓存：否则一次超时会被固化 TTL 分钟
        factory.invoke(OkHttpTool.TOOL_REQUEST, "{\"url\":\"" + base + "/server-error\",\"method\":\"OPTIONS\"}");
        int afterError = hits.get();
        factory.invoke(OkHttpTool.TOOL_REQUEST, "{\"url\":\"" + base + "/server-error\",\"method\":\"OPTIONS\"}");
        assertThat(hits.get()).as("5xx 结果不该被缓存复用").isEqualTo(afterError + 1);
        factory.toolCache().clear();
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
