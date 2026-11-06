package com.yangyun.llmai.ai.tool.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * {@link GeoCandidates} 单元测试：模糊地理编码结果 → 「能不能自动锁定」与「编号稳不稳定」。
 *
 * <p>数据都取自线上日志：{@code zhuhai}（1 个地级市 + 一堆近名村子）、
 * {@code xinyi}（中文接口把写法完全不同、人口更大的「新安」排在了第一位，
 * 而 {@code language=en} 里它的英文名也写作 Xinyi，靠拉丁名根本分不出来）。</p>
 */
class GeoCandidatesTest {

    private final ObjectMapper om = new ObjectMapper();

    /** xinyi 的真实返回（截自 23:07 日志） */
    private static final String XINYI_RESULTS = """
            [
              {"id":1789262,"name":"新安","latitude":34.38424,"longitude":118.34617,
               "feature_code":"PPLA3","population":300511,"admin1":"江苏","admin2":"徐州市","admin3":"新沂市"},
              {"id":1812057,"name":"信宜","latitude":22.37303,"longitude":110.94746,
               "feature_code":"PPL","population":98259,"admin1":"广东","admin2":"茂名市"},
              {"id":1788520,"name":"信义","latitude":34.56954,"longitude":109.59966,
               "feature_code":"PPLA4","admin1":"陕西","admin2":"渭南市"},
              {"id":1788519,"name":"Xinyi","latitude":37.55194,"longitude":111.2825,
               "feature_code":"PPL","admin1":"山西","admin2":"吕梁市"},
              {"id":1788794,"name":"Xinyi","latitude":35.6475,"longitude":116.67361,
               "feature_code":"PPL","admin1":"山东","admin2":"济宁市"},
              {"id":1914472,"name":"新义","latitude":23.86,"longitude":112.65,
               "feature_code":"PPL","admin1":"广东","admin2":"清远市"},
              {"id":2033801,"name":"Xinyi","latitude":44.04611,"longitude":123.85278,
               "feature_code":"PPL","admin1":"吉林","admin2":"松原市"},
              {"id":7053065,"name":"新义","latitude":31.20287,"longitude":118.34748,
               "feature_code":"PPL","admin1":"安徽","admin2":"芜湖市"},
              {"id":7348829,"name":"Xinyi","latitude":35.28211,"longitude":105.70305,
               "feature_code":"PPL","admin1":"甘肃","admin2":"平凉市"},
              {"id":7512551,"name":"Xinyi","latitude":39.5214,"longitude":112.98738,
               "feature_code":"PPL","admin1":"山西","admin2":"朔州市"}
            ]
            """;

    /** zhuhai 的真实返回（截自 21:58 日志） */
    private static final String ZHUHAI_RESULTS = """
            [
              {"id":1790437,"name":"珠海市","latitude":22.27694,"longitude":113.56778,
               "feature_code":"PPLA2","population":2207090,"admin1":"广东","admin2":"珠海市","admin3":"香洲区"},
              {"id":12495684,"name":"茶山","latitude":29.36937,"longitude":105.88323,
               "feature_code":"PPLA4","population":42383,"admin1":"重庆市","admin2":"重庆市"},
              {"id":6912052,"name":"竹海","latitude":28.49505,"longitude":104.93215,
               "feature_code":"PPL","admin1":"四川","admin2":"宜宾市"},
              {"id":8708290,"name":"珠海","latitude":35.87124,"longitude":119.99638,
               "feature_code":"PPL","admin1":"山东","admin2":"青岛市"},
              {"id":10414693,"name":"朱海村","latitude":33.00962,"longitude":117.29687,
               "feature_code":"PPL","admin1":"安徽","admin2":"蚌埠市"}
            ]
            """;

