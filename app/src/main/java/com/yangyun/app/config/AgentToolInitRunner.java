package com.yangyun.app.config;

import com.yangyun.app.tool.AgentToolBindManager;
import com.yangyun.app.tool.ToolMeta;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class AgentToolInitRunner implements CommandLineRunner {

    private final AgentToolBindManager bindManager;

    public AgentToolInitRunner(AgentToolBindManager bindManager) {
        this.bindManager = bindManager;
    }

    @Override
    public void run(String @NonNull ... args) throws Exception {
        // 1. 全局注册所有可用工具
        bindManager.registerTool(new ToolMeta(
                "queryWeather",
                "根据城市名称查询当日天气",
                Map.of(
                        "type", "object",
                        "properties", Map.of("city",
                                Map.of("type", "string",
                                        "description", "城市中文名(包含城市的全名,例如北京市)")),
                        "required", List.of("city")
                )
        ));

        bindManager.registerTool(new ToolMeta(
                "queryOrder",
                "根据订单号查询订单状态",
                Map.of(
                        "type", "object",
                        "properties", Map.of("orderNo", Map.of("type", "string", "description", "订单号")),
                        "required", List.of("orderNo")
                )
        ));

        bindManager.registerTool(new ToolMeta(
                "queryLogistics",
                "根据订单号查询物流信息",
                Map.of(
                        "type", "object",
                        "properties", Map.of("orderNo", Map.of("type", "string", "description", "订单号")),
                        "required", List.of("orderNo")
                )
        ));

        // 2. 绑定 Agent → 工具集
        bindManager.bindAgentTools("chatAgentAgent", Set.of("queryWeather", "queryOrder"));
        bindManager.bindAgentTools("weatherAgentAgent", Set.of("queryWeather"));
        bindManager.bindAgentTools("orderAgentAgent", Set.of("queryOrder", "queryLogistics"));
    }
}
