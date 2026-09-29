package com.yangyun.app.config;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.config.HttpToolProperties;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 「只改配置就能新增 Agent」的落地验证：跑真实 Spring 容器（application.yml + 当前 profile）。
 *
 * <p>三件事必须同时成立，否则配置就是无效的：</p>
 * <ol>
 *   <li>写在 {@code application.yml} 里的公共 Agent（blogAgent）确实被注册了，
 *       而且没有被 profile 文件里的 {@code llm.agents} 冲掉（跨文件 map 合并）；</li>
 *   <li>人设正文来自 {@code llm.agents.blogAgent.system-prompt}，不是代码拼的那句默认文案；</li>
 *   <li>HTTP 工具的 functionCall 真的进了函数工厂，写操作那个不允许缓存。</li>
 * </ol>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentConfigBootstrapTest {

    @Autowired
    private AgentRegistry agentRegistry;

    @Autowired
    private ToolFactory toolFactory;

    @Autowired
    private HttpToolProperties httpToolProperties;

    @Autowired
    private com.yangyun.llmai.ai.config.AgentConfigProperties configProperties;

    @Autowired
    private com.yangyun.llmai.ai.memory.SemanticMemoryProperties semanticMemoryProperties;

    @Test
    @DisplayName("blogAgent 由配置注册：人设、描述、工具、模型参数全部生效")
    void blogAgentRegisteredFromYml() {
        Agent blog = agentRegistry.require("blogAgent");

        assertThat(blog.getDescription()).contains("博客");
        assertThat(blog.getSystemPrompt())
                .as("提示词逐字来自 yml")
                .contains("博客写作助手")
                .contains("## 正文硬要求")
                .doesNotContain("请简洁准确地回答用户问题");
        assertThat(blog.getTools()).contains("httpGet");
        assertThat(blog.getRouteExample()).contains("Spring Boot");
    }

    @Test
    @DisplayName("profile 文件里的 Agent 没被 application.yml 冲掉（map 跨文件合并）")
    void profileAgentsStillAlive() {
        assertThat(agentRegistry.get("chatAgent")).isPresent();
        assertThat(agentRegistry.get("systemAgent")).isPresent();
        assertThat(agentRegistry.get("routerAgent")).isPresent();
    }

    @Test
    @DisplayName("imageAgent 由配置注册：只持有两个出图工具，出图工具绑定 imageAgent+blogAgent")
    void imageAgentRegisteredAndOwnsImageTools() {
        Agent image = agentRegistry.require("imageAgent");
        assertThat(image.getDescription()).contains("图片生成");
        assertThat(image.getTools()).containsExactlyInAnyOrder("generateImage", "generateImageFromImage");

        // 出图工具允许 imageAgent（专用出图）与 blogAgent（文章配图），chatAgent 不白拿出图能力
        ToolDefinition generate = toolFactory.get("generateImage");
        ToolDefinition edit = toolFactory.get("generateImageFromImage");
        assertThat(generate.meta().allowedAgents()).containsExactlyInAnyOrder("imageAgent", "blogAgent");
        assertThat(edit.meta().allowedAgents()).containsExactlyInAnyOrder("imageAgent", "blogAgent");
        assertThat(generate.isCacheable()).as("按张计费，绝不能复用上次结果").isFalse();
        assertThat(edit.isCacheable()).isFalse();
    }

    @Test
    @DisplayName("HTTP functionCall 已注册：httpGet 绑给 chatAgent+blogAgent，httpRequest 不缓存")
    void httpToolsRegistered() {
        ToolDefinition get = toolFactory.get("httpGet");
        ToolDefinition write = toolFactory.get("httpRequest");

        assertThat(get).isNotNull();
        assertThat(write).isNotNull();
        // 绑定以工作区配置为准：httpGet 给 chatAgent（能抓网页）+ blogAgent（查资料），
        // httpRequest 只给 chatAgent；两者都不能给"不知道是谁"的兜底路径以外扩散
        assertThat(get.meta().allowedAgents()).contains("chatAgent", "blogAgent");
        assertThat(get.isCacheable()).isTrue();
        assertThat(write.isCacheable()).as("写操作绝不能复用上次结果").isFalse();
        assertThat(toolFactory.get("httpPostJson")).as("已合并进 httpRequest，不再单独占 prompt")
                .isNull();
        assertThat(toolFactory.get("httpPostForm")).as("已合并进 httpRequest 的 formParams")
                .isNull();
    }

    @Test
    @DisplayName("llm.router 与 routerAgent 的键确实绑定上了（写错 key 时这里就会红）")
    void routerConfigIsBound() {
        var router = configProperties.getRouter();
        assertThat(router.getMaxExamples()).as("llm.router.max-examples").isEqualTo(6);
        assertThat(router.getMaxExamplesPerAgent()).as("llm.router.max-examples-per-agent").isEqualTo(1);
        assertThat(router.isFormatRetry()).as("llm.router.format-retry").isTrue();

        var routerAgent = configProperties.getAgents().get("routerAgent");
        assertThat(routerAgent).isNotNull();
        assertThat(routerAgent.getTemperature())
                .as("分类任务不该用聊天的 0.5 温度")
                .isEqualTo(0.1);
        assertThat(routerAgent.getMaxTokens())
                .as("额度小到写不下一篇文章、又足够装下思考+几十个字 JSON")
                .isEqualTo(2048);
        assertThat(routerAgent.getMemoryEnabled()).isFalse();
        assertThat(semanticMemoryProperties.getSummarizerMaxTokens())
                .as("llm.semantic-memory.summarizer-max-tokens")
                .isEqualTo(1500);
    }

    @Test
    @DisplayName("llm.http-tool 配置被绑定（默认值也能读到）")
    void httpToolPropertiesBound() {
        assertThat(httpToolProperties.getAllowedSchemes()).contains("http", "https");
        assertThat(httpToolProperties.getMaxResponseChars()).isPositive();
        assertThat(httpToolProperties.getMaxRedirects()).isPositive();
    }
}
