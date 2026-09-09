package com.yangyun.llmai.ai.client;

import java.util.function.Consumer;

public interface LlmHttpClient {

    /** 日志用：超长文本截断，避免刷屏 */
    static String abbreviate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...(截断,总长度=" + s.length() + ")";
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