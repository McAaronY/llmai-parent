package com.yangyun.llmai.ai.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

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

  /** 请求失败后的最大重试次数（不含首请求）。依次尝试备用模型、回切原模型。 */
  private int retryMaxAttempts = 2;

  /** 备用重试模型（可跨供应商）：llm.fallback.*，凭据从 .env 读取。 */
  private Fallback fallback = new Fallback();

  /** 跨供应商备用模型配置。model 为空时退回同网关换模型名的旧行为。 */
  public static class Fallback {
    private String baseUrl = "";
    private String apiKey = "";
    private String model = "";

    public String getBaseUrl() {
      return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
      this.baseUrl = baseUrl;
    }

    public String getApiKey() {
      return apiKey;
    }

    public void setApiKey(String apiKey) {
      this.apiKey = apiKey;
    }

    public String getModel() {
      return model;
    }

    public void setModel(String model) {
      this.model = model;
    }
  }

  /** LLM HTTP 客户端实现类型：jdk / okhttp（可撤换，见 docs/modules/llmai-agent.md） */
  private String httpClientType = "jdk";

  /** 意图识别（路由）提示词配置：{@code llm.router.*} */
  private Router router = new Router();

  /** LLM HTTP 客户端超时配置：{@code llm.http.*} */
  private Http http = new Http();

  /** 日志输出配置：{@code llm.log.*} */
  private Log log = new Log();

  /** 工具（functionCall）调用循环配置：{@code llm.tool.*} */
  private Tool tool = new Tool();

  /** 流式响应配置：{@code llm.stream.*} */
  private StreamConfig stream = new StreamConfig();

  private Map<String, AgentInstance> agents = new HashMap<>();

  public AgentInstance resolveAgentConfig(String beanName) {
    return agents.get(beanName);
  }

  /**
   * 调用大模型用的 HTTP 客户端超时。
   *
   * <p>读超时原来在 {@code OkHttpLlmHttpClient} 里写死 120s：现场有一次模型 120 秒没回，
   * 线程一直挂着，最后用户拿到一句「处理失败：timeout」。现在可按供应商实际快慢调， 配合 {@code llm.fallback-models} 的备用模型重试使用。
   */
  public static class Http {
    /** 建连超时（秒） */
    private int connectTimeoutSeconds = 15;

    /** 读超时（秒）：等模型吐字的最长时间 */
    private int readTimeoutSeconds = 120;

    /** 写超时（秒）：发大 prompt 的时间 */
    private int writeTimeoutSeconds = 30;

    public int getConnectTimeoutSeconds() {
      return connectTimeoutSeconds;
    }

    public void setConnectTimeoutSeconds(int connectTimeoutSeconds) {
      this.connectTimeoutSeconds = connectTimeoutSeconds;
    }

    public int getReadTimeoutSeconds() {
      return readTimeoutSeconds;
    }

    public void setReadTimeoutSeconds(int readTimeoutSeconds) {
      this.readTimeoutSeconds = readTimeoutSeconds;
    }

    public int getWriteTimeoutSeconds() {
      return writeTimeoutSeconds;
    }

    public void setWriteTimeoutSeconds(int writeTimeoutSeconds) {
      this.writeTimeoutSeconds = writeTimeoutSeconds;
    }
  }

  public static class Log {
    /**
     * 单条日志里大模型请求体/响应体、工具结果、记忆内容的最大字符数（见 {@code LogText}）。
     *
     * <ul>
     *   <li>{@code 0}（默认）—— 不截断，dev 环境必须保留完整 prompt 才能排障
     *   <li>{@code >0} —— 所有调用点统一按该上限截断（prod 建议 2000）
     *   <li>{@code -1} —— 退回各调用点自己的默认上限
     * </ul>
     */
    private int maxPayloadChars = 0;

    public int getMaxPayloadChars() {
      return maxPayloadChars;
    }

    public void setMaxPayloadChars(int maxPayloadChars) {
      this.maxPayloadChars = maxPayloadChars;
    }
  }

  public static class Router {
    /** Agent 描述在路由提示词里最多保留多少字符（超出截断，只留“能做什么”那一句） */
    private int agentDescMaxChars = 60;

    /** 是否把 Agent 关联的知识库名字带给意图识别模型（只带名字，不带说明文本） */
    private boolean includeKnowledgeBases = false;

    /**
     * 能力清单里是否带每个 Agent 的工具名（如 {@code [工具: httpGet,queryWeather]}）。
     *
     * <p>默认开。2026-09-16「网址问题被丢给 financeAgent」的直接原因就是清单只有中文描述、 看不出谁能打开网址——工具名是比描述更硬的能力依据。
     */
    private boolean includeTools = true;

    /**
     * 是否执行意图识别返回的全部 route（false = 只执行置信度最高的一条）。
     *
     * <p>旧行为是逐条执行再把答案拼接：模型多回一条就白烧一次大模型调用， 还会把错 Agent 的答案混进最终回答。
     */
    private boolean executeMultiRoutes = false;

    /**
     * few-shot 路由示例的总条数上限。
     *
     * <p>从 2 提到 6：2026-09-16 那次「写博客没命中 blogAgent」现场里， 上限 2 只能装下按名字排序的前两个 Agent（blogAgent +
     * chatAgent）， finance / system 完全没有示例，模型对「写东西到底给谁」缺少参照。
     */
    private int maxExamples = 6;

    /** 每个 Agent 最多贡献几条路由示例（同一条 route-example 的不同行） */
    private int maxExamplesPerAgent = 1;

    /**
     * 模型没按 JSON 格式回答时，是否补一句格式要求重问一次。
     *
     * <p>背景：同一次事故里路由模型直接把用户的写作要求做了（回了一整篇正文）， 旧逻辑当场抛异常降级 chatAgent；催一次格式的成本只有几十 token，
     * 比整轮降级便宜得多。关掉就退回「一次不成即降级」。
     */
    private boolean formatRetry = true;

    /** 示例里用户问题最多多少字符 */
    private int exampleQueryMaxChars = 30;

    /** 路由历史最多回带几轮 */
    private int historyRounds = 3;

    /** 路由历史里用户问题最多多少字符 */
    private int historyQueryMaxChars = 40;

    // ==================== 手动 getter/setter ====================
    public int getAgentDescMaxChars() {
      return agentDescMaxChars;
    }

    public void setAgentDescMaxChars(int agentDescMaxChars) {
      this.agentDescMaxChars = agentDescMaxChars;
    }

    public boolean isIncludeKnowledgeBases() {
      return includeKnowledgeBases;
    }

    public void setIncludeKnowledgeBases(boolean includeKnowledgeBases) {
      this.includeKnowledgeBases = includeKnowledgeBases;
    }

    public boolean isIncludeTools() {
      return includeTools;
    }

    public void setIncludeTools(boolean includeTools) {
      this.includeTools = includeTools;
    }

    public boolean isExecuteMultiRoutes() {
      return executeMultiRoutes;
    }

    public void setExecuteMultiRoutes(boolean executeMultiRoutes) {
      this.executeMultiRoutes = executeMultiRoutes;
    }

    public int getMaxExamples() {
      return maxExamples;
    }

    public void setMaxExamples(int maxExamples) {
      this.maxExamples = maxExamples;
    }

    public int getMaxExamplesPerAgent() {
      return maxExamplesPerAgent;
    }

    public void setMaxExamplesPerAgent(int maxExamplesPerAgent) {
      this.maxExamplesPerAgent = maxExamplesPerAgent;
    }

    public boolean isFormatRetry() {
      return formatRetry;
    }

    public void setFormatRetry(boolean formatRetry) {
      this.formatRetry = formatRetry;
    }

    public int getExampleQueryMaxChars() {
      return exampleQueryMaxChars;
    }

    public void setExampleQueryMaxChars(int exampleQueryMaxChars) {
      this.exampleQueryMaxChars = exampleQueryMaxChars;
    }

    public int getHistoryRounds() {
      return historyRounds;
    }

    public void setHistoryRounds(int historyRounds) {
      this.historyRounds = historyRounds;
    }

    public int getHistoryQueryMaxChars() {
      return historyQueryMaxChars;
    }

    public void setHistoryQueryMaxChars(int historyQueryMaxChars) {
      this.historyQueryMaxChars = historyQueryMaxChars;
    }
  }

  public static class Tool {
    /** 一次提问里工具调用循环的最大轮次（防止大模型无限要求调用工具） */
    private int maxRounds = 8;

    /**
     * 是否拦截「同一个工具 + 完全相同的参数」的重复调用。
     *
     * <p>第 2 次起不再真正执行工具，而是回喂一句提示，让大模型去问用户或改参数 （2026-09-15「查珠海天气空转 6 轮」的直接凶手）。关掉就退回「只靠 maxRounds
     * 兑底」。
     */
    private boolean blockDuplicateCalls = true;

    /** 一次提问里同一个工具最多调几次（含换参数的调用），超出直接不执行。 0 或负数 = 不限制。专治「seq 不对就换 admin1，再不行两个都带」这类换个参数但本质同一次的循环。 */
    private int maxCallsPerTool = 3;

    /**
     * 结果以这些前缀开头 = 「本轮到此为止」（成功但要求模型转述给用户并结束，例如让用户回编号）。
     *
     * <p>给还没改成返回 {@code ToolOutcome} 的老工具用的等价开关： 天气消歧清单本来就要求「列候选 + 问用户 + 结束本轮」，靠提示词劝不如框架直接掐掉循环。
     */
    private List<String> stopResultPrefixes = new ArrayList<>(List.of("【需要用户选择】"));

    /**
     * 结果以这些前缀开头 = 「失败且不要再试」（同参数重发必然还是同一句，直接收尾回答）。
     *
     * <p>注意别把「请补全参数」这类**要求模型换个参数再调一次**的文案放进来： 那是有出路的重试，不是死路。
     */
    private List<String> noRetryResultPrefixes =
        new ArrayList<>(List.of("【已拦截】", "【参数不合法】", "【工具未启用】"));

    /**
     * 回喂给大模型的单条工具结果最多多少字符（超出截断）。 天气接口一次全量 hourly/daily 轻松上万字符，不限长度就会像事故现场那样把 prompt 顶到 2 万 token。 0
     * 或负数 = 不限制。
     */
    private int maxResultChars = 6000;

    // ==================== 手动 getter/setter ====================
    public int getMaxRounds() {
      return maxRounds;
    }

    public void setMaxRounds(int maxRounds) {
      this.maxRounds = maxRounds;
    }

    public boolean isBlockDuplicateCalls() {
      return blockDuplicateCalls;
    }

    public void setBlockDuplicateCalls(boolean blockDuplicateCalls) {
      this.blockDuplicateCalls = blockDuplicateCalls;
    }

    public int getMaxCallsPerTool() {
      return maxCallsPerTool;
    }

    public void setMaxCallsPerTool(int maxCallsPerTool) {
      this.maxCallsPerTool = maxCallsPerTool;
    }

    public List<String> getStopResultPrefixes() {
      return stopResultPrefixes;
    }

    public void setStopResultPrefixes(List<String> stopResultPrefixes) {
      this.stopResultPrefixes = stopResultPrefixes;
    }

    public List<String> getNoRetryResultPrefixes() {
      return noRetryResultPrefixes;
    }

    public void setNoRetryResultPrefixes(List<String> noRetryResultPrefixes) {
      this.noRetryResultPrefixes = noRetryResultPrefixes;
    }

    public int getMaxResultChars() {
      return maxResultChars;
    }

    public void setMaxResultChars(int maxResultChars) {
      this.maxResultChars = maxResultChars;
    }
  }

  /** 流式响应配置：{@code llm.stream.*} */
  public static class Stream {
    /** 总开关：是否启用流式响应（SSE） */
    private boolean enabled = true;

    /** 探测失败时自动降级到非流式 */
    private boolean autoFallback = true;

    /** 探测超时（秒） */
    private int probeTimeoutSeconds = 5;

    /** 增量解析工具调用（流式时实时检测 tool_calls） */
    private boolean incrementalParse = true;

    public boolean isEnabled() {
      return enabled;
    }

    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }

    public boolean isAutoFallback() {
      return autoFallback;
    }

    public void setAutoFallback(boolean autoFallback) {
      this.autoFallback = autoFallback;
    }

    public int getProbeTimeoutSeconds() {
      return probeTimeoutSeconds;
    }

    public void setProbeTimeoutSeconds(int probeTimeoutSeconds) {
      this.probeTimeoutSeconds = probeTimeoutSeconds;
    }

    public boolean isIncrementalParse() {
      return incrementalParse;
    }

    public void setIncrementalParse(boolean incrementalParse) {
      this.incrementalParse = incrementalParse;
    }
  }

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
     * <p>留空时 {@code AgentBootstrap} 沿用旧的默认文案「你是{desc}，请简洁准确地回答用户问题」。 想「不改代码只改配置就新增一个
     * Agent」，把这个字段写全就够了， 参考 {@code app/src/main/resources/application.yml} 里的 {@code blogAgent}。
     */
    private String systemPrompt;

    /** 该 Agent 绑定的工具名列表（空 = 绑定全部可用工具） */
    private List<String> tools = new ArrayList<>();

    /** 意图识别路由示例，格式：用户问题=>工具名或none（空 = 不生成该 Agent 的示例） */
    private String routeExample;

    /**
     * RAG 元数据：告知意图识别大模型该 Agent 关联了哪些知识库 / 文档来源。
     *
     * <p>例如：
     *
     * <pre>
     *   rag-metadata:
     *     knowledge-bases:
     *       - finance-glossary     # 金融术语词典
     *       - annual-reports       # 年报库
     *     description: 包含金融术语词典与上市公司年报，可补充金融术语解释与公司基本面
     * </pre>
     *
     * <p>该字段会拼进 {@code IntentRouter} 的 system prompt，让意图识别 LLM 在用户问题涉及相关知识时优先路由到本 Agent。
     */
    private Map<String, Object> ragMetadata = new HashMap<>();

    /**
     * Handoff 模式：工具执行完成后，把结果交给指定 Agent 总结生成最终回答。
     *
     * <p>为空（默认）= 标准 ReAct 模式，当前 Agent 自己生成回答。
     *
     * <p>配置目标 Agent 名称（如 {@code chatAgent}），则： 1. 当前 Agent 以 {@code toolsOnly=true} 跑工具循环 2.
     * 工具结果喂给目标 Agent 生成最终回答
     */
    private String handoffTo;

    // ==================== 手动 getter/setter ====================
    public String getBaseUrl() {
      return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
      this.baseUrl = baseUrl;
    }

    public String getApiKey() {
      return apiKey;
    }

    public void setApiKey(String apiKey) {
      this.apiKey = apiKey;
    }

    public String getModel() {
      return model;
    }

    public void setModel(String model) {
      this.model = model;
    }

    public Double getTemperature() {
      return temperature;
    }

    public void setTemperature(Double temperature) {
      this.temperature = temperature;
    }

    public Integer getMaxTokens() {
      return maxTokens;
    }

    public void setMaxTokens(Integer maxTokens) {
      this.maxTokens = maxTokens;
    }

    public Boolean getMemoryEnabled() {
      return memoryEnabled;
    }

    public void setMemoryEnabled(Boolean memoryEnabled) {
      this.memoryEnabled = memoryEnabled;
    }

    public String getProvider() {
      return provider;
    }

    public void setProvider(String provider) {
      this.provider = provider;
    }

    public Boolean getStream() {
      return stream;
    }

    public void setStream(Boolean stream) {
      this.stream = stream;
    }

    public Map<String, Object> getExtraBody() {
      return extraBody;
    }

    public void setExtraBody(Map<String, Object> extraBody) {
      this.extraBody = extraBody;
    }

    public List<String> getFallbackModels() {
      return fallbackModels;
    }

    public void setFallbackModels(List<String> fallbackModels) {
      this.fallbackModels = fallbackModels;
    }

    public String getDesc() {
      return desc;
    }

    public void setDesc(String desc) {
      this.desc = desc;
    }

    public String getSystemPrompt() {
      return systemPrompt;
    }

    public void setSystemPrompt(String systemPrompt) {
      this.systemPrompt = systemPrompt;
    }

    public List<String> getTools() {
      return tools;
    }

    public void setTools(List<String> tools) {
      this.tools = tools;
    }

    public String getRouteExample() {
      return routeExample;
    }

    public void setRouteExample(String routeExample) {
      this.routeExample = routeExample;
    }

    public Map<String, Object> getRagMetadata() {
      return ragMetadata;
    }

    public void setRagMetadata(Map<String, Object> ragMetadata) {
      this.ragMetadata = ragMetadata;
    }

    public String getHandoffTo() {
      return handoffTo;
    }

    public void setHandoffTo(String handoffTo) {
      this.handoffTo = handoffTo;
    }
  }

  // ==================== 外部类 getter/setter ====================

  public String getBaseUrl() {
    return baseUrl;
  }

  public void setBaseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
  }

  public String getApiKey() {
    return apiKey;
  }

  public void setApiKey(String apiKey) {
    this.apiKey = apiKey;
  }

  public String getDefaultModel() {
    return defaultModel;
  }

  public void setDefaultModel(String defaultModel) {
    this.defaultModel = defaultModel;
  }

  public double getDefaultTemperature() {
    return defaultTemperature;
  }

  public void setDefaultTemperature(double defaultTemperature) {
    this.defaultTemperature = defaultTemperature;
  }

  public int getDefaultMaxTokens() {
    return defaultMaxTokens;
  }

  public void setDefaultMaxTokens(int defaultMaxTokens) {
    this.defaultMaxTokens = defaultMaxTokens;
  }

  public boolean isMemoryEnabled() {
    return memoryEnabled;
  }

  public void setMemoryEnabled(boolean memoryEnabled) {
    this.memoryEnabled = memoryEnabled;
  }

  public int getMemoryMaxRounds() {
    return memoryMaxRounds;
  }

  public void setMemoryMaxRounds(int memoryMaxRounds) {
    this.memoryMaxRounds = memoryMaxRounds;
  }

  public String getMemoryStore() {
    return memoryStore;
  }

  public void setMemoryStore(String memoryStore) {
    this.memoryStore = memoryStore;
  }

  public long getMemoryTtlSeconds() {
    return memoryTtlSeconds;
  }

  public void setMemoryTtlSeconds(long memoryTtlSeconds) {
    this.memoryTtlSeconds = memoryTtlSeconds;
  }

  public List<String> getFallbackModels() {
    return fallbackModels;
  }

  public void setFallbackModels(List<String> fallbackModels) {
    this.fallbackModels = fallbackModels;
  }

  public int getRetryMaxAttempts() {
    return retryMaxAttempts;
  }

  public void setRetryMaxAttempts(int retryMaxAttempts) {
    this.retryMaxAttempts = retryMaxAttempts;
  }

  public Fallback getFallback() {
    return fallback;
  }

  public void setFallback(Fallback fallback) {
    this.fallback = fallback;
  }

  public String getHttpClientType() {
    return httpClientType;
  }

  public void setHttpClientType(String httpClientType) {
    this.httpClientType = httpClientType;
  }

  public Router getRouter() {
    return router;
  }

  public void setRouter(Router router) {
    this.router = router;
  }

  public Http getHttp() {
    return http;
  }

  public void setHttp(Http http) {
    this.http = http;
  }

  public Log getLog() {
    return log;
  }

  public void setLog(Log log) {
    this.log = log;
  }

  public Tool getTool() {
    return tool;
  }

  public void setTool(Tool tool) {
    this.tool = tool;
  }

  public StreamConfig getStream() {
    return stream;
  }

  public void setStream(StreamConfig stream) {
    this.stream = stream;
  }

  public Map<String, AgentInstance> getAgents() {
    return agents;
  }

  public void setAgents(Map<String, AgentInstance> agents) {
    this.agents = agents;
  }
}
