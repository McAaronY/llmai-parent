package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

/**
 * WeatherTools 回归测试：城市未匹配到地理信息时不再抛 NPE（历史 bug 修复验证）
 */
class WeatherToolsTest {

    @Test
    @DisplayName("地理编码返回 null 时返回友好提示而不是 NPE")
    void noNpeWhenGeocodingMisses() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("火星市")))
                    .thenReturn(null);

            WeatherTools weatherTools = new WeatherTools(new ObjectMapper());
            String result = weatherTools.queryWeather("火星市");

            assertThat(result).contains("没有找到城市").contains("火星市");
        }
    }

    @Test
    @DisplayName("地理编码命中时用经纬度继续查天气")
    void queriesWeatherWhenGeocodingHits() {
        ObjectMapper om = new ObjectMapper();
        // getLotAndAtr 返回的是 open-meteo 地理编码的 results 数组（唯一命中才能直接取经纬度）
        JsonNode results = om.createArrayNode()
                .add(om.createObjectNode().put("latitude", 39.9).put("longitude", 116.4));
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("北京市")))
                    .thenReturn(results);
            tools.when(() -> Tools.getWeatherApi(any(), eq("39.9"), eq("116.4")))
                    .thenReturn("{\"current\":{\"temperature_2m\":25}}");

            WeatherTools weatherTools = new WeatherTools(new ObjectMapper());
            String result = weatherTools.queryWeather("北京市");

            assertThat(result).isEqualTo("{\"current\":{\"temperature_2m\":25}}");
        }
    }
}
