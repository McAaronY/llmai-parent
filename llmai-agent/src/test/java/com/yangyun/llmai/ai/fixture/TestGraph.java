package com.yangyun.llmai.ai.fixture;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.agent.IntentRouter;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.client.LlmRequestExecutor;
import com.yangyun.llmai.ai.client.router.DefaultModelRouter;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.ModelProviderProperties;
import com.yangyun.llmai.ai.config.ModelProviderRegistry;
import com.yangyun.llmai.ai.memory.AgentMemoryService;
import com.yangyun.llmai.ai.memory.DefaultAgentMemoryService;
import com.yangyun.llmai.ai.memory.InMemoryMemoryStore;
import com.yangyun.llmai.ai.memory.MemoryStore;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.memory.SemanticMemoryCodec;
import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import com.yangyun.llmai.ai.memory.SemanticMemoryService;
import com.yangyun.llmai.ai.memory.SemanticMemorySummarizer;
import com.yangyun.llmai.ai.session.ConversationSessionStore;
import com.yangyun.llmai.ai.session.InMemoryConversationSessionStore;
import com.yangyun.llmai.ai.skill.SkillFileReader;
import com.yangyun.llmai.ai.skill.SkillLoader;
import com.yangyun.llmai.ai.skill.SkillMarkdownParser;
import com.yangyun.llmai.ai.skill.SkillProperties;
import com.yangyun.llmai.ai.skill.SkillRegistry;
import com.yangyun.llmai.ai.skill.SkillService;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.goal.GoalJudge;
import com.yangyun.llmai.ai.goal.GoalProperties;
import com.yangyun.llmai.ai.permission.PermissionService;
import com.yangyun.llmai.ai.hook.HookRegistry;
import com.yangyun.llmai.ai.todo.TodoManager;
import com.yangyun.llmai.ai.context.ContextCompactService;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 测试夹具：手工装配整条对象图（不启动 Spring 容器），
 * 供意图识别 / 完整流程测试复用。
 *
 * <p>记忆系统按 {@code docs/design/LLM_Memory.md} 的结构装配：
 * MemoryStore（实体存储）→ AgentMemoryService（历史/语义/异常）→ SemanticMemoryService（提示词与异步补写）。</p>
 *
 * <p>注意：{@link #semanticProps} 默认把语义记忆关掉，避免既有流程测试里
 * 多出一次「异步总结」的 LLM 请求（脚本数量是写死的）。
 * 需要验证语义记忆的测试把 {@code semanticProps.setEnabled(true)} 打开即可
 * （或者直接调 {@link #withSemanticMemory()}）。</p>
 */
public class TestGraph {

    public final ObjectMapper objectMapper = new ObjectMapper();
    public final AgentConfigProperties props = new AgentConfigProperties();
    public final SemanticMemoryProperties semanticProps = new SemanticMemoryProperties();
    public final ModelProviderProperties providerProps = new ModelProviderProperties();
    public final ModelProviderRegistry providerRegistry =
            new ModelProviderRegistry(props, providerProps, semanticProps);
    public final StubLlmHttpClient http = new StubLlmHttpClient();
    public final ToolFactory toolFactory = new ToolFactory(objectMapper);

    public final MemoryStore memoryStore = new InMemoryMemoryStore();
    public final AgentMemoryService memory =
            new DefaultAgentMemoryService(memoryStore, props, semanticProps);

    public final LlmRequestExecutor requestExecutor = new LlmRequestExecutor(http);
    public final DefaultModelRouter modelRouter = new DefaultModelRouter(props, providerRegistry);

    /** 技能装配：默认注册表为空（等价于没有可用技能），需要时往里灌技能即可 */
    public final SkillProperties skillProps = new SkillProperties();
    public final SkillRegistry skillRegistry = new SkillRegistry();
    public final SkillLoader skillLoader = new SkillLoader(new SkillMarkdownParser(), skillProps);
    public final SkillFileReader skillFileReader = new SkillFileReader(skillProps);
    public final SkillService skillService =
            new SkillService(skillLoader, skillRegistry, skillProps, skillFileReader, objectMapper);

    public final SemanticMemoryCodec semanticCodec = new SemanticMemoryCodec(objectMapper, semanticProps);
    public final SemanticMemorySummarizer semanticSummarizer =
            new SemanticMemorySummarizer(requestExecutor, modelRouter, memory, semanticCodec, semanticProps);
    public final SemanticMemoryService semanticMemory =
            new SemanticMemoryService(memory, semanticCodec, semanticSummarizer, semanticProps);

    /** P0 Harness 测试依赖 - 使用简化版本避免Spring注解依赖 */
    public final PermissionService permissionService = new PermissionService(true, java.util.Collections.emptyList());
    public final HookRegistry hookRegistry = new HookRegistry();
    public final TodoManager todoManager = new TodoManager();
    public final ContextCompactService contextCompactService = new ContextCompactService(java.util.Collections.emptyList(), 80);
    public final GoalProperties goalProperties = new GoalProperties();
    public final GoalJudge goalJudge = new GoalJudge(null, goalProperties);

    public final LlmChatClient chatClient =
            new LlmChatClient(requestExecutor, modelRouter, memory, semanticMemory,
                    toolFactory, skillService, permissionService, hookRegistry, todoManager,
                    contextCompactService, goalJudge, goalProperties, objectMapper, props, null);
    public final AgentRegistry registry = new AgentRegistry();
    public final IntentRouter intentRouter = new IntentRouter(chatClient, registry, memory, props);
    public final ConversationSessionStore sessionStore = new InMemoryConversationSessionStore();
    public final AiConversationService conversationService =
            new AiConversationService(intentRouter, registry, chatClient, sessionStore, semanticMemory, props);

    public TestGraph() {
        // 流程测试的脚本是固定条数，关掉异步补写就不会有多余的 LLM 调用
        semanticProps.setEnabled(false);
        semanticProps.setAsyncEnabled(false);
    }

    /** 打开语义记忆（历史 + 语义 + 异常全链路） */
    public TestGraph withSemanticMemory() {
        semanticProps.setEnabled(true);
        semanticProps.setAsyncEnabled(true);
        return this;
    }

    public static TestGraph create() {
        return new TestGraph();
    }
}
