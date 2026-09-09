package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 函数（工具）工厂：
 * <ul>
 *   <li>收集 {@code @AgentTool} 注解扫描注册的工具 + HTTP 动态新建的工具</li>
 *   <li>按 Agent 过滤可用工具，转换为 OpenAI tools 结构发给大模型</li>
 *   <li>核心执行：大模型返回的参数 JSON 字符串 → 反射映射方法入参 → 调用，
 *       返回值支持 String 与 POJO（POJO 自动序列化为 JSON）</li>
 *   <li>默认异步执行（线程池），标记 sync 的任务同步执行</li>
 * </ul>
 */
@Slf4j
public class ToolFactory {

    /** 工具调用循环单轮内允许的最大并发异步线程数保护 */
    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger();

    private final ObjectMapper objectMapper;
    private final ExecutorService executor;

    /** name -> 定义 */
    private final Map<String, ToolDefinition> toolPool = new ConcurrentHashMap<>();

    public ToolFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.executor = Executors.newFixedThreadPool(
                Math.max(4, Runtime.getRuntime().availableProcessors()),
                r -> {
                    Thread t = new Thread(r, "llmai-tool-" + THREAD_COUNTER.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
    }

    // ==================== 注册 ====================

    /** 注册工具定义（注解扫描 / 动态新建统一入口），同名覆盖并告警 */
    public void register(ToolDefinition definition) {
        ToolDefinition old = toolPool.put(definition.name(), definition);
        if (old != null) {
            log.warn("⚠️ 工具 {} 已存在，执行覆盖注册", definition.name());
        } else {
            log.info("✅ 注册工具: {} (sync={}, executor={})", definition.name(),
                    definition.isSync(), definition.executor());
        }
    }

    /** HTTP/代码动态新建工具的便捷入口（默认后端执行） */
    public void registerDynamic(String name, String description, String schemaJson,
                                List<String> allowedAgents, boolean sync, ToolHandler handler) {
        registerDynamic(name, description, schemaJson, allowedAgents, sync,
                ToolExecutor.BACKEND, handler);
    }

    /** HTTP/代码动态新建工具的完整入口：可指定 executor (BACKEND / FRONTEND) */
    public void registerDynamic(String name, String description, String schemaJson,
                                List<String> allowedAgents, boolean sync,
                                ToolExecutor executor, ToolHandler handler) {
        register(ToolDefinition.builder(name, description)
                .schemaJson(schemaJson)
                .allowedAgents(allowedAgents)
                .sync(sync)
                .executor(executor)
                .handler(handler)
                .build());
    }

    public boolean remove(String name) {
        return toolPool.remove(name) != null;
    }

    public ToolDefinition get(String name) {
        return toolPool.get(name);
    }

    public Collection<ToolDefinition> all() {
        return Collections.unmodifiableCollection(toolPool.values());
    }

    // ==================== 面向大模型 ====================

    /**
     * 获取某 Agent 可用的工具：allowedAgents 为空表示全局工具；
     * 若 agent 声明了 boundTools（非空），则取交集。
     */
    public List<ToolMeta> getToolsForAgent(String agentKey, Set<String> boundTools) {
        return toolPool.values().stream()
                .filter(def -> {
                    List<String> allowed = def.meta().allowedAgents();
                    if (allowed != null && !allowed.isEmpty() && !allowed.contains(agentKey)) {
                        return false;
                    }
                    return boundTools == null || boundTools.isEmpty()
                            || boundTools.contains(def.name());
                })
                .map(ToolDefinition::meta)
                .toList();
    }

    /** 转换为 OpenAI function calling 的 tools 结构 */
    public List<Map<String, Object>> convertToLlmTools(List<ToolMeta> metaList) {
        return metaList.stream()
                .map(meta -> Map.<String, Object>of(
                        "type", "function",
                        "function", Map.of(
                                "name", meta.funcName(),
                                "description", meta.description(),
                                "parameters", meta.parametersSchema())))
                .toList();
    }

    // ==================== 执行 ====================

    /**
     * 同步调用单个工具：argsJson 为大模型返回的参数 JSON 字符串。
     *
     * @return 供大模型继续推理的结果文本（String 原样；POJO 序列化为 JSON）
     */
    public String invoke(String toolName, String argsJson) {
        try {
            Object result = invokeRaw(toolName, argsJson);
            return serializeResult(result);
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            log.error("❌ 工具执行异常: {}", toolName, cause);
            return "工具执行失败: " + cause.getMessage();
        }
    }

    /**
     * 执行原始返回值（不捕获异常、不序列化），供需要拿到 POJO 的场景使用。
     */
    public Object invokeRaw(String toolName, String argsJson) throws Exception {
        ToolDefinition def = toolPool.get(toolName);
        if (def == null) {
            throw new IllegalArgumentException("未找到工具: " + toolName);
        }
        String json = argsJson == null || argsJson.isBlank() ? "{}" : argsJson;
        return def.handler().invoke(json);
    }

    /**
     * 一轮多个工具调用的批量执行：
     * <ul>
     *   <li>同步(sync=true)工具：顺序立即执行</li>
     *   <li>异步工具（默认）：提交线程池并行执行，全部完成后统一返回</li>
     *   <li>executor=FRONTEND 工具：不执行 handler，生成固定占位文本（明确告知 LLM
     *       本轮由前端执行），并把 (id, name, args) 加入 {@code pendingToolCalls} 透出</li>
     * </ul>
     *
     * @param toolCalls         大模型发起的本轮工具调用列表
     * @param pendingCollector  （可选）用于收集"待前端执行"的工具调用；为 null 时不收集
     * @return 按 toolCalls 顺序对应的结果列表（FRONTEND 项为占位文本）
     */
    public List<String> invokeAll(List<ToolCall> toolCalls,
                                  List<com.yangyun.llmai.ai.dto.PendingToolCall> pendingCollector) {
        if (toolCalls == null || toolCalls.isEmpty()) return List.of();

        // 先拆分同步/异步/前端
        Map<Integer, CompletableFuture<String>> asyncFutures = new LinkedHashMap<>();
        Map<Integer, String> results = new HashMap<>();

        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall call = toolCalls.get(i);
            ToolDefinition def = toolPool.get(call.function().name());

            // 未注册的工具：原样回退到 handler 路径上抛错，转成可读错误文本
            if (def == null) {
                log.warn("⚠️ 大模型调用了未注册工具: {}", call.function().name());
                results.put(i, "工具未注册: " + call.function().name());
                continue;
            }

            // FRONTEND：不执行，把占位结果给 LLM，同时把元数据收集出去
            if (def.executor() == ToolExecutor.FRONTEND) {
                String args = call.function().arguments() == null ? "{}" : call.function().arguments();
                log.info("🌐 [前端] 工具 {} 等待前端执行 (id={}, args={})",
                        call.function().name(), call.id(), com.yangyun.llmai.ai.client.LlmHttpClient.abbreviate(args, 200));
                if (pendingCollector != null) {
                    pendingCollector.add(new com.yangyun.llmai.ai.dto.PendingToolCall(
                            call.id(), call.function().name(), args));
                }
                results.put(i, "本工具由前端执行（id=" + call.id()
                        + "），请等待前端回传结果后继续。");
                continue;
            }

            boolean sync = def.isSync();
            if (sync) {
                results.put(i, invoke(call.function().name(), call.function().arguments()));
                log.info("🔧 [同步] 工具 {} 执行完成", call.function().name());
            } else {
                log.info("🔧 [异步] 提交工具 {} 到线程池", call.function().name());
                asyncFutures.put(i, CompletableFuture.supplyAsync(
                        () -> invoke(call.function().name(), call.function().arguments()), executor));
            }
        }

        // 等待所有异步结果
        asyncFutures.forEach((idx, future) -> results.put(idx, future.join()));

        List<String> ordered = new ArrayList<>(toolCalls.size());
        for (int i = 0; i < toolCalls.size(); i++) {
            ordered.add(results.getOrDefault(i, "工具无返回"));
        }
        return ordered;
    }

    /** 向后兼容：无 pending 收集场景（纯后端链路） */
    public List<String> invokeAll(List<ToolCall> toolCalls) {
        return invokeAll(toolCalls, null);
    }

    /** 统一返回值序列化：String 直接用，POJO 转 JSON */
    public String serializeResult(Object result) throws Exception {
        if (result == null) {
            return "执行成功，无返回值";
        }
        if (result instanceof String s) {
            return s;
        }
        return objectMapper.writeValueAsString(result);
    }

    // ==================== 反射支持 ====================

    /**
     * 基于反射构建 handler：将大模型返回的参数 JSON 按参数名反射映射到方法入参。
     * 支持 String / 基本类型包装 / POJO(Map自动转换) / List。
     */
    public ToolHandler reflectionHandler(Object bean, Method method) {
        try {
            method.setAccessible(true);
        } catch (Exception ignored) {
        }
        Parameter[] parameters = method.getParameters();
        return argsJson -> method.invoke(bean, resolveArguments(parameters, argsJson));
    }

    /** 参数 JSON 字符串 → 方法实参数组 */
    private Object[] resolveArguments(Parameter[] parameters, String argsJson) throws Exception {
        if (parameters.length == 0) return new Object[0];

        Map<String, Object> paramMap = argsJson == null || argsJson.isBlank()
                ? Map.of()
                : objectMapper.readValue(argsJson, new TypeReference<Map<String, Object>>() {});

        Object[] args = new Object[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            Parameter param = parameters[i];
            Class<?> targetType = param.getType();
            Object rawValue = paramMap.get(param.getName());

            if (rawValue == null) {
                if (targetType.isPrimitive()) {
                    throw new IllegalArgumentException(
                            "参数 " + param.getName() + " 是基础类型 " + targetType.getSimpleName() + "，不能为null");
                }
                args[i] = null;
                continue;
            }

            if (List.class.isAssignableFrom(targetType) && rawValue instanceof String jsonStr) {
                // 大模型把数组输出成字符串时二次反序列化
                args[i] = objectMapper.readValue(jsonStr, List.class);
            } else if (rawValue instanceof Map<?, ?> map && !Map.class.isAssignableFrom(targetType)) {
                // Map → POJO
                args[i] = objectMapper.convertValue(map, targetType);
            } else if (isPrimitiveWrapperTarget(targetType, rawValue)) {
                args[i] = convertPrimitive(targetType, rawValue);
            } else {
                args[i] = rawValue;
            }
        }
        return args;
    }

    private boolean isPrimitiveWrapperTarget(Class<?> type, Object value) {
        if (!(value instanceof Number || value instanceof Boolean)) return false;
        return type == int.class || type == Integer.class
                || type == long.class || type == Long.class
                || type == double.class || type == Double.class
                || type == float.class || type == Float.class
                || type == boolean.class || type == Boolean.class;
    }

    private Object convertPrimitive(Class<?> type, Object value) {
        if (value instanceof Number n) {
            if (type == int.class || type == Integer.class) return n.intValue();
            if (type == long.class || type == Long.class) return n.longValue();
            if (type == double.class || type == Double.class) return n.doubleValue();
            if (type == float.class || type == Float.class) return n.floatValue();
        }
        if (value instanceof Boolean b && (type == boolean.class || type == Boolean.class)) {
            return b;
        }
        return value;
    }
}
