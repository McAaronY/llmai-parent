package com.yangyun.llmai.ai.team;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolHandler;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Teammate 工具：管理 Agent 团队
 * <p>
 * 支持动作：
 * - spawn: 创建新队友
 * - send: 发送消息给队友
 * - broadcast: 广播消息
 * - list: 列出所有队友
 * - shutdown: 关闭队友
 * - status: 查看队友状态
 */
@Component
public class TeammateTool implements ToolHandler {

    private static final Logger log = LoggerFactory.getLogger(TeammateTool.class);

    private static final Set<String> VALID_ACTIONS = Set.of(
            "spawn", "send", "broadcast", "list", "shutdown", "status"
    );

    private final TeammateManager teammateManager;
    private final ObjectMapper objectMapper;

    public TeammateTool(TeammateManager teammateManager, ObjectMapper objectMapper) {
        this.teammateManager = teammateManager;
        this.objectMapper = objectMapper;
    }

    @Override
    public Object invoke(String argsJson) throws Exception {
        Map<String, Object> args = parseArgs(argsJson);
        String action = extractRequired(args, "action", "action 不能为空，支持: " + VALID_ACTIONS);

        if (!VALID_ACTIONS.contains(action)) {
            return ToolOutcome.terminal("未知 action: '" + action + "'，支持: " + VALID_ACTIONS);
        }

        return switch (action) {
            case "spawn" -> handleSpawn(args);
            case "send" -> handleSend(args);
            case "broadcast" -> handleBroadcast(args);
            case "list" -> handleList();
            case "shutdown" -> handleShutdown(args);
            case "status" -> handleStatus(args);
            default -> ToolOutcome.terminal("未实现的 action: " + action);
        };
    }

    private ToolOutcome handleSpawn(Map<String, Object> args) {
        String name = extractRequired(args, "name", "队友名称不能为空");
        String role = extractRequired(args, "role", "角色描述不能为空");
        String prompt = (String) args.get("prompt");

        try {
            String result = teammateManager.spawn(name, role, prompt);
            return ToolOutcome.ok("队友已创建: " + result + (prompt != null ? " 并开始执行任务" : ""));
        } catch (IllegalStateException e) {
            return ToolOutcome.error(e.getMessage());
        }
    }

    private ToolOutcome handleSend(Map<String, Object> args) {
        String to = extractRequired(args, "to", "接收者不能为空");
        String content = extractRequired(args, "content", "消息内容不能为空");
        String from = (String) args.get("from");

        teammateManager.send(from != null ? from : "system", to, content);
        return ToolOutcome.ok("消息已发送给 " + to);
    }

    private ToolOutcome handleBroadcast(Map<String, Object> args) {
        String content = extractRequired(args, "content", "广播内容不能为空");
        String from = (String) args.get("from");

        teammateManager.broadcast(from != null ? from : "system", content);
        return ToolOutcome.ok("广播已发送给所有队友");
    }

    private ToolOutcome handleList() {
        var teammates = teammateManager.listAll();
        if (teammates.isEmpty()) {
            return ToolOutcome.ok("暂无队友");
        }

        StringBuilder sb = new StringBuilder("队友列表:\n");
        for (Teammate t : teammates) {
            sb.append(String.format("  - %s (%s): %s | worktree=%s | 最后活跃: %s\n",
                    t.name(), t.role(), t.status(), t.worktreePath(),
                    new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date(t.lastActiveAt()))));
        }
        return ToolOutcome.ok(sb.toString());
    }

    private ToolOutcome handleShutdown(Map<String, Object> args) {
        String name = extractRequired(args, "name", "队友名称不能为空");
        teammateManager.shutdown(name);
        return ToolOutcome.ok("队友 " + name + " 已关闭");
    }

    private ToolOutcome handleStatus(Map<String, Object> args) {
        String name = extractRequired(args, "name", "队友名称不能为空");
        var opt = teammateManager.get(name);
        if (opt.isEmpty()) {
            return ToolOutcome.error("队友不存在: " + name);
        }
        Teammate t = opt.get();
        return ToolOutcome.ok(String.format("""
                队友: %s
                角色: %s
                状态: %s
                工作目录: %s
                创建时间: %s
                最后活跃: %s""",
                t.name(), t.role(), t.status(), t.worktreePath(),
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date(t.createdAt())),
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date(t.lastActiveAt()))
        ));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseArgs(String argsJson) throws Exception {
        if (argsJson == null || argsJson.isBlank()) {
            return new LinkedHashMap<>();
        }
        JsonNode node = objectMapper.readTree(argsJson);
        Map<String, Object> map = new LinkedHashMap<>();
        node.fields().forEachRemaining(e -> map.put(e.getKey(), e.getValue()));
        return map;
    }

    private String extractRequired(Map<String, Object> args, String key, String errorMsg) {
        Object val = args.get(key);
        if (val == null || (val instanceof String s && s.isBlank())) {
            throw new IllegalArgumentException(errorMsg);
        }
        return val.toString();
    }
}