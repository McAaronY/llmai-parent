package com.yangyun.app.tool;

import java.util.Map;

/**
 * 动态工具元数据，可存入DB/Redis
 */
public record ToolMeta(
        String funcName,
        String description,
        Map<String, Object> parametersSchema
) {}