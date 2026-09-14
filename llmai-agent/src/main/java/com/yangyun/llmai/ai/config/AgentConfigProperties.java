package com.yangyun.llmai.ai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Setter
@Getter
@ConfigurationProperties(prefix = "llm")
public class AgentConfigProperties {

    private String baseUrl = "https://apihub.agnes-ai.com/v1";
    private String apiKey = "";
    private String defaultModel = "agnes-2.0-flash";
    private double defaultTemperature = 0.1;
    private int defaultMaxTokens = 4096;
    private boolean memoryEnabled = true;
    private int memoryMaxRounds = 10;
    private String memoryStore = "memory";
    private long memoryTtlSeconds = 604800L;
    private List<String> fallbackModels = new ArrayList<>();

    /** LLM HTTP 客户端实现类型：jdk / okhttp（可撤换，见 docs/llmai-agent.md） */
    private String httpClientType = "jdk";


    private Map<String, AgentInstance> agents = new HashMap<>();

    public AgentInstance resolveAgentConfig(String beanName) {
        return agents.get(beanName);
    }

    @Setter
    @Getter
    public static class AgentInstance {
        private String baseUrl;
        private String apiKey;
        private String model;
        private Double temperature;
        private Integer maxTokens;
        private Boolean memoryEnabled;
        private String provider; // 新增：如 "openai", "nvidia", "aliyun"
        private Boolean stream; // 新增：是否使用流式传输 (SSE)
        private Map<String, Object> extraBody; // 新增：提供商特定的额外请求体字段
        private List<String> fallbackModels = new ArrayList<>();
        /** Agent 描述（用于意图识别时提供给大模型的能力列表） */
        private String desc;
        /** 该 Agent 绑定的工具名列表（空 = 绑定全部可用工具） */
        private List<String> tools = new ArrayList<>();
        /** 意图识别路由示例，格式：用户问题=>工具名或none（空 = 不生成该 Agent 的示例） */
        private String routeExample;
        /**
         * RAG 元数据：告知意图识别大模型该 Agent 关联了哪些知识库 / 文档来源。
         * <p>例如：</p>
         * <pre>
         *   rag-metadata:
         *     knowledge-bases:
         *       - finance-glossary     # 金融术语词典
         *       - annual-reports       # 年报库
         *     description: 包含金融术语词典与上市公司年报，可补充金融术语解释与公司基本面
         * </pre>
         * <p>该字段会拼进 {@code IntentRouter} 的 system prompt，让意图识别 LLM
         * 在用户问题涉及相关知识时优先路由到本 Agent。</p>
         */
        private Map<String, Object> ragMetadata = new HashMap<>();
    }
}