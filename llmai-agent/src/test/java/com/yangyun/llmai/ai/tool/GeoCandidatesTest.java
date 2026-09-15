package com.yangyun.llmai.ai.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * {@link GeoCandidates} 单元测试：模糊地理编码结果 → 「能自动锁定」还是「该问用户」的判定。
 */
class GeoCandidatesTest {

    private final ObjectMapper om = new ObjectMapper();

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

    private JsonNode array(ObjectNode... nodes) {
        ArrayNode arr = om.createArrayNode();
        for (ObjectNode n : nodes) {
            arr.add(n);
        }
        return arr;
    }

    @Test
    @DisplayName("排序：地级市排在乡镇/村庄前面，同级看人口")
    void ranksByAdminLevelThenPopulation() {
        JsonNode results = array(
                city(3, "珠海村", "广东", "珠海市", "PPL", 0),
                city(1, "珠海市", "广东", "珠海市", "PPLA2", 2_200_000),
                city(4, "南屏", "广东", "珠海市", "PPLA4", 50_000),
                city(2, "珠海镇", "山东", "青岛市", "PPLA3", 300_000));

        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results);

        assertThat(ranked).extracting(GeoCandidates.Candidate::name)
                .containsExactly("珠海市", "珠海镇", "南屏", "珠海村");
    }

    @Test
    @DisplayName("同名同省只留一条，避免清单里出现重复选项")
    void dedupesSameNameSameRegion() {
        JsonNode results = array(
                city(1, "珠海市", "广东", "珠海市", "PPLA2", 2_200_000),
                city(2, "珠海市", "广东", "珠海市", "PPLA2", 10));

        assertThat(GeoCandidates.ranked(results)).hasSize(1);
    }

    @Test
    @DisplayName("缺经纬度的脏数据直接丢掉，不会走到后面的天气查询")
    void skipsRowsWithoutCoordinates() {
        ObjectNode broken = om.createObjectNode();
        broken.put("id", 9);
        broken.put("name", "没有坐标的地方");
        broken.put("feature_code", "PPLA2");

        assertThat(GeoCandidates.ranked(array(broken, city(1, "北京市", "北京", "北京市", "PPLA", 21_000_000))))
                .extracting(c -> c.name())
                .containsExactly("北京市");
    }

    @Test
    @DisplayName("只有 1 个显著候选 → 自动锁定，不追问用户")
    void autoPicksSingleSignificantCandidate() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "珠海市", "广东", "珠海市", "PPLA2", 2_200_000),
                city(2, "珠海", "山东", "青岛市", "PPL", 0),
                city(3, "竹海村", "江苏", "无锡市", "PPL", 0)));

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.needUserChoice()).isFalse();
        assertThat(outcome.picked().name()).isEqualTo("珠海市");
        assertThat(outcome.picked().region()).isEqualTo("广东 珠海市");
    }

    @Test
    @DisplayName("两个都是县级以上 → 需要用户选择，并给出可回传的编号")
    void asksWhenTwoSignificantCandidates() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "吉林市", "吉林", "吉林市", "PPLA2", 3_950_000),
                city(2, "吉林市", "广东", "汕尾市", "PPLA3", 120_000)));

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.needUserChoice()).isTrue();
        assertThat(outcome.choices()).hasSize(2);

        String text = GeoCandidates.askUserText("jilin", outcome.choices(), outcome.note());
        assertThat(text)
                .startsWith(GeoCandidates.NEED_CHOICE_FLAG)
                .contains("1. 吉林市（吉林 吉林市｜地级市｜人口3950000）")
                .contains("2. 吉林市（广东 汕尾市｜县城｜人口120000）")
                .contains("seq=编号");
    }

    @Test
    @DisplayName("显著候选超过 5 条时只列前 5 条")
    void capsChoiceList() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "A市", "省一", "A市", "PPLA2", 1_000_000),
                city(2, "A市", "省二", "A市", "PPLA2", 900_000),
                city(3, "A市", "省三", "A市", "PPLA2", 800_000),
                city(4, "A市", "省四", "A市", "PPLA2", 700_000),
                city(5, "A市", "省五", "A市", "PPLA2", 600_000),
                city(6, "A市", "省六", "A市", "PPLA2", 500_000)));

        assertThat(GeoCandidates.significantOf(ranked)).hasSize(GeoCandidates.MAX_CHOICES);
        assertThat(GeoCandidates.decide(ranked, null, null).choices()).hasSize(GeoCandidates.MAX_CHOICES);
    }

    @Test
    @DisplayName("seq 按清单编号命中对应候选，越界时回清单+说明")
    void seqSelectsFromChoiceList() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "吉林市", "吉林", "吉林市", "PPLA2", 3_950_000),
                city(2, "吉林市", "广东", "汕尾市", "PPLA3", 120_000)));

        assertThat(GeoCandidates.decide(ranked, 1, null).picked().region()).isEqualTo("吉林 吉林市");
        assertThat(GeoCandidates.decide(ranked, 2, null).picked().region()).isEqualTo("广东 汕尾市");

        GeoCandidates.Outcome outOfRange = GeoCandidates.decide(ranked, 3, null);
        assertThat(outOfRange.needUserChoice()).isTrue();
        assertThat(outOfRange.note()).contains("seq=3 超出范围（有效编号 1~2）");
    }

    @Test
    @DisplayName("admin1 能按省份收窄；收窄后仍多个就继续问，匹配不上就说明原因")
    void admin1NarrowsCandidates() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "吉林市", "吉林", "吉林市", "PPLA2", 3_950_000),
                city(2, "吉林市", "广东", "汕尾市", "PPLA3", 120_000)));

        assertThat(GeoCandidates.decide(ranked, null, "广东省").picked().id()).isEqualTo(2);
        assertThat(GeoCandidates.decide(ranked, null, "汕尾").picked().id()).isEqualTo(2);
        assertThat(GeoCandidates.decide(ranked, null, "广东汕尾市").picked().id()).isEqualTo(2);
        assertThat(GeoCandidates.decide(ranked, null, "黑龙江").needUserChoice()).isTrue();
        assertThat(GeoCandidates.decide(ranked, null, "黑龙江").note()).contains("没有匹配到任何候选");
    }

    @Test
    @DisplayName("全是村级小地名时取最相关一条，至少不把用户卡在选择上")
    void fallsBackToTopRankedListWhenNothingSignificant() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "朱海村", "江苏", "宿迁市", "PPL", 0),
                city(2, "竹海", "四川", "宜宾市", "PPL", 0)));

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, null, null);

        assertThat(outcome.needUserChoice()).isFalse();
        assertThat(outcome.picked().id()).isEqualTo(1);
        assertThat(outcome.note()).contains("已按最相关的一条查询");
    }

    @Test
    @DisplayName("省份名带不带「省/市/自治区」后缀都能匹配")
    void normalizesAdministrativeSuffixes() {
        assertThat(GeoCandidates.normalizeRegion("广东省")).isEqualTo(GeoCandidates.normalizeRegion("广东"));
        assertThat(GeoCandidates.normalizeRegion("吉林市")).isEqualTo(GeoCandidates.normalizeRegion("吉林"));
        assertThat(GeoCandidates.normalizeRegion("内蒙古自治区")).isEqualTo("内蒙古");
        assertThat(GeoCandidates.normalizeRegion("")).isEmpty();
        assertThat(GeoCandidates.normalizeRegion(null)).isEmpty();
    }

    @Test
    @DisplayName("结果文本里没有原始字段名，不会把 2000 多字 JSON 再塞回上下文")
    void choiceTextIsCompact() {
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(array(
                city(1, "吉林市", "吉林", "吉林市", "PPLA2", 3_950_000),
                city(2, "吉林市", "广东", "汕尾市", "PPLA3", 120_000)));

        String text = GeoCandidates.askUserText("jilin", GeoCandidates.significantOf(ranked), null);

        assertThat(text).hasSizeLessThan(600)
                .doesNotContain("latitude")
                .doesNotContain("feature_code")
                .doesNotContain("\"name\"");
    }
}
