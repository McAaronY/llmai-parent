package com.yangyun.app.tool;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class GlobalToolInvoker {

    private final List<ToolHandler> handlerList;
    private static final Map<String, ToolHandler> HANDLER_MAP = new HashMap<>();

    public GlobalToolInvoker(List<ToolHandler> handlerList) {
        this.handlerList = handlerList;
    }

    @PostConstruct
    public void init() {
        for (ToolHandler h : handlerList) {
            HANDLER_MAP.put(h.getFuncName(), h);
        }
    }

    // OpenAiApiClient直接静态调用
    public static String execute(String funcName, String argsJson) {
        ToolHandler handler = HANDLER_MAP.get(funcName);
        if (handler == null) {
            return "未定义工具：" + funcName;
        }
        try {
            return handler.execute(argsJson);
        } catch (Exception e) {
            return "工具执行异常：" + e.getMessage();
        }
    }
}