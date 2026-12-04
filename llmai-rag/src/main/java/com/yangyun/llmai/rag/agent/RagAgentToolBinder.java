package com.yangyun.llmai.rag.agent;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentBuilder;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.rag.service.RagRetriever;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;

/**
 * 把 {@code knowledgeSearch} 工具绑定到「声明了知识库」的 Agent 上（对接 Agent 的入口之二）。
 *
 * <p>为什么不用 {@code @AgentTool(agents = {...})}：知识库是运行期在数据库里增删的， 注解里写死的 Agent 名单没法跟着 {@code
 * rag-metadata} 走。这里在容器刷新完成后扫一遍注册表：
 *
 * <ul>
 *   <li>Agent 的 rag-metadata 声明了 knowledge-bases → 补绑 {@code knowledgeSearch}；
 *   <li>没声明 → 不绑定（避免给所有 Agent 的 prompt 都多塞一个用不上的工具）；
 *   <li>已经绑过 → 跳过（幂等，devtools 重启不会重复追加）。
 * </ul>
 */
public class RagAgentToolBinder {

  private static final Logger log = LoggerFactory.getLogger(RagAgentToolBinder.class);

  /** 工具名（同时用于判断是否已绑定） */
  public static final String TOOL_NAME = "knowledgeSearch";

  private final AgentRegistry agentRegistry;
  private final ToolFactory toolFactory;
  private final RagRetriever retriever;

  public RagAgentToolBinder(
      AgentRegistry agentRegistry, ToolFactory toolFactory, RagRetriever retriever) {
    this.agentRegistry = agentRegistry;
    this.toolFactory = toolFactory;
    this.retriever = retriever;
  }

  @EventListener(ContextRefreshedEvent.class)
  public void onContextRefreshed(ContextRefreshedEvent event) {
    if (toolFactory.get(TOOL_NAME) == null) {
      log.debug("⏭️ {} 工具未注册，跳过 RAG 工具绑定", TOOL_NAME);
      return;
    }
    List<String> bound = new ArrayList<>();
    for (Agent agent : agentRegistry.list()) {
      List<String> knowledgeBases = RagRetriever.knowledgeBasesOf(agent.getRagMetadata());
      if (knowledgeBases.isEmpty() || agent.getTools().contains(TOOL_NAME)) {
        continue;
      }
      Agent rebuilt = AgentBuilder.from(agent).tool(TOOL_NAME).build();
      agentRegistry.registerOrReplace(rebuilt);
      bound.add(agent.getName());
      log.info("🔗 绑定 {} -> Agent {}（知识库: {}）", TOOL_NAME, agent.getName(), knowledgeBases);
    }
    if (!bound.isEmpty()) {
      log.info("✅ RAG 工具绑定完成: {} 个 Agent = {}", bound.size(), bound);
    }
    // 顺带记一行可用知识库，方便排障「为什么没检索到」；
    // 建表/连库有问题时不能把容器启动拖挂，这里只记 WARN。
    try {
      List<String> codes = retriever.availableKnowledgeBaseCodes();
      if (!codes.isEmpty()) {
        log.info("📚 当前可用知识库: {}", codes);
      } else {
        log.info("📚 当前没有已启用的知识库（可在 /api/admin/rag/knowledge-bases 新建）");
      }
    } catch (Exception e) {
      log.warn("⚠️ 读取知识库列表失败（不影响启动，检查 rag_knowledge_bases 表）: {}", e.toString());
    }
  }
}
