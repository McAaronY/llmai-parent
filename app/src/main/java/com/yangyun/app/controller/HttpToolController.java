package com.yangyun.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.common.config.AppProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * HTTP 工具（对应 Go httputils：行情代理 + 远端 Base64 解码）。
 *
 * <p>所有响应统一为 {@link Result}：上游 JSON 透传放在 {@code data}，
 * 远端解码后的明文也放在 {@code data}。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Tag(name = "HTTP 工具", description = "行情代理 / 远端内容解码")
public class HttpToolController {

    private final AppProperties props;
    private final ObjectMapper om = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** GET /api/httputils-stock：上游 JSON 原样透传。 */
    @GetMapping("/httputils-stock")
    @Operation(summary = "股票行情代理")
    public Result<JsonNode> stock() {
        if (!props.stockConfigured()) {
            return Resp.err(400, "STOCK_HTTP_URL 未配置");
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(props.getStockHttpUrl()))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return Resp.err(400, "上游返回状态码 " + resp.statusCode());
            }
            JsonNode tree = om.readTree(resp.body());
            return Resp.ok(tree);
        } catch (Exception e) {
            log.warn("行情代理失败: {}", e.getMessage());
            return Resp.err(400, "获取行情数据失败");
        }
    }

    private static final int MAX_BYTES = 10 * 1024 * 1024; // 最多读 10MB 防内存耗尽

    /** GET /api/httputils-remoteExchange?url=：仅允许 http/https，响应当 Base64 文本解码。 */
    @GetMapping("/httputils-remoteExchange")
    @Operation(summary = "远端 URL 内容 Base64 解码")
    public Result<Map<String, Object>> remoteExchange(@RequestParam("url") String url) {
        if (url == null || url.isBlank()) {
            return Resp.err(400, "url 必填");
        }
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return Resp.err(400, "仅支持 http/https 协议"); // 防 file:// SSRF
        }
        try {
            HttpRequest req = HttpRequest.newBuilder().uri(URI.create(url))
                    .timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = resp.body();
            int len = Math.min(body == null ? 0 : body.length, MAX_BYTES);
            String text = new String(body == null ? new byte[0] : java.util.Arrays.copyOf(body, len),
                    java.nio.charset.StandardCharsets.UTF_8);
            byte[] decoded = Base64.getDecoder().decode(text.trim());
            String decodedText = new String(decoded, java.nio.charset.StandardCharsets.UTF_8);
            return Resp.ok(Map.of("text", decodedText));
        } catch (IllegalArgumentException e) {
            return Resp.err(400, "Base64 解码失败");
        } catch (Exception e) {
            log.warn("远端请求失败: {}", e.getMessage());
            return Resp.err(400, "请求远端地址失败");
        }
    }
}
