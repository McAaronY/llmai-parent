package com.yangyun.app.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Random;

@Component
public class OrderTool implements ToolHandler {

    private final ObjectMapper objectMapper;
    private static final Random RANDOM = new Random();

    public OrderTool(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String getFuncName() {
        return "queryOrder";
    }

    @Override
    public String execute(String argsJson) {
        try {
            Map<String, String> params = objectMapper.readValue(argsJson, new TypeReference<Map<String, String>>() {});
            String orderNo = params.getOrDefault("orderNo", "UNKNOWN");
            String[] statuses = {"已发货", "运输中", "派送中", "已签收", "待付款"};
            String status = statuses[RANDOM.nextInt(statuses.length)];
            return String.format("{\"orderNo\":\"%s\",\"status\":\"%s\",\"amount\":%.2f,\"createTime\":\"2026-08-10\"}",
                    orderNo, status, 100 + RANDOM.nextDouble() * 900);
        } catch (Exception e) {
            return "订单查询失败: " + e.getMessage();
        }
    }
}
