package com.yangyun.llmai.ai.client;

import com.yangyun.llmai.ai.log.LogText;

import java.util.function.Consumer;

public interface LlmHttpClient {

    /**
     * 日志用：默认不截断（dev 必须看到完整的 prompt 与模型响应）。
     *
     * <p>实际上限由 {@code llm.log.max-payload-chars} 决定：0=全量，>0=统一上限，
     * -1=用这里的 {@code max}（仅作为该调用点的历史默认值）。详见 {@link LogText}。</p>
     */
    static String abbreviate(String s, int max) {
        return LogText.cut(s, max);
    }

    /**
     * 阻塞请求
     */
    <T> T post(String url, String apiKey, Object body, Class<T> responseType) throws Exception;

    /**
     * 流式请求（SSE）
     * onChunk 每次收到内容片段时回调
     * onComplete 正常结束回调
     * onError 异常回调
     */
    void postStream(String url,
                    String apiKey,
                    Object body,
                    Consumer<String> onChunk,
                    Runnable onComplete,
                    Consumer<Throwable> onError) throws Exception;

    /**
     * 判断模型/端点是否支持流式响应。
     * 实现类应缓存探测结果，避免重复探测。
     */
    boolean supportsStream(String modelKey, String baseUrl, String apiKey);

    /**
     * 自动选择流式/非流式请求。
     * 优先尝试流式；失败时自动降级到非流式重试。
     *
     * @param responseType 响应类型（流式时为 Void，结果通过 onChunk/onComplete 回调）
     * @param onChunk 流式模式下的内容片段回调
     * @param onComplete 完成回调（流式/非流式通用）
     * @param onError 错误回调
     * @return 非流式模式下的响应对象；流式模式下返回 null（结果走回调）
     */
    <T> T postAuto(String url,
                    String apiKey,
                    Object body,
                    Class<T> responseType,
                    Consumer<String> onChunk,
                    Runnable onComplete,
                    Consumer<Throwable> onError) throws Exception;
}