package com.yangyun.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.agent.IntentRouter;
import com.yangyun.llmai.ai.bootstrap.FinanceAgentBootstrap;
import com.yangyun.llmai.ai.mcp.McpClientManager;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.file.PathGuard;
import com.yangyun.llmai.file.TextDetector;
import com.yangyun.llmai.file.storage.FileRecordService;
import com.yangyun.llmai.file.storage.FileStorage;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * {@code GET /api/tools} 只返回本地函数工厂工具，MCP 远端工具交给「MCP 管理」页。
 *
 * <p>MCP 工具已注册进同一个 ToolFactory，若不剔除会在工具管理页与 MCP 管理页重复出现。
 */
@DisplayName("工具管理列表剔除 MCP 远端工具")
class ToolsListExcludesMcpTest {

  private ToolFactory toolFactory;
  private McpClientManager mcpClientManager;
  private AiRouterController controller;

  @BeforeEach
  void setUp() {
    toolFactory = new ToolFactory(new com.fasterxml.jackson.databind.ObjectMapper());
    mcpClientManager = mock(McpClientManager.class);

    @SuppressWarnings("unchecked")
    ObjectProvider<McpClientManager> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(mcpClientManager);

    controller =
        new AiRouterController(
            mock(AiConversationService.class),
            mock(AgentRegistry.class),
            toolFactory,
            provider,
            mock(IntentRouter.class),
            mock(FinanceAgentBootstrap.class),
            mock(PathGuard.class),
            new TextDetector(),
            mock(com.yangyun.app.module.chat.ChatHistoryService.class),
            mock(FileStorage.class),
            mock(FileRecordService.class));
  }

  @Test
  @DisplayName("MCP 工具被剔除，本地工具保留且仍带描述")
  void excludesMcpToolsAndKeepsLocalOnes() {
    toolFactory.register(localTool("blog_search", "搜索博客文章"));
    toolFactory.register(localTool("fuyao-meta__list_boards", "MCP 远端工具"));
    when(mcpClientManager.allRegisteredToolNames()).thenReturn(Set.of("fuyao-meta__list_boards"));

    List<String> tools = controller.listTools().getData();

    assertThat(tools).containsExactly("blog_search: 搜索博客文章");
  }

  @Test
  @DisplayName("MCP 客户端不可用时不剔除任何工具")
  void keepsAllToolsWhenMcpUnavailable() {
    @SuppressWarnings("unchecked")
    ObjectProvider<McpClientManager> unavailable = mock(ObjectProvider.class);
    when(unavailable.getIfAvailable()).thenReturn(null);
    AiRouterController controllerWithoutMcp =
        new AiRouterController(
            mock(AiConversationService.class),
            mock(AgentRegistry.class),
            toolFactory,
            unavailable,
            mock(IntentRouter.class),
            mock(FinanceAgentBootstrap.class),
            mock(PathGuard.class),
            new TextDetector(),
            mock(com.yangyun.app.module.chat.ChatHistoryService.class),
            mock(FileStorage.class),
            mock(FileRecordService.class));
    toolFactory.register(localTool("fuyao-meta__list_boards", "MCP 远端工具"));

    assertThat(controllerWithoutMcp.listTools().getData())
        .containsExactly("fuyao-meta__list_boards: MCP 远端工具");
  }

  /** 构造一个只带描述的最小工具定义（listTools 只读 name 与 description）。 */
  private static ToolDefinition localTool(String name, String description) {
    return ToolDefinition.builder(name, description).schemaJson("{}").handler(json -> "ok").build();
  }
}
