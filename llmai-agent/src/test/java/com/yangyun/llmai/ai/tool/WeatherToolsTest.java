package com.yangyun.llmai.ai.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * WeatherTools 回归测试：
 *
 * <p>覆盖 2026-09-15「查珠海天气反复调用 6 次」事故的两类场景 ——
 * 唯一命中要直接出天气；同名歧义要给出「可选择的编号清单 + 用 seq/admin1 复诊」的出口，
 * 而不是把原始 JSON 丢回给大模型让它原地打转。</p>
 */
class WeatherToolsTest {

    private final ObjectMapper om = new ObjectMapper();

    /** 线上抓到的真实地理编码返回（zhuhai，10 条，只有珠海市是地级市） */
    private static final String ZHUHAI_RESULTS = """
            [
              {"id":1790437,"name":"珠海市","latitude":22.27694,"longitude":113.56778,
               "feature_code":"PPLA2","country_code":"CN","timezone":"Asia/Shanghai","population":2207090,
               "country":"中国","admin1":"广东","admin2":"珠海市","admin3":"香洲区"},
              {"id":12495684,"name":"茶山","latitude":29.36937,"longitude":105.88323,
               "feature_code":"PPLA4","country_code":"CN","population":42383,"admin1":"重庆市","admin2":"重庆市"},
              {"id":6912052,"name":"竹海","latitude":28.49505,"longitude":104.93215,
               "feature_code":"PPL","country_code":"CN","admin1":"四川","admin2":"宜宾市"},
              {"id":8383038,"name":"竹海","latitude":31.19305,"longitude":119.72983,
               "feature_code":"PPL","country_code":"CN","admin1":"江苏","admin2":"无锡市"},
              {"id":8708290,"name":"珠海","latitude":35.87124,"longitude":119.99638,
               "feature_code":"PPL","country_code":"CN","admin1":"山东","admin2":"青岛市"},
              {"id":11090027,"name":"朱海","latitude":34.0025,"longitude":118.037,
               "feature_code":"PPL","country_code":"CN","admin1":"江苏","admin2":"宿迁市"},
              {"id":10414693,"name":"朱海村","latitude":33.00962,"longitude":117.29687,
               "feature_code":"PPL","country_code":"CN","admin1":"安徽","admin2":"蚌埠市"},
              {"id":11529510,"name":"朱海村","latitude":34.0033,"longitude":118.03833,
               "feature_code":"PPL","country_code":"CN","admin1":"江苏","admin2":"宿迁市"},
              {"id":11617359,"name":"竹海村","latitude":31.19348,"longitude":119.73291,
               "feature_code":"PPL","country_code":"CN","admin1":"江苏","admin2":"无锡市"},
              {"id":12114957,"name":"朱海村","latitude":35.26532,"longitude":115.28607,
               "feature_code":"PPL","country_code":"CN","admin1":"山东","admin2":"菏泽市"}
            ]
            """;

    /** 两个同级同名候选（模拟「市与县同名」这类真歧义） */
    private static final String TWO_CITIES_RESULTS = """
            [
              {"id":100,"name":"吉林市","latitude":43.84,"longitude":126.55,
               "feature_code":"PPLA2","country_code":"CN","population":3950000,"admin1":"吉林","admin2":"吉林市"},
              {"id":200,"name":"吉林市","latitude":23.5,"longitude":116.6,
               "feature_code":"PPLA2","country_code":"CN","population":120000,"admin1":"广东","admin2":"汕尾市"}
            ]
            """;

    private JsonNode results(String json) throws Exception {
        return om.readTree(json);
    }

