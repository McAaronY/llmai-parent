package com.yangyun.llmai.erp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.erp.dto.MaterialRequirementDtos.Requirement;
import com.yangyun.llmai.erp.service.BomTreeExpander.Node;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * BOM 展开算法测试。
 *
 * <p>测的是纯计算，不涉及数据库——所以能真正验证「循环引用、层级过深、同料累加」这三个易错点。 此前把算法和查库混在一起时只能靠 mock 查询，结果 mock 本身出错而真实逻辑没被验证到。
 */
@DisplayName("BOM 展开算法")
class BomTreeExpanderTest {

  private ErpItemEntity item(long id, String code, String type) {
    ErpItemEntity e = new ErpItemEntity();
    e.setId(id);
    e.setItemCode(code);
    e.setItemName(code + "名称");
    e.setItemType(type);
    e.setUnit("PCS");
    return e;
  }

  /** 外购件叶子节点。 */
  private Node leaf(long bomItemId, long componentId, String qty) {
    return new Node(bomItemId, componentId, new BigDecimal(qty), BigDecimal.ZERO, false, List.of());
  }

  /** 带损耗率的外购件。 */
  private Node lossy(long bomItemId, long componentId, String qty, String lossRate) {
    return new Node(
        bomItemId, componentId, new BigDecimal(qty), new BigDecimal(lossRate), false, List.of());
  }

  /** 半成品节点，可带子组件。 */
  private Node semi(long bomItemId, long componentId, String qty, Node... children) {
    return new Node(
        bomItemId, componentId, new BigDecimal(qty), BigDecimal.ZERO, true, List.of(children));
  }

  private Function<Long, ErpItemEntity> loader(ErpItemEntity... items) {
    Map<Long, ErpItemEntity> map = new HashMap<>();
    for (ErpItemEntity i : items) {
      map.put(i.getId(), i);
    }
    return map::get;
  }

  /** 展开并取结果，简化测试里的重复调用。 */
  private Map<Long, Requirement> expand(
      String qty, List<Node> roots, Function<Long, ErpItemEntity> loader) {
    return BomTreeExpander.expand(roots, new BigDecimal(qty), loader);
  }

  @Test
  @DisplayName("单层：用量正确乘以生产数量")
  void shouldMultiplyQuantity() {
    Map<Long, Requirement> r =
        expand("100", List.of(leaf(1L, 10L, "2")), loader(item(10L, "RAW-1", "RAW")));

    assertThat(r).hasSize(1);
    assertThat(r.get(10L).getTotalQty()).isEqualByComparingTo("200");
    assertThat(r.get(10L).getRequirementType()).isEqualTo("PURCHASED");
  }

  @Test
  @DisplayName("损耗率参与计算：5% 损耗使 100 变 105")
  void shouldApplyLossRate() {
    Map<Long, Requirement> r =
        expand("100", List.of(lossy(1L, 10L, "1", "0.05")), loader(item(10L, "RAW-1", "RAW")));

    assertThat(r.get(10L).getTotalQty()).isEqualByComparingTo("105");
  }

  @Test
  @DisplayName("损耗率为 0 或超过 100% 时按原用量处理")
  void shouldIgnoreInvalidLossRate() {
    List<Node> roots = List.of(lossy(1L, 10L, "1", "0"), lossy(2L, 11L, "1", "5"));
    Function<Long, ErpItemEntity> loader = loader(item(10L, "A", "RAW"), item(11L, "B", "RAW"));

    Map<Long, Requirement> r = expand("100", roots, loader);

    assertThat(r.get(10L).getTotalQty()).isEqualByComparingTo("100");
    assertThat(r.get(11L).getTotalQty()).isEqualByComparingTo("100");
  }

  @Test
  @DisplayName("多层：半成品继续展开到最底层原材料")
  void shouldExpandMultiLevel() {
    Node raw = leaf(20L, 3L, "4");
    Node semiNode = semi(10L, 2L, "1", raw);
    Function<Long, ErpItemEntity> loader =
        loader(item(2L, "SEMI-1", "SEMI"), item(3L, "RAW-1", "RAW"));

    Map<Long, Requirement> r = expand("10", List.of(semiNode), loader);

    assertThat(r.get(2L).getRequirementType()).isEqualTo("SEMI_FINISHED");
    assertThat(r.get(2L).getTotalQty()).isEqualByComparingTo("10");
    assertThat(r.get(3L).getRequirementType()).isEqualTo("PURCHASED");
    assertThat(r.get(3L).getTotalQty()).isEqualByComparingTo("40");
  }

