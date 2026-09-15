package com.yangyun.llmai.ai.log;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 启动时把 {@code llm.log.max-payload-chars} 应用到 {@link LogText} 上。
 *
 * <p>为什么要单独一个 Bean：日志截断发生在静态工具类里（各处都在拼日志，不想为了一个开关
 * 把配置对象传遍全模块），所以需要一个装配点在容器启动时配置它一次。</p>
 *
 * <ul>
 *   <li>dev：配 {@code 0} —— 大模型请求/响应、工具结果全量进日志，排障才看得到真实 prompt</li>
 *   <li>prod：建议 {@code 2000} —— 控制磁盘与噪音</li>
 * </ul>
 */
public class LogPayloadConfigurer {

    private static final Logger log = LoggerFactory.getLogger(LogPayloadConfigurer.class);

    public LogPayloadConfigurer(int maxPayloadChars) {
        LogText.configure(maxPayloadChars);
        log.info("📝 日志截断上限: {}", LogText.isFullPayload()
                ? "不截断（全量输出，含完整 prompt 与模型响应）"
                : maxPayloadChars + " 字符（要全量把 llm.log.max-payload-chars 设为 0）");
    }
}
