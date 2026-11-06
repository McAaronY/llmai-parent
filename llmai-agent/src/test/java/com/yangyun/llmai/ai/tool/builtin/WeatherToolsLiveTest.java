package com.yangyun.llmai.ai.tool.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 真连 open-meteo 的验证用例（默认不跑，离线 {@code mvn test} 不受影响）。
 *
 * <p>为什么要有这个：同名度判断完全依赖 open-meteo 返回的中文 {@code name} 与人口字段，
 * 用 Mockito 打桩只能验证「我自己想的规则」，验证不了「线上数据到底长什么样」——
 * 而恰恰是真实数据打脸了第一版方案（{@code language=en} 里「新安」的英文名也是 Xinyi）。
 * 所以留一个手工开关，改动消歧规则时跑一次：</p>
 *
 * <pre>
 * mvn -o -pl llmai-agent test -Dtest=WeatherToolsLiveTest -Dllm.live=true -DfailIfNoTests=false
 * </pre>
 *
 * <p>断言的是产品要求：一次调用就锁定用户说的那座城，不要退回「请回复编号」。</p>
 */
@EnabledIfSystemProperty(named = "llm.live", matches = "true")
class WeatherToolsLiveTest {

    private final WeatherTools weatherTools = new WeatherTools(new ObjectMapper());

    @Test
    @DisplayName("线上数据：信宜一次锁定广东茂名信宜，不是江苏新安")
    void xinyiLocksGuangdongInOneCall() {
        String result = weatherTools.queryWeather("xinyi", "信宜", null, null);

        System.out.println("LiveXinyi >>> " + result.substring(0, Math.min(220, result.length())));
        assertThat(result)
                .startsWith(GeoCandidates.LOCATED_FLAG + "广东 茂名市 信宜")
                .contains("【回答要求】回答开头必须写明完整地点「广东 茂名市 信宜」")
                .doesNotContain(GeoCandidates.NEED_CHOICE_FLAG)
                .contains("\"current\"");
    }

    @Test
    @DisplayName("线上数据：珠海一次锁定广东珠海市")
    void zhuhaiLocksGuangdongInOneCall() {
        String result = weatherTools.queryWeather("zhuhai", "珠海", null, null);

        System.out.println("LiveZhuhai >>> " + result.substring(0, Math.min(220, result.length())));
        assertThat(result)
                .startsWith(GeoCandidates.LOCATED_FLAG + "广东 珠海市")
                .doesNotContain(GeoCandidates.NEED_CHOICE_FLAG);
    }

    @Test
    @DisplayName("线上数据：中山一次锁定广东省中山，不用追问编号")
    void zhongshanLocksGuangdongInOneCall() {
        String result = weatherTools.queryWeather("zhongshan", "中山", null, null);

        System.out.println("LiveZhongshan >>> " + result.substring(0, Math.min(220, result.length())));
        assertThat(result)
                .startsWith(GeoCandidates.LOCATED_FLAG + "广东 中山市")
                .doesNotContain(GeoCandidates.NEED_CHOICE_FLAG);
    }

    @Test
    @DisplayName("线上数据：不传 cityCn 时绝不静默锁定一个城市，而是先去要中文写法")
    void withoutChineseNameNeverSilentlyWrong() {
        String result = weatherTools.queryWeather("xinyi", null, null, null);

        System.out.println("LiveNoCn >>> " + result.substring(0, Math.min(300, result.length())));
        assertThat(result).doesNotStartWith(GeoCandidates.LOCATED_FLAG);
        assertThat(result.startsWith(GeoCandidates.ASK_PARAM_FLAG) || result.startsWith(GeoCandidates.NEED_CHOICE_FLAG))
                .isTrue();
        assertThat(result).contains("信宜").contains("（seq=1）");
    }

    @Test
    @DisplayName("线上数据：珠海即使漏传 cityCn，人口绝对优势也够可信 → 仍然一次锁定")
    void zhuhaiWithoutCityCnStillLocksByPopulation() {
        String result = weatherTools.queryWeather("zhuhai", null, null, null);

        System.out.println("LiveZhuhaiNoCn >>> " + result.substring(0, Math.min(200, result.length())));
        assertThat(result).startsWith(GeoCandidates.LOCATED_FLAG + "广东 珠海市");
    }

    @Test
    @DisplayName("线上数据：天气结果已不含逐小时数组，长度可控")
    void weatherPayloadIsCompact() {
        String result = weatherTools.queryWeather("guangzhou", "广州", null, null);

        System.out.println("LiveGuangzhou 字数=" + result.length());
        assertThat(result).doesNotContain("\"hourly\"").contains("\"daily\"").contains("\"current\"");
        assertThat(result.length()).isLessThan(4000);
    }
}
