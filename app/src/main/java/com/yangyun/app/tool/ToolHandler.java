package com.yangyun.app.tool;

public interface ToolHandler {
    // 与ToolMeta.funcName一一对应
    String getFuncName();
    // 执行，入参为LLM返回的JSON字符串
    String execute(String argsJson);
}