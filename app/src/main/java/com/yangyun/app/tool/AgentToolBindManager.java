package com.yangyun.app.tool;

import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class AgentToolBindManager {

    // key: Agent Bean名称（如 chatAgentAgent）
    private final Map<String, Set<String>> agentBindFuncMap = new ConcurrentHashMap<>();
    // 全局所有可用工具池
    private final Map<String, ToolMeta> globalToolPool = new ConcurrentHashMap<>();

    // 给Agent绑定一批工具
    public void bindAgentTools(String agentKey, Set<String> funcNameSet) {
        agentBindFuncMap.put(agentKey, new HashSet<>(funcNameSet));
    }

    // 解绑单个工具
    public void unbindTool(String agentKey, String funcName) {
        agentBindFuncMap.getOrDefault(agentKey, Set.of()).remove(funcName);
    }

    // 全局注册新工具（动态新增）
    public void registerTool(ToolMeta meta) {
        globalToolPool.put(meta.funcName(), meta);
    }

    // 获取某个Agent绑定的全部工具元数据
    public List<ToolMeta> getAgentBindTools(String agentKey) {
        Set<String> bindFuncs = agentBindFuncMap.getOrDefault(agentKey, Set.of());
        return bindFuncs.stream()
                .map(globalToolPool::get)
                .filter(Objects::nonNull)
                .toList();
    }

    // 转换成LLM可识别的Tool DTO
    public List<Tool> convertToLlmTools(List<ToolMeta> metaList) {
        return metaList.stream()
                .map(m -> new Tool("function", new ToolFunction(m.funcName(), m.description(), m.parametersSchema())))
                .toList();
    }
}