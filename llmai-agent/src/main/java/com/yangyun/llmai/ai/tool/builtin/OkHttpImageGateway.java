package com.yangyun.llmai.ai.tool.builtin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.config.ImageToolProperties;
import jakarta.annotation.PreDestroy;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * {@link ImageGateway} 的实现（OkHttp，项目已有依赖，不引新包）。
 *
 * <p>日志是这个类最要紧的边界：出图请求体里可能带几 MB 的 base64 参考图，
 * 直接 {@code body.toString()} 打日志会把日志文件刷爆。所以先过一遍
 * {@link #maskForLog(String)}：把超长字符串字段压成 {@code <len=xxxxx 字符>}，
 * 密钥一律不打。</p>
 */

public class OkHttpImageGateway implements ImageGateway {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OkHttpImageGateway.class);

    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");
    /** 响应体在日志/报错里最多露这么多字（供应商的 4xx body 通常几十个字就够定位） */
    private static final int RESPONSE_PREVIEW_CHARS = 400;
    /** 请求体里超过这个长度的字符串值就压掉（正常提示词远短于此，base64 一定长于此） */
    private static final int LOG_VALUE_MAX_CHARS = 160;
    /** 整条日志里请求体的硬上限（字）：就算脱敏没盖住，也不允许刷出兆级日志 */
    private static final int LOG_BODY_MAX_CHARS = 2000;


    private final OkHttpClient client;
    private final ObjectMapper objectMapper;

    public OkHttpImageGateway(ImageToolProperties props, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.client = new OkHttpClient.Builder()
                .connectTimeout(props.getConnectTimeoutSeconds(), TimeUnit.SECONDS)
                .readTimeout(props.getReadTimeoutSeconds(), TimeUnit.SECONDS)
                .writeTimeout(props.getReadTimeoutSeconds(), TimeUnit.SECONDS)
                .callTimeout(props.getReadTimeoutSeconds() + 30L, TimeUnit.SECONDS)
                .build();
        log.info("🖼️ 出图通道就绪: 连接超时={}s 读超时={}s",
                props.getConnectTimeoutSeconds(), props.getReadTimeoutSeconds());
    }

    @Override
    public JsonNode postJson(String url, String apiKey, Object body) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        log.info("📤 [出图请求] POST {} body={}", url, maskForLog(json));

        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + (apiKey == null ? "" : apiKey))
                .post(RequestBody.create(json, JSON_TYPE))
                .build();

        long start = System.currentTimeMillis();
        try (Response response = client.newCall(request).execute()) {
            long cost = System.currentTimeMillis() - start;
            String text = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                log.error("❌ [出图响应] code={} cost={}ms body={}",
                        response.code(), cost, preview(text));
                throw new ImageGatewayException(response.code(), preview(text));
            }
            JsonNode node = objectMapper.readTree(text);
            log.info("📥 [出图响应] code=200 cost={}ms dataCount={}",
                    cost, node.path("data").isArray() ? node.path("data").size() : 0);
            return node;
        }
    }

    @Override
    public byte[] getBytes(String url, long maxBytes) throws Exception {
        Request request = new Request.Builder().url(url).get().build();
        long start = System.currentTimeMillis();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new ImageGatewayException(response.code(), "下载图片失败");
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("下载图片失败：响应没有内容");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            try (InputStream in = body.byteStream()) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) {
                        log.warn("🖼️ 图片超过上限 {}B，放弃下载：{}", maxBytes, url);
                        throw new IOException("图片超过大小上限 " + maxBytes + " 字节");
                    }
                    out.write(buffer, 0, read);
                }
            }
            log.info("📥 [图片下载] {} 字节 cost={}ms", total, System.currentTimeMillis() - start);
            return out.toByteArray();
        }
    }

    @Override
    public JsonNode postMultipart(String url, String apiKey, java.util.Map<String, Object> fields,
                                  byte[] imageBytes, String imageFileName, String imageMime) throws Exception {
        MultipartBody.Builder body = new MultipartBody.Builder().setType(MultipartBody.FORM);
        if (fields != null) {
            for (java.util.Map.Entry<String, Object> entry : fields.entrySet()) {
                if (entry.getValue() != null) {
                    body.addFormDataPart(entry.getKey(), String.valueOf(entry.getValue()));
                }
            }
        }
        body.addFormDataPart("image", imageFileName,
                RequestBody.create(imageBytes, MediaType.parse(imageMime)));

        log.info("📤 [出图请求-multipart] POST {} 字段={} image={} bytes={} mime={}", url,
                maskForLog(objectMapper.writeValueAsString(fields)), imageFileName,
                imageBytes.length, imageMime);
        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + (apiKey == null ? "" : apiKey))
                .post(body.build())
                .build();

        long start = System.currentTimeMillis();
        try (Response response = client.newCall(request).execute()) {
            long cost = System.currentTimeMillis() - start;
            String text = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                log.error("❌ [出图响应-multipart] code={} cost={}ms body={}",
                        response.code(), cost, preview(text));
                throw new ImageGatewayException(response.code(), preview(text));
            }
            JsonNode node = objectMapper.readTree(text);
            log.info("📥 [出图响应-multipart] code=200 cost={}ms", cost);
            return node;
        }
    }

    /** 容器关闭时释放连接池，别留活线程阻碍优雅停机（与 OkHttpTool 同一处理） */
    @PreDestroy
    void shutdown() {
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
        log.info("🖼️ 出图通道已关闭连接池");
    }

    /**
     * 把请求体压成能安全进日志的形式：长字符串（base64 参考图）换成长度占位，密钥不打印。
     *
     * <p>用正则而不是解析 JSON：这里只是给日志用，不值得为它建对象树；
     * 匹配不到就整体截断，保证任何输入都不会漏出整块 base64。</p>
     */
    static String maskForLog(String json) {
        if (json == null) {
            return "";
        }
        // 不用正则：请求体里带几 MB 的 base64 参考图时，"{min,}" 这种无界量词会在
        // JDK 正则引擎里按字符递归，实测直接 StackOverflowError。改成一次线性扫描。
        StringBuilder out = new StringBuilder(Math.min(json.length(), LOG_BODY_MAX_CHARS + 64));
        int i = 0;
        int n = json.length();
        while (i < n) {
            char c = json.charAt(i);
            if (c != '"') {
                out.append(c);
                i++;
                continue;
            }
            // 遇到字符串起点：找到配对的反引号（跳过 \X 转义）
            int contentStart = i + 1;
            int j = contentStart;
            boolean closed = false;
            while (j < n) {
                char ch = json.charAt(j);
                if (ch == '\\' && j + 1 < n) {
                    j += 2;
                    continue;
                }
                if (ch == '"') {
                    closed = true;
                    break;
                }
                j++;
            }
            if (!closed) {
                out.append(json, i, n);
                break;
            }
            int contentLength = j - contentStart;
            if (contentLength > LOG_VALUE_MAX_CHARS) {
                // 长字符串（几乎肯定是 base64）整段换成长度占位，密钥与二进制都不进日志
                out.append("\"<len=").append(contentLength).append(" 字符已省略>\"");
            } else {
                out.append(json, i, j + 1);
            }
            i = j + 1;
            if (out.length() >= LOG_BODY_MAX_CHARS) {
                break;
            }
        }
        return out.length() > LOG_BODY_MAX_CHARS
                ? out.substring(0, LOG_BODY_MAX_CHARS) + "…"
                : out.toString();
    }


    private static String preview(String text) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= RESPONSE_PREVIEW_CHARS ? oneLine : oneLine.substring(0, RESPONSE_PREVIEW_CHARS) + "…";
    }
}
