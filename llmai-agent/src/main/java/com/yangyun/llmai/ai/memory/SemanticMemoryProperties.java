package com.yangyun.llmai.ai.memory;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 语义记忆配置。
 *
 * <pre>
 * llm:
 *   semantic-memory:
 *     enabled: true            # 关闭后完全退化成「滑动窗口记忆」
 *     async-enabled: true      # 模型当轮没总结时，是否异步再问一次整理语义记忆
 *     max-facts: 8             # 关键事实 / 待办 各最多保留几条
 *     max-chars: 400           # 单个字段最多多少字，防止 prompt 被撑爆
 *     async-config-key: ""     # 异步总结用的模型配置键；留空 = 用 Agent 自己的模型配置
 * </pre>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "llm.semantic-memory")
public class SemanticMemoryProperties {

    /** 是否启用语义记忆 */
    private boolean enabled = true;

    /** 模型当轮没回带语义记忆时，是否异步补写 */
    private boolean asyncEnabled = true;

    /** 关键事实 / 下一步 各最多保留几条 */
    private int maxFacts = 8;

    /** 单字段最大字符数 */
    private int maxChars = 400;

    /** 异步总结使用的模型配置键（llm.agents.&lt;key&gt;）；留空则沿用本轮 Agent 的模型配置 */
    private String asyncConfigKey = "";
}
