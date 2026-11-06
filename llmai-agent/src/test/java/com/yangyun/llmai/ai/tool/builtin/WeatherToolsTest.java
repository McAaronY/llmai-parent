package com.yangyun.llmai.ai.tool.builtin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.annotation.AgentTool;

/**
 * WeatherTools 回归测试。
 *
 * <p>覆盖三次线上事故（详见 docs/troubleshooting/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md）：</p>
 * <ul>
 *   <li>21:58「珠海」：工具只回一句「以下多个城市…哪一个是你需要的呢？」，而唯一入参是拼音，
 *       大模型没有任何能改变结果的参数，同参数重发 6 次；</li>
 *   <li>23:06「信宜」：加了 seq 之后，清单里第 1 条是「信宜（广东）」，但 {@code seq=1} 按另一套
 *       顺序解析成了「新安（江苏）」—— 编号语义不统一会静默查错城；</li>
 *   <li>23:20「信宜」：中文接口把「中山/钟山」这类近名地方混进来，靠 {@code language=en} 的拉丁名
 *       分不出来（新安的英文名也是 Xinyi），必须拿<b>用户原文的中文写法</b>比对才能一次锁定。</li>
 * </ul>
 */
class WeatherToolsTest {

    private final ObjectMapper om = new ObjectMapper();

