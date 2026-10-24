package com.yangyun.llmai.ai.hook;

/**
 * Hook 切入点枚举
 * <p>
 * 定义 Agent 执行生命周期中的各个扩展点。
 */
public enum HookPoint {
    /** LLM 请求发送前：可注入上下文、修改工具列表、修改系统提示词 */
    PRE_LLM_CALL,
    /** LLM 响应收到后：可记录、转换、过滤响应 */
    POST_LLM_CALL,
    /** 工具执行前：可修改参数、拦截执行、记录审计 */
    PRE_TOOL_USE,
    /** 工具执行后：可修改结果、记录审计、指标采集 */
    POST_TOOL_USE,
    /** 发生异常时：可记录、熔断、降级 */
    ON_ERROR,
    /** Agent 开始处理用户请求 */
    ON_AGENT_START,
    /** Agent 结束处理（正常或异常） */
    ON_AGENT_END
}