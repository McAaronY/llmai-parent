package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.config.HttpToolProperties;
import com.yangyun.llmai.annotation.AgentTool;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * HTTP 工具：让大模型通过 functionCall 真正发一次 HTTP 请求（查资料、调只读 API、提交表单）。
 *
 * <h3>为什么只有两个 function，而不是 GET / POST JSON / POST 表单 / 通用请求四个</h3>
 * 四个工具的入参高度重叠，每次请求都要把四份 schema 塞进 prompt（约 1.6K 字），
 * 更糟的是模型面对「同一件事有好几个工具可选」时更容易反复试错。
 * 收敛成两个后职责一眼分明：
 * <ul>
 *   <li>{@link #httpGet} —— 只读，安全，结果可以进 functionCall 缓存；</li>
 *   <li>{@link #httpRequest} —— 任意方法（含 POST/PUT/DELETE），<b>有真实副作用</b>，
 *       标了 {@code cacheable=false}，绝不让上一次的写操作结果被复用。</li>
 * </ul>
 * JSON 请求体用 {@code body}，表单用 {@code formParams}，二选一。
 *
 * <h3>安全与资源边界（全部可配，见 {@link HttpToolProperties}）</h3>
 * <ol>
 *   <li>协议白名单 + 域名黑白名单 + 默认禁内网（{@link HttpUrlGuard}，防 SSRF）；</li>
 *   <li>重定向手工逐跳走，每一跳都重新过安全校验，并受 {@code max-redirects} 限制；</li>
 *   <li>请求体、响应字节、回喂字符三重上限；非文本 content-type 不回正文（否则一张图就能
 *       把上下文塞成乱码 —— 天气事故里 1.2 万字 hourly 就是这么把 prompt 顶到 2 万 token 的）；</li>
 *   <li>连接/读取/整体超时，慢接口不会拖垮整轮对话。</li>
 * </ol>
 *
 * <h3>回喂给模型的文案约定</h3>
 * 成功：{@code 【HTTP 200 …】+ 摘要 + 正文}；
 * 失败/拦截：以 {@code 【请求失败】/【已拦截】/【参数不合法】/【工具未启用】} 开头，
 * 并且<strong>一定写清下一步该做什么</strong>（这些前缀同时登记在
 * {@code llm.tool-cache.exclude-result-prefixes}，保证错误结论不会被缓存 5 分钟）。
 */
@Slf4j
@Component
public class OkHttpTool {

    /** 只读 GET */
    static final String TOOL_GET = "httpGet";
    /** 通用请求（有副作用） */
    static final String TOOL_REQUEST = "httpRequest";

    /** 安全拦截前缀（不缓存） */
    static final String PREFIX_BLOCKED = "【已拦截】";
    /** 入参不合法前缀（不缓存） */
    static final String PREFIX_BAD_ARGS = "【参数不合法】";
    /** 请求没打通前缀（不缓存） */
    static final String PREFIX_FAILED = "【请求失败】";
    /** 工具被关闭前缀（不缓存） */
    static final String PREFIX_DISABLED = "【工具未启用】";

    /** 允许模型使用的方法（大写），其余一律拒绝，避免 TRACE/CONNECT 之类的花样 */
    private static final Set<String> ALLOWED_METHODS =
            Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    /** 按 HTTP 语义不允许带请求体的方法 */
    private static final Set<String> BODY_FORBIDDEN = Set.of("GET", "HEAD");
    /** 3xx 里需要跟随重定向的状态码 */
    private static final Set<Integer> REDIRECT_CODES = Set.of(301, 302, 303, 307, 308);
    /** 会被 OkHttp 直接拒掉的「带 body 的方法」：没有 body 时补一个空 body */
    private static final Set<String> BODY_REQUIRED = Set.of("POST", "PUT", "PATCH");

    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");
    /** 日志里正文最多露这么多字（日志可以配成全量，但工具自己不该把整页 HTML 刷进文件） */
    private static final int LOG_PREVIEW_CHARS = 200;

    private final HttpToolProperties props;
    private final ObjectMapper objectMapper;
    private final HttpUrlGuard guard;
    private final OkHttpClient client;

    public OkHttpTool(HttpToolProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
        this.guard = new HttpUrlGuard(props);
        this.client = new OkHttpClient.Builder()
                .connectTimeout(props.getConnectTimeoutSeconds(), TimeUnit.SECONDS)
                .readTimeout(props.getReadTimeoutSeconds(), TimeUnit.SECONDS)
                .writeTimeout(props.getWriteTimeoutSeconds(), TimeUnit.SECONDS)
                .callTimeout(Math.max(0, props.getCallTimeoutSeconds()), TimeUnit.SECONDS)
                // 重定向自己逐跳处理（每跳都要重新过安全校验），所以关掉 OkHttp 的自动跟随
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build();
        log.info("🌐 HTTP 工具就绪: 开关={} 超时={}s/{}s/{}s 正文上限={}字/{}B 私网={} 白名单={} 黑名单={}",
                props.isEnabled(), props.getConnectTimeoutSeconds(), props.getReadTimeoutSeconds(),
                props.getCallTimeoutSeconds(), props.getMaxResponseChars(), props.getMaxResponseBytes(),
                props.isAllowPrivateNetwork() ? "允许" : "禁止",
                props.getAllowHosts(), props.getDenyHosts());
    }

    /** 容器关闭时释放连接池与线程，别留活线程阻碍优雅停机 */
    @PreDestroy
    void shutdown() {
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
        log.info("🌐 HTTP 工具已关闭连接池");
    }

    // ==================== functionCall 入口 ====================

    @AgentTool(
            name = TOOL_GET,
            description = "【只读】发送 HTTP GET 请求，返回响应正文（JSON/文本/网页）。"
                    + "用于查资料、调用只读 API、抓取网页内容。"
                    + "url 必须是完整的 http(s) 地址；queryParams、headers 可省略。"
                    + "不会修改任何数据；需要 POST/PUT/DELETE 时改用 httpRequest。",
            schema = """
            {
              "type": "object",
              "properties": {
                "url": {
                  "type": "string",
                  "description": "完整请求地址，例如 https://api.example.com/v1/articles"
                },
                "headers": {
                  "type": "object",
                  "description": "请求头，例如 {\\"Accept\\":\\"application/json\\"}",
                  "additionalProperties": true
                },
                "queryParams": {
                  "type": "object",
                  "description": "URL 查询参数，值可以是数字或字符串，例如 {\\"page\\":1,\\"size\\":10}",
                  "additionalProperties": true
                }
              },
              "required": ["url"]
            }
            """,
            agents = {"systemAgent", "blogAgent"}
    )
    public String httpGet(String url, Map<String, Object> headers, Map<String, Object> queryParams) {
        return send(TOOL_GET, "GET", url, queryParams, headers, null, null);
    }

    @AgentTool(
            name = TOOL_REQUEST,
            description = "发送任意方法的 HTTP 请求：GET/HEAD/POST/PUT/PATCH/DELETE/OPTIONS。"
                    + "请求体二选一：body 传 JSON 对象（按 application/json 发送）、formParams 传键值对（按表单发送）。"
                    + "⚠️ 这个工具会产生真实副作用（写数据、下单、改配置），"
                    + "调用前必须先向用户确认；一次提问里同一请求只准发一次，失败就把原因告诉用户，不要换参数硬试。"
                    + "只读查询请用 httpGet。",
            schema = """
            {
              "type": "object",
              "properties": {
                "url": {
                  "type": "string",
                  "description": "完整请求地址，例如 https://api.example.com/v1/articles"
                },
                "method": {
                  "type": "string",
                  "description": "HTTP 方法（大小写不敏感）",
                  "enum": ["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"]
                },
                "headers": {
                  "type": "object",
                  "description": "请求头",
                  "additionalProperties": true
                },
                "queryParams": {
                  "type": "object",
                  "description": "URL 查询参数",
                  "additionalProperties": true
                },
                "body": {
                  "type": "object",
                  "description": "JSON 请求体（对象），与 formParams 互斥"
                },
                "formParams": {
                  "type": "object",
                  "description": "application/x-www-form-urlencoded 表单参数，与 body 互斥",
                  "additionalProperties": true
                }
              },
              "required": ["url", "method"]
            }
            """,
            agents = {"systemAgent"},
            // 写操作的结果绝不能被缓存复用
            cacheable = false
    )
    public String httpRequest(String url, String method, Map<String, Object> headers,
                              Map<String, Object> queryParams, Object body, Map<String, Object> formParams) {
        return send(TOOL_REQUEST, method, url, queryParams, headers, body, formParams);
    }

    // ==================== 主流程 ====================

    /**
     * 两个 function 共用一条链路：校验入参 → 过安全闸门 → 逐跳重定向地发请求 → 把响应压成模型能读的文本。
     *
     * <p>形参顺序刻意与各自 schema 的属性顺序一一对应（url → method → headers → queryParams → body → formParams）。
     * 反射装配按「参数名」从大模型回带的 JSON 里取值，顺序本身不影响正确性，
     * 但 {@code headers / queryParams / formParams} 三个参数类型完全相同，
     * 顺序对齐后读代码、核对模型回带内容都不用来回跳。</p>
     *
     * <p>本方法刻意不抛异常：所有失败都变成「前缀 + 原因 + 下一步」的文本回喂大模型，
     * 让它有机会把情况讲清楚，而不是收到一句「工具执行失败」。</p>
     */
    private String send(String toolName, String methodInput, String urlInput,
                        Map<String, Object> queryParams, Map<String, Object> headers,
                        Object bodyInput, Map<String, Object> formInput) {
        if (!props.isEnabled()) {
            log.warn("🚫 {} 被调用，但 llm.http-tool.enabled=false，未发出请求", toolName);
            return PREFIX_DISABLED + "HTTP 工具已被配置关闭（llm.http-tool.enabled=false）。"
                    + "请直接告诉用户该能力当前未开启，不要重复调用。";
        }

        String method = methodInput == null ? "GET" : methodInput.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_METHODS.contains(method)) {
            return PREFIX_BAD_ARGS + "method 只支持 " + String.join("/", ALLOWED_METHODS.stream().sorted().toList())
                    + "，收到的是「" + methodInput + "」。";
        }
        if (urlInput == null || urlInput.isBlank()) {
            return PREFIX_BAD_ARGS + "url 不能为空，请填完整的 http(s) 地址后重调一次。";
        }
        HttpUrl parsed = HttpUrl.parse(urlInput.trim());
        if (parsed == null) {
            return PREFIX_BAD_ARGS + "url 不是合法的 http(s) 地址：" + preview(urlInput, 120)
                    + "。必须带 http:// 或 https:// 前缀。";
        }

        boolean hasForm = formInput != null && !formInput.isEmpty();
        boolean hasBody = bodyInput != null;
        if (hasForm && hasBody) {
            return PREFIX_BAD_ARGS + "body 和 formParams 只能二选一（一个是 JSON 体，一个是表单体）。";
        }
        if (BODY_FORBIDDEN.contains(method) && (hasForm || hasBody)) {
            return PREFIX_BAD_ARGS + method + " 请求不能带请求体，请把这些参数放进 queryParams，"
                    + "或者改用 POST。本次未发出请求。";
        }

        String jsonBody = null;
        if (hasBody) {
            jsonBody = asJson(bodyInput);
            String oversize = checkRequestSize(jsonBody.length());
            if (oversize != null) {
                return oversize;
            }
        }
        if (hasForm) {
            String oversize = checkRequestSize(formSizeEstimate(formInput));
            if (oversize != null) {
                return oversize;
            }
        }

        Request request;
        try {
            request = buildRequest(method, parsed, queryParams, headers, jsonBody, formInput);
        } catch (IllegalArgumentException e) {
            // 头名/头值里有换行等非法字符时 OkHttp 会直接拒绝，这里转成模型看得懂的提示
            return PREFIX_BAD_ARGS + "请求构造失败：" + e.getMessage();
        }

        String blockReason = guard.check(request);
        if (blockReason != null) {
            log.warn("🚫 {} 被安全策略拦下: {} —— {}", toolName, safeUrl(request.url()), blockReason);
            return PREFIX_BLOCKED + blockReason + " 本次未发出请求，请把原因转告用户或换一个公网地址。";
        }

        return executeWithRedirects(toolName, request, headers, jsonBody, formInput);
    }

    /**
     * 发请求 + 手工逐跳跟随重定向（每一跳重新过 {@link HttpUrlGuard}，防止公网地址把人引到内网）。
     */
    private String executeWithRedirects(String toolName, Request first, Map<String, Object> headers,
                                        String jsonBody, Map<String, Object> formInput) {
        long startNs = System.nanoTime();
        Request request = first;
        String currentMethod = first.method();
        int hops = 0;
        Response response = null;
        try {
            while (true) {
                log.info("🔧 [{}] {} {}", toolName, currentMethod, safeUrl(request.url()));
                response = client.newCall(request).execute();

                Request next = redirectRequest(currentMethod, request, response, hops, headers,
                        jsonBody, formInput);
                if (next == null) {
                    return finish(toolName, request, response, hops, costMs(startNs));
                }
                String blockReason = guard.check(next);
                if (blockReason != null) {
                    log.warn("🚫 [{}] 第 {} 跳重定向被拦下: {}", toolName, hops + 1, blockReason);
                    response.close();
                    return PREFIX_BLOCKED + "服务端把请求重定向到 " + safeUrl(next.url()) + "，" + blockReason
                            + " 后续跳数不再跟随，请把已经拿到的情况告诉用户。";
                }
                response.close();
                response = null;
                hops++;
                request = next;
                currentMethod = next.method();
            }
        } catch (IOException e) {
            long cost = costMs(startNs);
            log.warn("❌ [{}] HTTP 请求失败: {} 用时={}ms 原因={}: {}",
                    toolName, safeUrl(request.url()), cost, e.getClass().getSimpleName(), e.getMessage());
            return PREFIX_FAILED + describeIoError(e) + "（用时 " + cost + "ms）。"
                    + " 请不要再用同样的参数重试，直接把「访问不通」告诉用户。";
        } finally {
            if (response != null) {
                response.close();
            }
        }
    }

    /** 把响应读成正文 + 摘要文本回喂大模型 */
    private String finish(String toolName, Request request, Response response, int hops, long costMs)
            throws IOException {
        BodySnapshot body = readBody(response.body());
        String target = safeUrl(request.url());
        log.info("✅ [{}] HTTP {} {} → {}（{}，用时 {}ms，回喂 {}字）", toolName, request.method(), target,
                response.code(),
                body.binary ? "二进制 " + body.bytes + "B" : "正文 " + body.text.length() + "字",
                costMs, previewedChars(body));
        if (!body.binary) {
            log.debug("🌐 [{}] 响应正文前 {} 字: {}", toolName, LOG_PREVIEW_CHARS, logPreview(body.text));
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【HTTP ").append(response.code()).append("】")
                .append(request.method()).append(' ').append(target);
        if (hops > 0) {
            sb.append("（经过 ").append(hops).append(" 次重定向）");
        }
        sb.append('\n').append("content-type: ").append(nullToEmpty(response.header("content-type")))
                .append("｜用时 ").append(costMs).append("ms");

        if (body.binary) {
            sb.append("\n（响应是二进制内容，只读取了 ").append(body.bytes)
                    .append(" 字节，不回传正文；需要这份文件请把地址给用户让他自己打开）");
        } else {
            sb.append("\n—— 响应正文 ——\n").append(body.text);
            if (body.truncated) {
                sb.append("\n（正文过长，只回传了前面一部分；请只按上面的内容回答，不要为了要全文反复重发请求）");
            }
        }
        if (response.code() >= 400) {
            sb.append("\n⚠️ 服务端返回错误状态码 ").append(response.code())
                    .append("。请把上面的错误原文转述给用户并询问怎么处理，")
                    .append("不要自己编造成功结果，也不要用同样的参数重发。");
        }
        return sb.toString();
    }

    // ==================== 请求构造 ====================

    private Request buildRequest(String method, HttpUrl url, Map<String, Object> queryParams,
                                 Map<String, Object> headers, String jsonBody,
                                 Map<String, Object> formInput) {
        Request.Builder builder = new Request.Builder()
                .url(withQueryParams(url, queryParams))
                .method(method, requestBodyOf(method, jsonBody, formInput));
        String userAgent = props.getUserAgent();
        if (userAgent != null && !userAgent.isBlank()) {
            builder.header("User-Agent", userAgent);
        }
        applyHeaders(builder, headers);
        return builder.build();
    }

    /** 表单体优先；其次 JSON 体；POST/PUT/PATCH 一个都没有时补空体（OkHttp 要求它们必须带体） */
    private RequestBody requestBodyOf(String method, String jsonBody, Map<String, Object> formInput) {
        if (formInput != null && !formInput.isEmpty()) {
            FormBody.Builder form = new FormBody.Builder(StandardCharsets.UTF_8);
            formInput.forEach((k, v) -> appendForm(form, k, v));
            return form.build();
        }
        if (jsonBody != null) {
            return RequestBody.create(jsonBody, JSON_TYPE);
        }
        return BODY_REQUIRED.contains(method) ? RequestBody.create("", null) : null;
    }

    private HttpUrl withQueryParams(HttpUrl url, Map<String, Object> queryParams) {
        if (queryParams == null || queryParams.isEmpty()) {
            return url;
        }
        HttpUrl.Builder builder = url.newBuilder();
        queryParams.forEach((k, v) -> appendQuery(builder, k, v));
        return builder.build();
    }

    /** 值可能是数字、布尔、数组（模型常这么写），统一转成字符串追加 */
    private static void appendQuery(HttpUrl.Builder builder, String name, Object value) {
        if (name == null || name.isBlank() || value == null) {
            return;
        }
        if (value instanceof Collection<?> list) {
            list.forEach(item -> builder.addQueryParameter(name, String.valueOf(item)));
        } else {
            builder.addQueryParameter(name, String.valueOf(value));
        }
    }

    private static void appendForm(FormBody.Builder form, String name, Object value) {
        if (name == null || name.isBlank()) {
            return;
        }
        if (value instanceof Collection<?> list) {
            list.forEach(item -> form.add(name, String.valueOf(item)));
        } else {
            form.add(name, String.valueOf(value));
        }
    }

    /**
     * 应用模型传来的请求头：丢掉黑名单头（Host/Content-Length/Connection/Transfer-Encoding
     * 这些要么由 OkHttp 自己算，要么会被用来做请求走私），并把日志里的敏感头脱敏。
     */
    private void applyHeaders(Request.Builder builder, Map<String, Object> headers) {
        if (headers == null || headers.isEmpty()) {
            return;
        }
        List<String> blocked = props.getBlockedHeaders();
        for (Map.Entry<String, Object> entry : headers.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.isBlank() || entry.getValue() == null) {
                continue;
            }
            String trimmed = name.trim();
            if (HttpUrlGuard.containsAny(blocked, trimmed.toLowerCase(Locale.ROOT))) {
                log.warn("⚠️ 忽略由模型传入的请求头 {}（在 llm.http-tool.blocked-headers 里）", trimmed);
                continue;
            }
            String value = String.valueOf(entry.getValue());
            builder.header(trimmed, value);
            if (isSensitiveHeader(trimmed)) {
                log.info("🌐 发出请求头 {}: {}", trimmed, maskSecret(value));
            }
        }
    }

    /** 可能带凭据的请求头，日志里一律脱敏 */
    private static boolean isSensitiveHeader(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("authorization") || lower.contains("cookie") || lower.contains("api-key");
    }

    /** 只留后 4 个字符：足够定位是哪把 key，又不把 key 写进日志 */
    private static String maskSecret(String value) {
        if (value == null || value.isBlank()) {
            return "(空)";
        }
        String tail = value.length() > 8 ? value.substring(value.length() - 4) : "";
        return "**" + tail + "（已脱敏，长 " + value.length() + "）";
    }

    /**
     * 需要跟随重定向时返回下一跳请求，否则返回 null（表示就此把响应回给模型）。
     *
     * <p>方法与 body 的转换按浏览器语义：301/302/303 把 POST 降级成 GET 并丢掉请求体，
     * 307/308 原样保留方法与请求体。</p>
     */
    private Request redirectRequest(String method, Request request, Response response, int hops,
                                    Map<String, Object> headers, String jsonBody,
                                    Map<String, Object> formInput) {
        if (!props.isFollowRedirects() || !REDIRECT_CODES.contains(response.code())) {
            return null;
        }
        String location = response.header("location");
        if (location == null || location.isBlank()) {
            return null;
        }
        if (hops >= Math.max(0, props.getMaxRedirects())) {
            log.warn("⚠️ 重定向超过 {} 跳，停止跟随：{}", props.getMaxRedirects(), safeUrl(request.url()));
            return null;
        }
        HttpUrl next = request.url().resolve(location.trim());
        if (next == null) {
            return null;
        }
        boolean downgradeToGet = response.code() == 303 || ("POST".equals(method)
                && (response.code() == 301 || response.code() == 302));
        String nextMethod = downgradeToGet ? "GET" : method;
        boolean keepBody = !downgradeToGet;
        log.info("↪️ 跟随重定向 {} → {}（第 {} 跳，方法 {}）",
                safeUrl(request.url()), safeUrl(next), hops + 1, nextMethod);
        return buildRequest(nextMethod, next, Map.of(), headers,
                keepBody ? jsonBody : null, keepBody ? formInput : null);
    }

    /** body 可以是已经拼好的 JSON 字符串，也可能是对象/数组，统一转成 JSON 文本 */
    private String asJson(Object bodyInput) {
        if (bodyInput instanceof String s) {
            return s;
        }
        try {
            return objectMapper.writeValueAsString(bodyInput);
        } catch (Exception e) {
            return String.valueOf(bodyInput);
        }
    }

    private int formSizeEstimate(Map<String, Object> formInput) {
        int total = 0;
        for (Map.Entry<String, Object> entry : formInput.entrySet()) {
            total += String.valueOf(entry.getKey()).length() + String.valueOf(entry.getValue()).length() + 2;
        }
        return total;
    }

    private String checkRequestSize(int chars) {
        int max = props.getMaxRequestChars();
        if (max <= 0 || chars <= max) {
            return null;
        }
        return PREFIX_BAD_ARGS + "请求体 " + chars + " 字，超过上限 " + max
                + " 字（llm.http-tool.max-request-chars）。请把内容改短或直接交给用户，不要截半截发出去。";
    }

    // ==================== 响应读取 ====================

    /** 读响应正文：字节数与字符数双闸门，非文本类型直接不回正文 */
    private BodySnapshot readBody(ResponseBody body) throws IOException {
        if (body == null) {
            return BodySnapshot.text("", false);
        }
        MediaType contentType = body.contentType();
        String mime = contentType == null ? "" : (contentType.type() + "/" + contentType.subtype())
                .toLowerCase(Locale.ROOT);
        // content-type 没带时按文本处理：接口漏写头是常态，不能因此把正文弄丢
        boolean textLike = mime.isEmpty() || HttpUrlGuard.matchesAnyPrefix(props.getTextContentTypes(), mime);
        if (!textLike) {
            long declared = body.contentLength();
            return new BodySnapshot(null, false, true, declared >= 0 ? declared : 0);
        }
        Charset charset = contentType == null
                ? StandardCharsets.UTF_8 : contentType.charset(StandardCharsets.UTF_8);

        long byteCap = props.getMaxResponseBytes() > 0 ? props.getMaxResponseBytes() : Long.MAX_VALUE;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        boolean truncated = false;
        byte[] chunk = new byte[8192];
        long read = 0;
        try (InputStream in = body.byteStream()) {
            int n;
            while ((n = in.read(chunk)) > 0) {
                if (read + n > byteCap) {
                    buffer.write(chunk, 0, (int) Math.max(0, byteCap - read));
                    truncated = true;
                    break;
                }
                buffer.write(chunk, 0, n);
                read += n;
            }
        }
        String text = buffer.toString(charset);
        int charCap = props.getMaxResponseChars();
        if (charCap > 0 && text.length() > charCap) {
            text = text.substring(0, charCap);
            truncated = true;
        }
        return BodySnapshot.text(text, truncated);
    }

    /** 一次响应正文的读取结果 */
    private record BodySnapshot(String text, boolean truncated, boolean binary, long bytes) {
        static BodySnapshot text(String text, boolean truncated) {
            return new BodySnapshot(text, truncated, false, text == null ? 0 : text.length());
        }
    }

    // ==================== 小工具 ====================

    /**
     * 日志与回喂文本里都只写到路径，不带 query/fragment：
     * query 里常塞着 api key、token，原样吐给模型等于把凭据写进 prompt 与日志。
     */
    private static String safeUrl(HttpUrl url) {
        boolean hasHidden = url.encodedQuery() != null || url.encodedFragment() != null;
        String base = url.newBuilder().query(null).fragment(null).build().toString();
        return hasHidden ? base + "…（参数已省略）" : base;
    }

    private static String describeIoError(IOException e) {
        String name = e.getClass().getSimpleName();
        String detail = e.getMessage() == null ? "" : ": " + e.getMessage();
        if (name.contains("SocketTimeout") || name.contains("Timeout")) {
            return "网络超时" + detail;
        }
        if (name.contains("SSL") || name.contains("Certificate")) {
            return "TLS/证书问题" + detail;
        }
        if (name.contains("UnknownHost")) {
            return "域名打不通" + detail;
        }
        return "请求没有打通（" + name + detail + "）";
    }

    private static long costMs(long startNs) {
        return (System.nanoTime() - startNs) / 1_000_000;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "(无)" : s;
    }

    private static String preview(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /** 日志用：正文只露前若干字 */
    /** 本次实际回喂给大模型的字符数（截断之后） */
    private int previewedChars(BodySnapshot body) {
        if (body.binary) {
            return 0;
        }
        int cap = props.getMaxResponseChars();
        return cap <= 0 ? body.text.length() : Math.min(body.text.length(), cap);
    }

    private static String logPreview(String text) {
        return preview(text, LOG_PREVIEW_CHARS);
    }
}
