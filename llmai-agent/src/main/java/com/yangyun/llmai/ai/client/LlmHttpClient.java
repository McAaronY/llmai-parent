package com.yangyun.llmai.ai.client;

import com.yangyun.llmai.ai.log.LogText;

import java.util.function.Consumer;

public interface LlmHttpClient {

    /**
     * 日志用：默认不截断（dev 必须看到完整的 prompt 与模型响应）。
     *
     * <p>实际上限由 {@code llm.log.max-payload-chars} 决定：0=全量，&gt;0=统一上限，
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
}