  @Test
  @DisplayName("循环引用：应抛异常而不是栈溢出")
  void shouldDetectCircularReference() {
    Node loopBack = leaf(20L, 1L, "1");
    Node selfRef = semi(10L, 2L, "1", loopBack);
    Node root = semi(1L, 1L, "1", selfRef);
    Function<Long, ErpItemEntity> loader =
        loader(item(1L, "FIN-1", "FINISHED"), item(2L, "SEMI-1", "SEMI"));

    assertThatThrownBy(() -> expand("1", List.of(root), loader))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("循环引用");
  }

  @Test
  @DisplayName("层级过深：超过 10 层应抛异常")
  void shouldRejectTooDeep() {
    // lambda 引用的变量必须是最终的，故用数组承接循环结果
    Node[] chain = {leaf(100L, 99L, "1")};
    for (int i = 11; i >= 1; i--) {
      chain[0] = semi(i * 10L, i + 1L, "1", chain[0]);
    }
    Node deep = chain[0];

    assertThatThrownBy(() -> expand("1", List.of(deep), id -> item(id, "M-" + id, "SEMI")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("层级超过");
  }

  @Test
  @DisplayName("同料多处使用：数量累加而不是产生多条记录")
  void shouldAccumulateSameMaterial() {
    Function<Long, ErpItemEntity> loader = loader(item(10L, "RAW-1", "RAW"));

    Map<Long, Requirement> r =
        expand("10", List.of(leaf(1L, 10L, "2"), leaf(2L, 10L, "3")), loader);

    assertThat(r).hasSize(1);
    assertThat(r.get(10L).getAccumulatedQty()).isEqualByComparingTo("50");
  }

  @Test
  @DisplayName("同料在不同层级出现：也应累加")
  void shouldAccumulateAcrossLevels() {
    Node rawUnderSemi = leaf(20L, 10L, "2");
    Node semiNode = semi(10L, 2L, "1", rawUnderSemi);
    Node rawDirect = leaf(30L, 10L, "3");
    Function<Long, ErpItemEntity> loader =
        loader(item(2L, "SEMI-1", "SEMI"), item(10L, "RAW-X", "RAW"));

    Map<Long, Requirement> r = expand("10", List.of(semiNode, rawDirect), loader);

    // 半成品下的 X: 2×10=20；直接层的 X: 3×10=30；合计 50
    assertThat(r.get(10L).getAccumulatedQty()).isEqualByComparingTo("50");
  }

  @Test
  @DisplayName("兄弟节点共用同一种料不应被误判为环")
  void shouldNotFalsePositiveOnSibling() {
    Node rawShared = leaf(20L, 10L, "1");
    Node semiA = semi(10L, 2L, "1", rawShared);
    Node semiB = semi(30L, 3L, "1", rawShared);
    Function<Long, ErpItemEntity> loader =
        loader(item(2L, "SEMI-A", "SEMI"), item(3L, "SEMI-B", "SEMI"), item(10L, "RAW-X", "RAW"));

    Map<Long, Requirement> r = expand("5", List.of(semiA, semiB), loader);

    assertThat(r.get(2L).getTotalQty()).isEqualByComparingTo("5");
    assertThat(r.get(3L).getTotalQty()).isEqualByComparingTo("5");
    assertThat(r.get(10L).getAccumulatedQty()).isEqualByComparingTo("10");
  }

  @Test
  @DisplayName("缺少单件用量应报错")
  void shouldRejectMissingQtyPer() {
    Node bad = new Node(1L, 10L, null, BigDecimal.ZERO, false, List.of());

    assertThatThrownBy(() -> expand("1", List.of(bad), loader(item(10L, "RAW-1", "RAW"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("单件用量");
  }

  @Test
  @DisplayName("空 BOM：返回空结果而不是报错")
  void shouldHandleEmptyBom() {
    assertThat(expand("10", List.of(), loader())).isEmpty();
  }
}