    private ObjectNode city(long id, String name, String admin1, String admin2,
                            String featureCode, long population) {
        ObjectNode node = om.createObjectNode();
        node.put("id", id);
        node.put("name", name);
        node.put("latitude", 20.0 + id / 1000.0);
        node.put("longitude", 110.0 + id / 1000.0);
        node.put("feature_code", featureCode);
        node.put("admin1", admin1);
        node.put("admin2", admin2);
        if (population > 0) {
            node.put("population", population);
        }
        return node;
    }

    private JsonNode results(String json) {
        try {
            return om.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("测试数据不是合法 JSON", e);
        }
    }

    private JsonNode array(ObjectNode... nodes) {
        ArrayNode arr = om.createArrayNode();
        for (ObjectNode n : nodes) {
            arr.add(n);
        }
        return arr;
    }

    /** 两个写法一致、人口相当的地级市 → 真歧义，必须让用户选 */
    private List<GeoCandidates.Candidate> twoCities() {
        return GeoCandidates.ranked(array(
                city(1, "吉林市", "吉林", "吉林市", "PPLA2", 3_950_000),
                city(2, "吉林市", "广东", "汕尾市", "PPLA2", 3_600_000)), "吉林市");
    }

    // ==================== 同名度（靠用户原文的中文写法，不靠拉丁名） ====================