    /** 线上抓到的真实地理编码返回（zhuhai，10 条，只有珠海市是地级市） */
    private static final String ZHUHAI_RESULTS = """
            [
              {"id":1790437,"name":"珠海市","latitude":22.27694,"longitude":113.56778,
               "feature_code":"PPLA2","country_code":"CN","population":2207090,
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

    /** xinyi 的真实返回（截自 23:07 日志）：写法不同、人口更大的「新安」排在第一位 */
    private static final String XINYI_RESULTS = """
            [
              {"id":1789262,"name":"新安","latitude":34.38424,"longitude":118.34617,
               "feature_code":"PPLA3","population":300511,"admin1":"江苏","admin2":"徐州市","admin3":"新沂市"},
              {"id":1812057,"name":"信宜","latitude":22.37303,"longitude":110.94746,
               "feature_code":"PPL","population":98259,"admin1":"广东","admin2":"茂名市"},
              {"id":1914472,"name":"新义","latitude":23.86,"longitude":112.65,
               "feature_code":"PPL","admin1":"广东","admin2":"清远市"}
            ]
            """;

    /** 两个写法一致、人口相当的同名城市（真歧义，必须问用户） */
    private static final String TWO_CITIES_RESULTS = """
            [
              {"id":100,"name":"吉林市","latitude":43.84,"longitude":126.55,
               "feature_code":"PPLA2","population":3950000,"admin1":"吉林","admin2":"吉林市"},
              {"id":200,"name":"吉林市","latitude":23.5,"longitude":116.6,
               "feature_code":"PPLA2","population":3600000,"admin1":"广东","admin2":"汕尾市"}
            ]
            """;

    private JsonNode results(String json) {
        try {
            return om.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("测试数据不是合法 JSON", e);
        }
    }

    @Test
    @DisplayName("地理编码返回 null 时返回友好提示而不是 NPE")
    void noNpeWhenGeocodingMisses() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("火星市"))).thenReturn(null);

            String result = new WeatherTools(om).queryWeather("火星市", "火星市", null, null);

            assertThat(result).contains("没有找到城市").contains("火星市");
        }
    }

    @Test
    @DisplayName("唯一命中时直接用经纬度查天气，并回带【查询地点】说明")
    void queriesWeatherWhenGeocodingHits() {
        JsonNode only = results("""
                [{"id":1,"name":"北京市","latitude":39.9,"longitude":116.4,
                  "feature_code":"PPLA","population":21000000,"admin1":"北京","admin2":"北京市"}]
                """);
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("beijing"))).thenReturn(only);
            tools.when(() -> Tools.getWeatherApi(any(), eq("39.9"), eq("116.4")))
                    .thenReturn("{\"current\":{\"temperature_2m\":25}}");

            String result = new WeatherTools(om).queryWeather("beijing", "北京", null, null);

            assertThat(result)
                    .startsWith("【查询地点】北京 北京市（省会｜人口21000000）")
                    .contains("【回答要求】回答开头必须写明完整地点「北京 北京市」")
                    .endsWith("{\"current\":{\"temperature_2m\":25}}");
        }
    }

    @Test
    @DisplayName("珠海：10 条模糊候选里只有珠海市写法一致且是地级市 → 一次锁定，不追问")
    void autoPicksDominantZhuhaiCity() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("zhuhai"))).thenReturn(results(ZHUHAI_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), eq("22.27694"), eq("113.56778")))
                    .thenReturn("{\"current\":{\"temperature_2m\":30}}");

            String result = new WeatherTools(om).queryWeather("zhuhai", "珠海", null, null);

            assertThat(result)
                    .startsWith("【查询地点】广东 珠海市（地级市｜人口2207090）")
                    .contains("【回答要求】回答开头必须写明完整地点「广东 珠海市」，不能只复述用户输入的「珠海」")
                    .contains("temperature_2m");
            assertThat(result).doesNotContain("哪一个是你需要的呢").doesNotContain(GeoCandidates.NEED_CHOICE_FLAG);
        }
    }

    @Test
    @DisplayName("信宜回归：拿用户原文的中文写法比对，锁定广东信宜而不是人口更大的江苏新安")
    void pinsXinyiByChineseSpellingInsteadOfWrongXinan() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("xinyi"))).thenReturn(results(XINYI_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), eq("22.37303"), eq("110.94746")))
                    .thenReturn("{\"current\":{\"temperature_2m\":29}}");

            String result = new WeatherTools(om).queryWeather("xinyi", "信宜", null, null);

            assertThat(result)
                    .startsWith("【查询地点】广东 茂名市 信宜（居民点｜人口98259）")
                    .contains("【回答要求】回答开头必须写明完整地点「广东 茂名市 信宜」")
                    .contains("不能只复述用户输入的「信宜」")
                    .endsWith("{\"current\":{\"temperature_2m\":29}}");
            // 绝对不能拿江苏新安的坐标去查
            tools.verify(() -> Tools.getWeatherApi(any(), eq("34.38424"), eq("118.34617")), never());
        }
    }

    @Test
    @DisplayName("漏传 cityCn 且只能硬猜时，先要一次中文写法（同时给出候选与 seq，不补也能问用户）")
    void missingCityCnAsksForParamOnce() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("xinyi"))).thenReturn(results(XINYI_RESULTS));

            String result = new WeatherTools(om).queryWeather("xinyi", null, null, null);

            assertThat(result)
                    .startsWith(GeoCandidates.ASK_PARAM_FLAG + "city=xinyi 没带 cityCn")
                    .contains("信宜")
                    .contains("（seq=1）")
                    .contains("cityCn=\"用户写的地名\"")
                    .contains("B) 用户只给了拼音/英文");
            // 没有真的去查天气，也没让用户白等
            tools.verify(() -> Tools.getWeatherApi(any(), any(), any()), never());
        }
    }

    @Test
    @DisplayName("用户已选过编号（带 seq）时不再要 cityCn，直接查天气")
    void seqFromUserSkipsParamPrompt() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("xinyi"))).thenReturn(results(XINYI_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), eq("34.38424"), eq("118.34617")))
                    .thenReturn("{\"current\":{\"temperature_2m\":21}}");

            String result = new WeatherTools(om).queryWeather("xinyi", null, 1, null);

            assertThat(result)
                    .startsWith("【查询地点】江苏 徐州市 新安（县城｜人口300511）")
                    // 用户在清单里明确选了编号，就不再要求补 cityCn
                    .doesNotContain("【请补全参数】")
                    .endsWith("{\"current\":{\"temperature_2m\":21}}");
        }
    }

    @Test
    @DisplayName("多个写法相同、量级相当的地点 → 返回带 seq 的编号清单（不再把原始 JSON 丢回上下文）")
    void asksUserWhenTwoSameSpelledCitiesMatch() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin"))).thenReturn(results(TWO_CITIES_RESULTS));

            String result = new WeatherTools(om).queryWeather("jilin", "吉林市", null, null);

            assertThat(result)
                    .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                    .contains("1. 吉林市（吉林 吉林市｜地级市｜人口3950000）（seq=1）")
                    .contains("2. 吉林市（广东 汕尾市｜地级市｜人口3600000）（seq=2）")
                    .contains("seq=用户选的那一行括号里的 seq")
                    .doesNotContain("feature_code")
                    .doesNotContain("longitude");
            tools.verify(() -> Tools.getWeatherApi(any(), any(), any()), never());
        }
    }

    @Test
    @DisplayName("用户回复编号后（seq）一次拿到天气")
    void resolvesBySeqAfterUserChooses() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin"))).thenReturn(results(TWO_CITIES_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), eq("43.84"), eq("126.55")))
                    .thenReturn("{\"current\":{\"temperature_2m\":28}}");

            String result = new WeatherTools(om).queryWeather("jilin", "吉林市", 1, null);

            assertThat(result)
                    .startsWith("【查询地点】吉林 吉林市（地级市｜人口3950000）")
                    .endsWith("{\"current\":{\"temperature_2m\":28}}");
        }
    }

    @Test
    @DisplayName("用候选里的省份原文（admin1）也能锁定，带「省」后缀一样生效")
    void resolvesByAdmin1() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin"))).thenReturn(results(TWO_CITIES_RESULTS));
            tools.when(() -> Tools.getWeatherApi(any(), any(), any())).thenReturn("{\"current\":{}}");

            String result = new WeatherTools(om).queryWeather("jilin", "吉林市", null, "广东省");

            assertThat(result).startsWith("【查询地点】广东 汕尾市 吉林市");
        }
    }

    @Test
    @DisplayName("编号超出范围时重新列清单并说明有效编号")
    void seqOutOfRangeReturnsListAgain() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin"))).thenReturn(results(TWO_CITIES_RESULTS));

            String result = new WeatherTools(om).queryWeather("jilin", "吉林市", 9, null);

            assertThat(result)
                    .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                    .contains("seq=9 超出范围（有效编号 1~2）");
        }
    }

    @Test
    @DisplayName("admin1 写成拼音匹配不上时忽略它、继续让用户选，并说明原因")
    void admin1NotInChineseIsIgnoredWithNote() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            tools.when(() -> Tools.getLotAndAtr(any(), any(), eq("jilin"))).thenReturn(results(TWO_CITIES_RESULTS));

            String result = new WeatherTools(om).queryWeather("jilin", "吉林市", null, "jilin");

            assertThat(result)
                    .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                    .contains("admin1=jilin 没有匹配到候选，已忽略它");
        }
    }

    @Test
    @DisplayName("city 为空时不发起任何外部请求")
    void blankCityIsRejected() {
        try (MockedStatic<Tools> tools = Mockito.mockStatic(Tools.class)) {
            String result = new WeatherTools(om).queryWeather("  ", "珠海", null, null);

            assertThat(result).contains("city 不能为空");
            tools.verifyNoInteractions();
        }
    }

    @Test
    @DisplayName("工具契约：cityCn/seq/admin1 都在 schema 里，歧义动作写给模型")
    void toolContractIsConsistent() {
        AgentTool annotation;
        try {
            annotation = WeatherTools.class
                    .getMethod("queryWeather", String.class, String.class, Integer.class, String.class)
                    .getAnnotation(AgentTool.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("queryWeather 四参重载必须存在（大模型 functionCall 入口）", e);
        }

        assertThat(annotation).isNotNull();
        assertThat(annotation.description())
                .contains("cityCn 必须照抄用户原文里的中文地名")
                .contains("【需要用户选择】")
                .contains("禁止用相同参数重复调用");
        assertThat(annotation.schema())
                .contains("\"cityCn\"")
                .contains("\"seq\"")
                .contains("\"admin1\"")
                .contains("\"required\": [\"city\", \"cityCn\"]")
                // 不能再同时出现「中文名」和「拼音」两套口径
                .doesNotContain("城市中文名");
        assertThat(annotation.agents()).contains("chatAgent");
    }
}
