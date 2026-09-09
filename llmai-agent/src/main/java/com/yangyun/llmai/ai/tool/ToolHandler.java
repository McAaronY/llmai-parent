package com.yangyun.llmai.ai.tool;

/**
 * 工具执行处理器：入参为大模型返回的参数 JSON 字符串，返回值为 String 或 POJO。
 *
 * <p>注解扫描的工具由 ToolFactory 通过反射生成该处理器；
 * HTTP 动态注册的工具可直接传入 lambda。</p>
 */
@FunctionalInterface
public interface ToolHandler {

    /**
     * @param argsJson 大模型返回的参数 JSON 字符串（可能为空串）
     * @return String 原样返回；POJO 由工厂统一序列化为 JSON
     */
    Object invoke(String argsJson) throws Exception;
}
