package com.yangyun.llmai.ai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 图片生成工具（functionCall {@code generateImage} / {@code generateImageFromImage}）的配置，前缀 {@code llm.image}。
 *
 * <p>为什么单独一套配置、不复用 {@code llm.agents.<key>}：出图走的是 OpenAI 兼容的
 * {@code /images/generations}，不是 {@code /chat/completions}，而且慢（几十秒起）、按张计费、
 * 产物是二进制文件。所以地址/模型/超时/落盘位置都要能单独控，不能跟着聊天模型走。</p>
 *
 * <p><b>{@code model} 必须留空即禁用</b>：不知道具体出图模型名时不要瞎填，
 * 工具会直接回一句「没配置」并明确让模型转告用户，不会白烧一次请求。</p>
 */
@ConfigurationProperties(prefix = "llm.image")
public class ImageToolProperties {

    /** 总开关：false 时两个工具仍在（占提示词位置），但拒绝执行任何出图请求 */
    private boolean enabled = true;
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    /**
     * 出图服务地址（如 {@code https://xxx/v1}）。留空 = 沿用全局 {@code llm.base-url}。
     * 很多平台的出图与对话不在同一个网关，所以留了单独配的空间。
     */
    private String baseUrl = "";
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

    /** 出图服务密钥。留空 = 沿用全局 {@code llm.api-key} */
    private String apiKey = "";
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }

    /** 真实出图模型名（空 = 功能未启用）。注意：这个名字不允许出现在任何给用户的文案里 */
    private String model = "";
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }

    /** 出图接口路径（拼在 baseUrl 后面） */
    private String endpoint = "/images/generations";
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }

    /** 期望供应商返回形态：{@code b64_json}（存本地）/ {@code url}（外链或再下载） */
    private String responseFormat = "b64_json";
    public String getResponseFormat() { return responseFormat; }
    public void setResponseFormat(String responseFormat) { this.responseFormat = responseFormat; }

    /**
     * 图生图时参考图放在请求体的哪个字段。
     *
     * <p>OpenAI 官方出图是 {@code /images/edits} 的 multipart 表单，各家兼容实现差别很大，
     * 常见做法是在 {@code /images/generations} 的 JSON 里带 {@code image} 数组
     * （元素是图片 URL 或 data URL）。这里把字段名做成配置，换平台不用改代码；
     * 配成空字符串表示不发送参考图（退化成纯文生图）。</p>
     */
    private String referenceImageField = "image";
    public String getReferenceImageField() { return referenceImageField; }
    public void setReferenceImageField(String referenceImageField) { this.referenceImageField = referenceImageField; }

    /** 参考图字段是否按数组发送（false = 单个字符串），同样是各家平台的差异点 */
    private boolean referenceImageAsArray = true;
    public boolean isReferenceImageAsArray() { return referenceImageAsArray; }
    public void setReferenceImageAsArray(boolean referenceImageAsArray) { this.referenceImageAsArray = referenceImageAsArray; }

    /**
     * 图生图专用接口路径（OpenAI 官方形态是 {@code /images/edits}，用 multipart 表单）。
     *
     * <p>只有 {@link #editsMultipart} 为 true 时才用这个地址；否则图生图沿用
     * {@code /images/generations} 的 JSON {@code image} 数组。</p>
     */
    private String editsEndpoint = "/images/edits";
    public String getEditsEndpoint() { return editsEndpoint; }
    public void setEditsEndpoint(String editsEndpoint) { this.editsEndpoint = editsEndpoint; }

    /**
     * 图生图走哪条链路：
     * <ul>
     *   <li>{@code true} —— multipart 表单发给 {@code edits-endpoint}（参考图以文件字节提交）；</li>
     *   <li>{@code false}（默认）—— JSON 发给 {@code endpoint}，参考图放在 {@code reference-image-field}。</li>
     * </ul>
     */
    private boolean editsMultipart = false;
    public boolean isEditsMultipart() { return editsMultipart; }
    public void setEditsMultipart(boolean editsMultipart) { this.editsMultipart = editsMultipart; }

    // ==================== 超时与体积上限 ====================

    /** 建连超时（秒） */
    private int connectTimeoutSeconds = 15;
    /** 读超时（秒）：出图普遍要几十秒，给到 180 */
    private int readTimeoutSeconds = 180;

    /** 提示词字数上限（超出直接拒，防止模型把整篇文章塞进来按 token 烧钱） */
    private int maxPromptChars = 2000;
    /** 单次调用最多生成几张 */
    private int maxImagesPerCall = 2;
    /** 单张图片落盘上限（字节）：超大直接丢弃，防把磁盘打满 */
    private long maxImageBytes = 20_000_000L;
    /** 图生图的参考图上限（字节）：转 base64 后还要膨胀 4/3，所以这里比出图更紧 */
    private long maxReferenceImageBytes = 8_000_000L;

    /**
     * 生成图落盘前的体积目标（字节）：超过就压缩，压不到就按最大压缩比（在
     * {@code ImageCompressor} 里实现）。默认 500KB = 512000。
     */
    private int compressTargetBytes = 512_000;

    public int getConnectTimeoutSeconds() { return connectTimeoutSeconds; }
    public void setConnectTimeoutSeconds(int connectTimeoutSeconds) { this.connectTimeoutSeconds = connectTimeoutSeconds; }
    public int getReadTimeoutSeconds() { return readTimeoutSeconds; }
    public void setReadTimeoutSeconds(int readTimeoutSeconds) { this.readTimeoutSeconds = readTimeoutSeconds; }
    public int getMaxPromptChars() { return maxPromptChars; }
    public void setMaxPromptChars(int maxPromptChars) { this.maxPromptChars = maxPromptChars; }
    public int getMaxImagesPerCall() { return maxImagesPerCall; }
    public void setMaxImagesPerCall(int maxImagesPerCall) { this.maxImagesPerCall = maxImagesPerCall; }
    public long getMaxImageBytes() { return maxImageBytes; }
    public void setMaxImageBytes(long maxImageBytes) { this.maxImageBytes = maxImageBytes; }
    public long getMaxReferenceImageBytes() { return maxReferenceImageBytes; }
    public void setMaxReferenceImageBytes(long maxReferenceImageBytes) { this.maxReferenceImageBytes = maxReferenceImageBytes; }
    public int getCompressTargetBytes() { return compressTargetBytes; }
    public void setCompressTargetBytes(int compressTargetBytes) { this.compressTargetBytes = compressTargetBytes; }

    // ==================== 产物存放 ====================

    /** 生成图片的存放目录（相对进程工作目录，与 {@code ai_chat_files} 同一套口径） */
    private String saveDir = "ai_image_files";

    /** {@code POST /ai/chat} 上传目录：图生图允许引用这里的文件（只允许这个目录内的相对路径） */
    private String uploadDir = "ai_chat_files";

    /** 给前端访问图片的 URL 前缀（对应 app 侧 {@code GET /api/ai/images/{file}}） */
    private String publicUrlPrefix = "/api/ai/images";

    /**
     * 绝对访问前缀（可选）。配成 {@code https://host} 时，返回给模型的链接是完整地址，
     * 便于 Telegram 之类非本站客户端直接渲染；留空则只给相对路径。
     */
    private String publicBaseUrl = "";

    /** 供应商返回外链时是否下载存本地（false = 直接把外链给用户，链接过期就没了） */
    private boolean persistRemoteImage = true;

    public String getSaveDir() { return saveDir; }
    public void setSaveDir(String saveDir) { this.saveDir = saveDir; }
    public String getUploadDir() { return uploadDir; }
    public void setUploadDir(String uploadDir) { this.uploadDir = uploadDir; }
    public String getPublicUrlPrefix() { return publicUrlPrefix; }
    public void setPublicUrlPrefix(String publicUrlPrefix) { this.publicUrlPrefix = publicUrlPrefix; }
    public String getPublicBaseUrl() { return publicBaseUrl; }
    public void setPublicBaseUrl(String publicBaseUrl) { this.publicBaseUrl = publicBaseUrl; }
    public boolean isPersistRemoteImage() { return persistRemoteImage; }
    public void setPersistRemoteImage(boolean persistRemoteImage) { this.persistRemoteImage = persistRemoteImage; }

    // ==================== 尺寸 ====================

    /** 默认尺寸 */
    private String defaultSize = "1024x1024";

    /**
     * 允许的尺寸白名单。
     *
     * <p>白名单是刻意的：出图按像素计费，模型随手写个 {@code 4096x4096} 就是十几倍的开销，
     * 而且大多数出图模型只支持有限的几档，传错还会白跑一次。</p>
     */
    private List<String> allowedSizes = new ArrayList<>(List.of(
            "512x512", "1024x1024", "1024x1536", "1536x1024", "768x1024", "1024x768"));

    public String getDefaultSize() { return defaultSize; }
    public void setDefaultSize(String defaultSize) { this.defaultSize = defaultSize; }
    public List<String> getAllowedSizes() { return allowedSizes; }
    public void setAllowedSizes(List<String> allowedSizes) { this.allowedSizes = allowedSizes; }

    /** 出图服务地址：没单独配就沿用全局配置 */
    public String resolveBaseUrl(String globalBaseUrl) {
        return (baseUrl == null || baseUrl.isBlank()) ? globalBaseUrl : baseUrl.trim();
    }

    /** 出图密钥：没单独配就沿用全局配置 */
    public String resolveApiKey(String globalApiKey) {
        return (apiKey == null || apiKey.isBlank()) ? globalApiKey : apiKey.trim();
    }

    /** 完整出图接口地址 */
    public String resolveEndpointUrl(String globalBaseUrl) {
        return buildUrl(globalBaseUrl, endpoint);
    }

    /** 图生图 multipart 接口地址（仅 edits-multipart=true 时用） */
    public String resolveEditsEndpointUrl(String globalBaseUrl) {
        return buildUrl(globalBaseUrl, editsEndpoint);
    }

    private String buildUrl(String globalBaseUrl, String path) {
        String base = resolveBaseUrl(globalBaseUrl);
        if (base == null || base.isBlank()) {
            return "";
        }
        String normalized = path == null || path.isBlank() ? "/images/generations" : path.trim();
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        return base.endsWith("/") ? base.substring(0, base.length() - 1) + normalized : base + normalized;
    }
}
