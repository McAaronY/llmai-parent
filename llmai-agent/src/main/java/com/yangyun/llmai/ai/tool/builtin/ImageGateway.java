package com.yangyun.llmai.ai.tool.builtin;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 图片工具专用的 HTTP 出口（把「出图接口怎么调、图片怎么下载」和工具逻辑分开）。
 *
 * <p>为什么不复用 {@link com.yangyun.llmai.ai.client.LlmHttpClient}：</p>
 * <ol>
 *   <li>出图请求体里会带 base64 参考图（几 MB），{@code LlmHttpClient} 会把整个请求体打进日志，
 *       dev 环境 {@code llm.log.max-payload-chars=0}（不截断）时一行日志就是几兆；
 *       这里的实现固定把长字段压成「&lt;len=xxxx 字符&gt;」再打日志；</li>
 *   <li>读超时不一样：聊天 120s，出图要 180s 起步；</li>
 *   <li>还要下载外链图片（GET 二进制），聊天客户端没有这个方法。</li>
 * </ol>
 *
 * <p>单测里换成语义明确的桩实现，就能覆盖「成功 / 供应商报错 / 超大图 / 外链下载失败」各条分支，
 * 不需要联网。</p>
 */
public interface ImageGateway {

    /**
     * POST JSON 并返回解析后的响应树。
     *
     * @throws java.io.IOException 连不上 / 超时
     * @throws ImageGatewayException 非 200（带状态码与响应体摘要，供工具翻译成「还能不能再试」）
     */
    JsonNode postJson(String url, String apiKey, Object body) throws Exception;

    /**
     * POST multipart/form-data（OpenAI 官方的 {@code /images/edits} 形态）：
     * 表单里带 {@code model/prompt/n/size/response_format} 等字段，再加一个 {@code image} 文件。
     *
     * @param imageFileName 参考图文件名（仅作表单里的元信息，不写盘）
     * @param imageMime     参考图 Content-Type，如 {@code image/png}
     */
    JsonNode postMultipart(String url, String apiKey, java.util.Map<String, Object> fields,
                           byte[] imageBytes, String imageFileName, String imageMime) throws Exception;

    /**
     * GET 二进制内容（下载外链图片用）。
     *
     * @param maxBytes 超过这个字节数直接放弃，防止拉回一个巨型文件打爆内存
     */
    byte[] getBytes(String url, long maxBytes) throws Exception;

    /** 非 200 的 HTTP 响应 */
    class ImageGatewayException extends RuntimeException {
        private final int statusCode;

        public ImageGatewayException(int statusCode, String bodyPreview) {
            super("HTTP " + statusCode + ": " + bodyPreview);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }

        /** 5xx 与 429 值得模型稍后再试一次；4xx 是参数/权限问题，重试也没用 */
        public boolean retryable() {
            return statusCode >= 500 || statusCode == 429;
        }
    }
}
