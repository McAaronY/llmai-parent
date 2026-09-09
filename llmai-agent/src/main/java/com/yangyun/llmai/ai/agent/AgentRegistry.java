package com.yangyun.llmai.ai.agent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 注册中心：
 * <ul>
 *   <li>启动时从配置（llm.agents.*）引导注册</li>
 *   <li>支持运行时通过 HTTP 动态新建 / 注销 Agent</li>
 *   <li>为意图识别提供全部 Agent 的能力清单</li>
 * </ul>
 */
@Component
@Slf4j
public class AgentRegistry {

    private final Map<String, Agent> agents = new ConcurrentHashMap<>();

    /** 注册 Agent，重名抛异常 */
    public void register(Agent agent) {
        if (agents.putIfAbsent(agent.getName(), agent) != null) {
            throw new IllegalStateException("Agent 已存在: " + agent.getName());
        }
        log.info("✅ 注册 Agent: {}", agent);
    }

    /** 注册或覆盖（HTTP 重建场景） */
    public Agent registerOrReplace(Agent agent) {
        Agent old = agents.put(agent.getName(), agent);
        if (old != null) {
            log.warn("⚠️ Agent {} 已存在，执行覆盖注册", agent.getName());
        } else {
            log.info("✅ 注册 Agent: {}", agent);
        }
        return agent;
    }

    public Optional<Agent> get(String name) {
        return Optional.ofNullable(agents.get(name));
    }

    public Agent require(String name) {
        Agent agent = agents.get(name);
        if (agent == null) {
            throw new IllegalArgumentException("未找到 Agent: " + name + ", 可用: " + agents.keySet());
        }
        return agent;
    }

    public boolean remove(String name) {
        return agents.remove(name) != null;
    }

    public Collection<Agent> list() {
        return List.copyOf(agents.values());
    }

    public boolean isEmpty() {
        return agents.isEmpty();
    }

    /** 供意图识别大模型使用的能力清单："- name: description" */
    public String describeAll() {
        StringBuilder sb = new StringBuilder();
        agents.values().forEach(a -> {
            sb.append("- ").append(a.getName())
              .append(": ").append(a.getDescription().isBlank() ? "(未提供描述)" : a.getDescription());
            // ===== 拼接 RAG 元数据：告诉意图识别 LLM 该 Agent 关联了哪些知识库 =====
            Map<String, Object> rag = a.getRagMetadata();
            if (rag != null && !rag.isEmpty()) {
                Object kbs = rag.get("knowledge-bases");
                Object desc = rag.get("description");
                if (kbs != null || desc != null) {
                    sb.append(" [RAG:");
                    if (kbs != null) sb.append("知识库=").append(kbs);
                    if (desc != null) sb.append("说明=").append(desc);
                    sb.append(']');
                }
            }
            sb.append('\n');
        });
        return sb.toString();
    }
}
