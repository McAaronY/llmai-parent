package com.yangyun.app.contoller;

import com.yangyun.app.agent.ChatAgent;
import com.yangyun.app.memory.AgentMemoryService;
import com.yangyun.app.memory.MemoryEntry;
import com.yangyun.app.router.AgentRouterService;
import com.yangyun.app.security.SecurityUtils;
import com.yangyun.app.tool.AgentToolBindManager;
import com.yangyun.app.tool.Tool;
import com.yangyun.app.tool.ToolMeta;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@Tag(name = "AI Agent", description = "AI Agent 对话接口")
@SecurityRequirement(name = "bearerAuth")
public class AiRouterController {

    private final ChatAgent chatAgent;
    private final AgentToolBindManager toolBindManager;
    private final AgentMemoryService memoryService;
    private final AgentRouterService routerService;

    public AiRouterController(ChatAgent chatAgent,
                              AgentToolBindManager toolBindManager,
                              AgentMemoryService memoryService,
                              AgentRouterService routerService) {
        this.chatAgent = chatAgent;
        this.toolBindManager = toolBindManager;
        this.memoryService = memoryService;
        this.routerService = routerService;
    }

    @GetMapping("/ai/chat")
    @Operation(summary = "智能多意图对话",
               description = "用户查询先经过意图识别（可能包含多个意图），路由到多个Agent并行处理，最后合并结果")
    public AgentRouterService.RouterResponse chat(@RequestParam("query") String query) {
        return routerService.routeAndProcess(query);
    }

    @GetMapping("/ai/direct")
    @Operation(summary = "直接对话（仅处理Agent）", description = "跳过意图识别，直接调用ChatAgent")
    public String directChat(@RequestParam("query") String query) {
        try {
            return chatAgent.chat(query);
        } catch (Throwable e) {
            return "调用异常：" + e.getMessage();
        }
    }

    @GetMapping("/ai/tools")
    @Operation(summary = "带工具的对话", description = "调用 ChatAgent 并启用绑定工具")
    public String fullToolChat(@RequestParam String query) throws Exception {
        String agentKey = "chatAgentAgent";
        List<ToolMeta> bindMeta = toolBindManager.getAgentBindTools(agentKey);
        List<Tool> llmTools = toolBindManager.convertToLlmTools(bindMeta);
        return chatAgent.chat(query, llmTools);
    }

    @GetMapping("/memory/{agentKey}")
    @Operation(summary = "获取 Agent 记忆", description = "获取指定 Agent 的历史对话记忆")
    public List<MemoryEntry> getMemory(@PathVariable String agentKey) {
        return memoryService.getHistory(agentKey);
    }

    @DeleteMapping("/memory/{agentKey}")
    @Operation(summary = "清除 Agent 记忆", description = "清除指定 Agent 的历史对话记忆")
    public String clearMemory(@PathVariable String agentKey) {
        memoryService.clear(agentKey);
        return "记忆已清除: " + agentKey;
    }

    @GetMapping("/me")
    @Operation(summary = "当前用户信息", description = "获取当前 JWT 认证用户信息")
    public Map<String, Object> currentUser() {
        return Map.of(
                "userId", SecurityUtils.getCurrentUserId(),
                "email", SecurityUtils.getCurrentUserEmail(),
                "claims", SecurityUtils.getCurrentUserClaims()
        );
    }
}