    @Test
    @DisplayName("cityCn=信宜：写法不同的新安/信义/新义全部剔除，只剩信宜")
    void keepsOnlyCandidatesSpelledLikeUserInput() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(XINYI_RESULTS), "信宜");

        assertThat(ranked).hasSize(1);
        assertThat(ranked.getFirst().name()).isEqualTo("信宜");
        assertThat(ranked.getFirst().nameTier()).isEqualTo(GeoCandidates.TIER_EXACT);
    }

    @Test
    @DisplayName("带不带「市」后缀都算同一个写法（珠海市=珠海、信宜市=信宜）")
    void administrativeSuffixDoesNotBreakMatching() {
        assertThat(GeoCandidates.ranked(results(ZHUHAI_RESULTS), "珠海市").getFirst().name()).isEqualTo("珠海市");
        assertThat(GeoCandidates.ranked(results(XINYI_RESULTS), "信宜市").getFirst().name()).isEqualTo("信宜");
    }

    @Test
    @DisplayName("拉丁名帮不上忙：新安的英文名也是 Xinyi，所以只能信中文写法")
    void latinNamesAreIdenticalSoChineseNameIsTheOnlySignal() {
        List<GeoCandidates.Candidate> noCn = GeoCandidates.ranked(results(XINYI_RESULTS), null);

        assertThat(noCn).isNotEmpty();
        assertThat(noCn).extracting(GeoCandidates.Candidate::name).contains("新安");
        assertThat(noCn.getFirst().name()).isEqualTo("新安");   // 没 cityCn 时按人口排，会顶到第一
        assertThat(noCn.getFirst().nameTier()).isEqualTo(GeoCandidates.TIER_NEUTRAL);
    }

    @Test
    @DisplayName("珠海：剔除茶山/朱海村等写法不同的候选后，珠海市人口绝对优势 → 自动锁定")
    void autoPicksDominantZhuhai() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(ZHUHAI_RESULTS), "珠海");

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.needUserChoice()).isFalse();
        assertThat(outcome.picked().name()).isEqualTo("珠海市");
        assertThat(outcome.picked().region()).isEqualTo("广东 珠海市");
    }

    @Test
    @DisplayName("用户写的地名在候选里根本找不到 → 退回按人口排并列出让用户选")
    void fallsBackWhenUserSpellingMatchesNothing() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(XINYI_RESULTS), "汕头");

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(ranked).extracting(GeoCandidates.Candidate::name).contains("新安");
        assertThat(outcome.choices()).isNotEmpty();
    }

    // ==================== 自动锁定 vs 问用户 ====================

    @Test
    @DisplayName("两个写法一致、人口相当的地级市 → 需要用户选择，并打印可直接回传的 seq")
    void asksWhenTwoComparableCities() {
        GeoCandidates.Outcome outcome = GeoCandidates.decide(twoCities(), null, null);

        assertThat(outcome.needUserChoice()).isTrue();
        assertThat(outcome.choices()).extracting(GeoCandidates.Numbered::seq).containsExactly(1, 2);

        String text = GeoCandidates.askUserText("jilin", outcome.choices(), outcome.note());
        assertThat(text)
                .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                .contains("1. 吉林市（吉林 吉林市｜地级市｜人口3950000）（seq=1）")
                .contains("2. 吉林市（广东 汕尾市｜地级市｜人口3600000）（seq=2）")
                .contains("seq=用户选的那一行括号里的 seq")
                .doesNotContain("latitude")
                .doesNotContain("feature_code");
    }

    @Test
    @DisplayName("人口差 5 倍以上就不算歧义：直接锁定大城市，不烦用户")
    void dominantPopulationSkipsTheQuestion() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "长春市", "吉林", "长春市", "PPLA", 9_000_000),
                city(2, "长春市", "吉林", "四平市", "PPL", 10_000)), "长春");

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.needUserChoice()).isFalse();
        assertThat(outcome.picked().id()).isEqualTo(1);
    }

    @Test
    @DisplayName("没传 cityCn 时不会静默选错城（新安人口更大），而是列出让用户选")
    void neverSilentlyPicksWhenWritingUnknown() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(XINYI_RESULTS), null);

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.needUserChoice()).isTrue();
        assertThat(outcome.choices()).extracting(n -> n.candidate().name()).contains("信宜");
    }

    @Test
    @DisplayName("零人口的小地名互相比级别：级别相近也要用户选")
    void comparesLevelsWhenPopulationUnknown() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "某家村", "江苏", "宿迁市", "PPL", 0),
                city(2, "某家村", "安徽", "蚌埠市", "PPL", 0)), "某家村");

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.needUserChoice()).isTrue();
        assertThat(outcome.choices()).hasSize(2);
    }

    // ==================== 编号稳定性（上一版踩过：清单里的 1 和 seq=1 不是同一个地方） ====================

    /** 三个写法一致的地级市：1=江苏 300 万、2=广东茂名 100 万、3=广东清远 90 万 */
    private List<GeoCandidates.Candidate> threeCities() {
        return GeoCandidates.ranked(array(
                city(1, "信宜", "江苏", "南京市", "PPLA2", 3_000_000),
                city(2, "信宜", "广东", "茂名市", "PPLA2", 1_000_000),
                city(3, "信宜", "广东", "清远市", "PPLA2", 900_000)), "信宜");
    }

    @Test
    @DisplayName("admin1 收窄后打印的编号仍等于候选表下标，回传 seq 落回同一个地方")
    void seqNumberingIsStableAcrossCalls() {
        List<GeoCandidates.Candidate> ranked = threeCities();

        // 第一轮：模型带 admin1=广东，列出来的是第 2、3 条（编号不连续，但那就是 seq 的值）
        GeoCandidates.Outcome narrowed = GeoCandidates.decide(ranked, null, "广东");
        assertThat(narrowed.needUserChoice()).isTrue();
        assertThat(narrowed.choices()).extracting(GeoCandidates.Numbered::seq).containsExactly(2, 3);
        assertThat(narrowed.choices().get(1).candidate().region()).isEqualTo("广东 清远市");

        // 第二轮：用户选第 3 条，模型带 seq=3（不必再重复 admin1）—— 必须落回同一个清远
        assertThat(GeoCandidates.decide(ranked, 3, null).picked().region()).isEqualTo("广东 清远市");
        assertThat(GeoCandidates.decide(ranked, 2, null).picked().region()).isEqualTo("广东 茂名市");
    }

    @Test
    @DisplayName("编号越界时把清单再列一遍并说明有效编号，不静默挑一个")
    void seqOutOfRangeListsChoicesAgain() {
        GeoCandidates.Outcome outcome = GeoCandidates.decide(twoCities(), 9, null);

        assertThat(outcome.needUserChoice()).isTrue();
        assertThat(outcome.note()).contains("seq=9 超出范围（有效编号 1~2）");
        assertThat(outcome.choices()).hasSize(2);
    }

    // ==================== confident：锁定有没有实据 ====================

    @Test
    @DisplayName("没传 cityCn、又只能收窄到一个零人口候选时，picked 带上 confident=false")
    void hardGuessIsMarkedNotConfident() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "某家村", "江苏", "宿迁市", "PPLA2", 500_000),
                city(2, "某家村", "广东", "清远市", "PPL", 0)), null);

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, "广东");

        assertThat(outcome.picked().id()).isEqualTo(2);
        assertThat(outcome.confident()).isFalse();
    }

    @Test
    @DisplayName("用户选过编号、或写法完全一致、或人口有据 → confident=true")
    void confidentMarksAreSet() {
        List<GeoCandidates.Candidate> ranked = threeCities();

        assertThat(GeoCandidates.decide(ranked, 2, null).confident()).isTrue();
        assertThat(GeoCandidates.decide(ranked, null, null).confident()).isFalse();   // 这条是真歧义
        assertThat(GeoCandidates.ranked(results(ZHUHAI_RESULTS), "珠海").getFirst().nameTier())
                .isEqualTo(GeoCandidates.TIER_EXACT);
    }

    @Test
    @DisplayName("补参数提示里带候选与 seq，模型不补参数也能直接问用户")
    void askParamTextKeepsEscapeHatch() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(XINYI_RESULTS), null);

        String text = GeoCandidates.askParamText("xinyi", GeoCandidates.numbered(ranked));

        assertThat(text)
                .startsWith("【请补全参数】")
                .contains("cityCn=\"用户写的地名\"")
                .contains("（seq=1）")
                .contains("B) 用户只给了拼音/英文")
                .hasSizeLessThan(1200);
    }

    // ==================== admin1 与工具方法 ====================

    @Test
    @DisplayName("admin1 能按省/市收窄到唯一候选，带不带后缀、写法多全都能匹配")
    void admin1NarrowsToSingleCandidate() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(XINYI_RESULTS), null);

        assertThat(GeoCandidates.decide(ranked, null, "广东省").picked().name()).isEqualTo("信宜");
        assertThat(GeoCandidates.decide(ranked, null, "茂名").picked().name()).isEqualTo("信宜");
        assertThat(GeoCandidates.decide(ranked, null, "广东 茂名市").picked().name()).isEqualTo("信宜");
    }

    @Test
    @DisplayName("admin1 完全匹配不上时忽略它并说明原因")
    void admin1MissIsExplained() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(XINYI_RESULTS), "信宜");

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, "黑龙江");

        assertThat(outcome.needUserChoice()).isFalse();
        assertThat(outcome.picked().name()).isEqualTo("信宜");
        assertThat(outcome.note()).contains("admin1=黑龙江 没有匹配到候选，已忽略它");
    }

    @Test
    @DisplayName("同名同省只留一条；缺经纬度的脏数据直接丢")
    void dedupesAndSkipsDirtyRows() {
        ObjectNode broken = om.createObjectNode();
        broken.put("id", 99);
        broken.put("name", "珠海市");
        broken.put("feature_code", "PPLA2");

        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                broken,
                city(1, "珠海市", "广东", "珠海市", "PPLA2", 2_200_000),
                city(2, "珠海市", "广东", "珠海市", "PPLA2", 10)), "珠海");

        assertThat(ranked).hasSize(1);
        assertThat(ranked.getFirst().id()).isEqualTo(1);
    }

    @Test
    @DisplayName("候选表最多列 5 条，提示文本控制在 800 字内")
    void capsChoiceList() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "A市", "省一", "A市", "PPLA2", 1_000_000),
                city(2, "A市", "省二", "A市", "PPLA2", 900_000),
                city(3, "A市", "省三", "A市", "PPLA2", 800_000),
                city(4, "A市", "省四", "A市", "PPLA2", 700_000),
                city(5, "A市", "省五", "A市", "PPLA2", 600_000),
                city(6, "A市", "省六", "A市", "PPLA2", 500_000)), "A市");

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.choices()).hasSize(GeoCandidates.MAX_CHOICES);
        assertThat(GeoCandidates.askUserText("a", outcome.choices(), null)).hasSizeLessThan(800);
    }

    @Test
    @DisplayName("锁定文本带【查询地点】前缀和省市级别，方便模型告诉用户按哪儿查的")
    void locatedTextIsHumanReadable() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results(ZHUHAI_RESULTS), "珠海");
        GeoCandidates.Candidate picked = GeoCandidates.decide(ranked, null, null).picked();

        String text = GeoCandidates.locatedText(picked, "珠海", "注：随便一句");

        assertThat(text)
                .startsWith("【查询地点】广东 珠海市（地级市｜人口2207090）\n")
                .contains("【回答要求】回答开头必须写明完整地点「广东 珠海市」，不能只复述用户输入的「珠海」")
                .contains("注：随便一句")
                .endsWith("\n");
    }

    @Test
    @DisplayName("完整地点串：省市都保留、地名与上级重名时不重复")
    void fullLocationDedupesRepeats() {
        assertThat(GeoCandidates.ranked(results(XINYI_RESULTS), "信宜").getFirst().fullLocation())
                .isEqualTo("广东 茂名市 信宜");
        assertThat(GeoCandidates.ranked(results(ZHUHAI_RESULTS), "珠海").getFirst().fullLocation())
                .isEqualTo("广东 珠海市");
        // 省与市即使只差一个「市」字也要都留着：吉林 吉林市 = 吉林省吉林市
        assertThat(twoCities().getFirst().fullLocation()).isEqualTo("吉林 吉林市");
        assertThat(GeoCandidates.ranked(results("""
                [{"id":1,"name":"北京市","latitude":39.9,"longitude":116.4,
                  "feature_code":"PPLA","population":21000000,"admin1":"北京","admin2":"北京市"}]
                """), "北京").getFirst().fullLocation()).isEqualTo("北京 北京市");
        // 归属信息全缺时至少还能显示地名本身
        assertThat(GeoCandidates.ranked(array(city(7, "某地", null, null, "PPL", 0)), null)
                .getFirst().fullLocation()).isEqualTo("某地");
    }

    @Test
    @DisplayName("归一化：大小写、标点、行政后缀都不影响比对")
    void normalizesKeysAndSuffixes() {
        assertThat(GeoCandidates.normalizeKey("Xin'an")).isEqualTo("xinan");
        assertThat(GeoCandidates.normalizeKey("ZHUHAI")).isEqualTo("zhuhai");
        assertThat(GeoCandidates.normalizeRegion("广东省")).isEqualTo(GeoCandidates.normalizeRegion("广东"));
        assertThat(GeoCandidates.normalizeRegion("内蒙古自治区")).isEqualTo("内蒙古");
        assertThat(GeoCandidates.compactRegion("广东 汕尾市")).isEqualTo("广东汕尾");
        assertThat(GeoCandidates.normalizeRegion(null)).isEmpty();
        assertThat(GeoCandidates.nameTier("信宜", "信宜市")).isEqualTo(GeoCandidates.TIER_EXACT);
        assertThat(GeoCandidates.nameTier("新安", "信宜")).isEqualTo(GeoCandidates.TIER_DIFFERENT);
        assertThat(GeoCandidates.nameTier("信宜街道", "信宜")).isEqualTo(GeoCandidates.TIER_NEUTRAL);
        assertThat(GeoCandidates.nameTier("信宜", null)).isEqualTo(GeoCandidates.TIER_NEUTRAL);
    }
}
