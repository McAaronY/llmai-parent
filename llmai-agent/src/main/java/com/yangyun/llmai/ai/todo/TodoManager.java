package com.yangyun.llmai.ai.todo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Todo 管理器
 */
@Component
public class TodoManager {

    private static final Logger log = LoggerFactory.getLogger(TodoManager.class);
    private final Map<String, List<TodoItem>> agentTodos = new ConcurrentHashMap<>();
    private static final int MAX_TODOS = 20;

    public String updateTodos(String agentName, List<TodoItem> items) {
        if (items == null) items = List.of();
        if (items.size() > MAX_TODOS) throw new IllegalArgumentException("Todo 列表最多 " + MAX_TODOS + " 项");
        long inProgressCount = items.stream().filter(i -> i.status() == TodoStatus.IN_PROGRESS).count();
        if (inProgressCount > 1) throw new IllegalArgumentException("最多只能有一个 IN_PROGRESS 状态的待办项");
        for (int i = 0; i < items.size(); i++) {
            TodoItem item = items.get(i);
            if (item.id() == null || item.id().isBlank()) throw new IllegalArgumentException("第 " + i + " 项 id 不能为空");
            if (item.content() == null || item.content().isBlank()) throw new IllegalArgumentException("第 " + i + " 项 content 不能为空");
            if (item.activeForm() == null || item.activeForm().isBlank()) throw new IllegalArgumentException("第 " + i + " 项 activeForm 不能为空");
        }
        agentTodos.put(agentName, List.copyOf(items));
        log.debug("📝 Todo 更新: agent={}, count={}", agentName, items.size());
        return render(agentName);
    }

    public List<TodoItem> getTodos(String agentName) {
        return agentTodos.getOrDefault(agentName, List.of());
    }

    public String render(String agentName) {
        List<TodoItem> items = getTodos(agentName);
        if (items.isEmpty()) return "No todos.";
        StringBuilder sb = new StringBuilder();
        for (TodoItem item : items) {
            String mark = switch (item.status()) { case COMPLETED -> "[x]"; case IN_PROGRESS -> "[>]"; case PENDING -> "[ ]"; };
            String suffix = item.status() == TodoStatus.IN_PROGRESS ? " <- " + item.activeForm() : "";
            sb.append(mark).append(" ").append(item.content()).append(suffix).append("\n");
        }
        long completed = items.stream().filter(i -> i.status() == TodoStatus.COMPLETED).count();
        sb.append("\n(").append(completed).append("/").append(items.size()).append(" completed)");
        return sb.toString();
    }

    public boolean hasOpenTodos(String agentName) {
        List<TodoItem> items = getTodos(agentName);
        return items.stream().anyMatch(i -> i.status() != TodoStatus.COMPLETED);
    }

    public void clear(String agentName) {
        agentTodos.remove(agentName);
        log.debug("🗑️ Todo 清空: agent={}", agentName);
    }

    public Map<String, List<TodoItem>> getAllTodos() {
        return Map.copyOf(agentTodos);
    }
}
