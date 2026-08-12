package com.yangyun.app.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Random;

@Component
public class LogisticsTool implements ToolHandler {

    private final ObjectMapper objectMapper;
    private static final Random RANDOM = new Random();

    public LogisticsTool(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String getFuncName() {
        return "queryLogistics";
    }

    @Override
    public String execute(String argsJson) {
        try {
            Map<String, String> params = objectMapper.readValue(argsJson, new TypeReference<Map<String, String>>() {});
            String orderNo = params.getOrDefault("orderNo", "UNKNOWN");
            String[] carriers = {"顺丰", "圆通", "中通", "韵达", "京东"};
            String[] locations = {"广州转运中心", "上海转运中心", "北京转运中心", "成都转运中心"};
            String carrier = carriers[RANDOM.nextInt(carriers.length)];
            String location = locations[RANDOM.nextInt(locations.length)];
            return String.format("{\"orderNo\":\"%s\",\"carrier\":\"%s\",\"currentLocation\":\"%s\",\"estimatedDelivery\":\"2026-08-15\"}",
                    orderNo, carrier, location);
        } catch (Exception e) {
            return "物流查询失败: " + e.getMessage();
        }
    }
}
