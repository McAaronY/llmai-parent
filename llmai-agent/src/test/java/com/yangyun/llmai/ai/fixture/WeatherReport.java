package com.yangyun.llmai.ai.fixture;

/**
 * 测试夹具：POJO 返回值示例（验证工具返回值支持 POJO 自动序列化）
 */
public record WeatherReport(String city, String weather, double temperatureCelsius) {}