    @Test
    @DisplayName("地理编码返回 null 时返回友好提示而不是 NPE")
    void noNpeWhenGeocodingMisses() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("火星市")))
                    .thenReturn(null);

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("火星市");

            assertThat(result).contains("没有找到城市").contains("火星市");
        }
    }

    @Test
    @DisplayName("唯一命中时用经纬度直接查天气")
    void queriesWeatherWhenGeocodingHits() throws Exception {
        JsonNode only = results("""
                [{"id":1,"name":"北京市","latitude":39.9,"longitude":116.4,
                  "feature_code":"PPLA","country_code":"CN","population":21000000,"admin1":"北京","admin2":"北京市"}]
                """);
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("beijing"))).thenReturn(only);
            tools.when(() -> Tools.getWeatherApi(any(), eq("39.9"), eq("116.4")))
                    .thenReturn("{\"current\":{\"temperature_2m\":25}}");

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("beijing");

            assertThat(result)
                    .startsWith("【查询地点】北京市")
                    .endsWith("{\"current\":{\"temperature_2m\":25}}");
        }
    }

    @Test
    @DisplayName("珠海：10 条模糊候选里只有 1 个地级市 → 一次锁定广东珠海，不再反复调用")
    void autoPicksTheOnlySignificantCity() throws Exception {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("zhuhai")))
                    .thenReturn(results(ZHUHAI_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), eq("22.27694"), eq("113.56778")))
                    .thenReturn("{\"current\":{\"temperature_2m\":30}}");

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("zhuhai");

            assertThat(result)
                    .startsWith("【查询地点】珠海市（广东 珠海市｜地级市｜人口2207090）")
                    .contains("另有 9 个同名/近名地点未采用")
                    .contains("temperature_2m");
            assertThat(result).doesNotContain("哪一个是你需要的呢");
        }
    }

    @Test
    @DisplayName("多个同级同名 → 返回编号清单并要求本轮转述给用户（不是把原始 JSON 丢回去）")
    void asksUserWhenTwoSameLevelCitiesMatch() throws Exception {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin")))
                    .thenReturn(results(TWO_CITIES_RESULTS));

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("jilin");

            assertThat(result)
                    .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                    .contains("1. 吉林市（吉林 吉林市｜地级市｜人口3950000）")
                    .contains("2. 吉林市（广东 汕尾市｜地级市｜人口120000）")
                    .contains("queryWeather(city=\"jilin\", seq=编号)")
                    .contains("禁止")
                    .doesNotContain("feature_code")   // 不再吐原始 JSON 噪声
                    .doesNotContain("longitude");
        }
    }

    @Test
    @DisplayName("用户回复编号后（seq）能直接拿到天气")
    void resolvesBySeqAfterUserChooses() throws Exception {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin")))
                    .thenReturn(results(TWO_CITIES_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), eq("43.84"), eq("126.55")))
                    .thenReturn("{\"current\":{\"temperature_2m\":28}}");

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("jilin", 1, null);

            assertThat(result)
                    .startsWith("【查询地点】吉林市（吉林 吉林市")
                    .endsWith("{\"current\":{\"temperature_2m\":28}}");
        }
    }

    @Test
    @DisplayName("用候选里的省份原文（admin1）也能锁定，带「省」后缀一样生效")
    void resolvesByAdmin1() throws Exception {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin")))
                    .thenReturn(results(TWO_CITIES_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), any(), any()))
                    .thenReturn("{\"current\":{}}");

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("jilin", null, "广东省");

            assertThat(result).startsWith("【查询地点】吉林市（广东 汕尾市");
        }
    }

    @Test
    @DisplayName("编号超出范围时重新给清单并说明有效编号")
    void seqOutOfRangeReturnsListAgain() throws Exception {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin")))
                    .thenReturn(results(TWO_CITIES_RESULTS));

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("jilin", 9, null);

            assertThat(result)
                    .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                    .contains("seq=9 超出范围（有效编号 1~2）");
        }
    }

    @Test
    @DisplayName("admin1 写成拼音匹配不上时，提示照抄候选里的中文省份")
    void admin1NotInChineseTellsModelHowToFix() throws Exception {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin")))
                    .thenReturn(results(TWO_CITIES_RESULTS));

            WeatherTools weatherTools = new WeatherTools(om);
            String result = weatherTools.queryWeather("jilin", null, "jilin");

            assertThat(result)
                    .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                    .contains("没有匹配到任何候选");
        }
    }

    @Test
    @DisplayName("city 为空时不发起任何外部请求")
    void blankCityIsRejected() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            WeatherTools weatherTools = new WeatherTools(om);

            assertThat(weatherTools.queryWeather("  ")).contains("city 不能为空");

            tools.verifyNoInteractions();
        }
    }
}
