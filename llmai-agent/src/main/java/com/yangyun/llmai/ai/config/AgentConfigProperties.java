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


    /** 意图识别（路由）提示词配置：{@code llm.router.*} */
    private Router router = new Router();
    /** 日志输出配置：{@code llm.log.*} */
    private Log log = new Log();
    /** 工具（functionCall）调用循环配置：{@code llm.tool.*} */
    private Tool tool = new Tool();

    private Map<String, AgentInstance> agents = new HashMap<>();

    public AgentInstance resolveAgentConfig(String beanName) {
        return agents.get(beanName);
    }

    @Setter
    @Getter
    public static class Log {
        /**
         * 单条日志里大模型请求体/响应体、工具结果、记忆内容的最大字符数（见 {@code LogText}）。
         * <ul>
         *   <li>{@code 0}（默认）—— 不截断，dev 环境必须保留完整 prompt 才能排障</li>
         *   <li>{@code >0} —— 所有调用点统一按该上限截断（prod 建议 2000）</li>
         *   <li>{@code -1} —— 退回各调用点自己的默认上限</li>
         * </ul>
         */
        private int maxPayloadChars = 0;
    }

    @Setter
    @Getter
    public static class Router {
        /** Agent 描述在路由提示词里最多保留多少字符（超出截断，只留“能做什么”那一句） */
        private int agentDescMaxChars = 60;
        /** 是否把 Agent 关联的知识库名字带给意图识别模型（只带名字，不带说明文本） */
        private boolean includeKnowledgeBases = false;
        /**
         * few-shot 路由示例的总条数上限。
         *
         * <p>从 2 提到 6：2026-09-16 那次「写博客没命中 blogAgent」现场里，
         * 上限 2 只能装下按名字排序的前两个 Agent（blogAgent + chatAgent），
         * finance / system 完全没有示例，模型对「写东西到底给谁」缺少参照。</p>
         */
        private int maxExamples = 6;
        /** 每个 Agent 最多贡献几条路由示例（同一条 route-example 的不同行） */
        private int maxExamplesPerAgent = 1;
        /**
         * 模型没按 JSON 格式回答时，是否补一句格式要求重问一次。
         *
         * <p>背景：同一次事故里路由模型直接把用户的写作要求做了（回了一整篇正文），
         * 旧逻辑当场抛异常降级 chatAgent；催一次格式的成本只有几十 token，
         * 比整轮降级便宜得多。关掉就退回「一次不成即降级」。</p>
         */
        private boolean formatRetry = true;
        /** 示例里用户问题最多多少字符 */
        private int exampleQueryMaxChars = 30;
        /** 路由历史最多回带几轮 */
        private int historyRounds = 3;
        /** 路由历史里用户问题最多多少字符 */
        private int historyQueryMaxChars = 40;
    }

    @Setter
    @Getter
    public static class Tool {
        /** 一次提问里工具调用循环的最大轮次（防止大模型无限要求调用工具） */
        private int maxRounds = 8;
        /**
         * 是否拦截「同一个工具 + 完全相同的参数」的重复调用。
         *
         * <p>第 2 次起不再真正执行工具，而是回喂一句提示，让大模型去问用户或改参数
         * （2026-09-15「查珠海天气空转 6 轮」的直接凶手）。关掉就退回「只靠 maxRounds 兑底」。</p>
         */
        private boolean blockDuplicateCalls = true;
        /**
         * 一次提问里同一个工具最多调几次（含换参数的调用），超出直接不执行。
         * 0 或负数 = 不限制。专治「seq 不对就换 admin1，再不行两个都带」这类换个参数但本质同一次的循环。
         */
        private int maxCallsPerTool = 3;
        /**
         * 回喂给大模型的单条工具结果最多多少字符（超出截断）。
         * 天气接口一次全量 hourly/daily 轻松上万字符，不限长度就会像事故现场那样把 prompt 顶到 2 万 token。
         * 0 或负数 = 不限制。
         */
        private int maxResultChars = 6000;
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
        /**
         * Agent 系统提示词（人设 + 工作流 + 输出要求），支持 yml 多行文本块 {@code |}。
         *
         * <p>留空时 {@code AgentBootstrap} 沿用旧的默认文案「你是{desc}，请简洁准确地回答用户问题」。
         * 想「不改代码只改配置就新增一个 Agent」，把这个字段写全就够了，
         * 参考 {@code app/src/main/resources/application.yml} 里的 {@code blogAgent}。</p>
         */
        private String systemPrompt;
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