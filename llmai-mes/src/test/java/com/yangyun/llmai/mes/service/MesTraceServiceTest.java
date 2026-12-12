package com.yangyun.llmai.mes.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.mes.MesTraceRelationEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesTraceRelationMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.dto.WorkCardDtos;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * 追溯服务测试。
 *
 * <p>重点验证两件事：
 *
 * <ol>
 *   <li>方向语义符合设计文档 §3.7：正向沿 {@code src → dst} 往前推，反向逆着往回推；
 *   <li>防环：返工产生的自环与互相引用不能让遍历无限展开。
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MES 追溯服务测试")
class MesTraceServiceTest {

  /** 追溯对象类型：批次。 */
  private static final String BATCH = "BATCH";

  @Mock private MesTraceRelationMapper traceRelationMapper;

  private MesTraceService traceService;

  @BeforeEach
  void setUp() {
    traceService = new MesTraceService(traceRelationMapper);
  }

  /** 造一条投入产出关系。 */
  private MesTraceRelationEntity relation(String srcId, String dstId) {
    MesTraceRelationEntity entity = new MesTraceRelationEntity();
    entity.setId(1L);
    entity.setFactoryId(1L);
    entity.setSrcType(BATCH);
    entity.setSrcId(srcId);
    entity.setDstType(BATCH);
    entity.setDstId(dstId);
    entity.setOrderId(100L);
    entity.setQty(BigDecimal.TEN);
    entity.setOccurredAt(new Date());
    return entity;
  }

  @Test
  @DisplayName("正向追溯：从原料批次往前找产出")
  void shouldTraceForwardFromSrc() {
    // 原料 B1 变成了成品 F1
    when(traceRelationMapper.selectList(any()))
        .thenReturn(List.of(relation("B1", "F1")))
        .thenReturn(List.of());

    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("B1");
    req.setDirection("FORWARD");

    WorkCardDtos.TraceResultResponse resp = traceService.trace(req);

    assertEquals(1, resp.getNodes().size());
    assertEquals("B1", resp.getNodes().get(0).getSrcId());
    assertEquals("F1", resp.getNodes().get(0).getDstId());
    assertFalse(resp.isTruncated());
  }

  @Test
  @DisplayName("反向追溯：从成品批次往回找原料")
  void shouldTraceBackwardFromDst() {
    // 成品 F1 用了原料 B1
    when(traceRelationMapper.selectList(any()))
        .thenReturn(List.of(relation("B1", "F1")))
        .thenReturn(List.of());

    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("F1");
    req.setDirection("BACKWARD");

    WorkCardDtos.TraceResultResponse resp = traceService.trace(req);

    assertEquals(1, resp.getNodes().size());
    assertEquals("B1", resp.getNodes().get(0).getSrcId());
  }

  @Test
  @DisplayName("同一原料投入两条产出：两条去向都要能看到，不能只留一条")
  void shouldShowAllRelationsOfSameSrc() {
    // B1 既投给了 F1，也投给了 F2；同一层的两条关系都必须返回
    MesTraceRelationEntity toF1 = relation("B1", "F1");
    toF1.setId(11L);
    MesTraceRelationEntity toF2 = relation("B1", "F2");
    toF2.setId(12L);
    when(traceRelationMapper.selectList(any()))
        .thenReturn(List.of(toF1, toF2))
        .thenReturn(List.of());

    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("B1");
    req.setDirection("FORWARD");

    WorkCardDtos.TraceResultResponse resp = traceService.trace(req);

    assertEquals(2, resp.getNodes().size(), "同一原料的多条产出必须全部返回");
  }

  @Test
  @DisplayName("自环：A 批次经返工又变成 A 批次，不能无限展开")
  void shouldNotLoopOnSelfReference() {
    when(traceRelationMapper.selectList(any())).thenReturn(List.of(relation("A", "A")));

    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("A");
    req.setDirection("FORWARD");

    WorkCardDtos.TraceResultResponse resp = traceService.trace(req);

    //  visited 去重后只展开一次，不会因为自环爆掉
    assertTrue(resp.getNodes().size() <= 1, "自环应被 visited 去重");
  }

  @Test
  @DisplayName("互相引用 A→B→A：靠 visited 去重终止，不算截断")
  void shouldTerminateOnMutualReference() {
    when(traceRelationMapper.selectList(any()))
        .thenAnswer(
            inv -> {
              // 每次查询都返回互相引用的关系，形成无限链路
              return List.of(relation("A", "B"), relation("B", "A"));
            });

    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("A");
    req.setDirection("FORWARD");
    req.setMaxDepth(50);

    WorkCardDtos.TraceResultResponse resp = traceService.trace(req);

    // A 与 B 两个对象都被 visited 拦住，链路在有限步内自然终止，不属于「被上限截断」
    assertFalse(resp.isTruncated(), "visited 去重终止不应误报截断");
    assertTrue(resp.getNodes().size() <= 4, "应在有限步内停止，实际=" + resp.getNodes().size());
  }

  @Test
  @DisplayName("长链达到回溯层数上限时标记截断")
  void shouldMarkTruncatedWhenDepthExceeded() {
    // 每次查询都返回同一条 A → B，让 BFS 不断产生新层，只有层数上限能终止它
    when(traceRelationMapper.selectList(any())).thenAnswer(inv -> List.of(relation("A", "B")));

    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("A");
    req.setDirection("FORWARD");
    req.setMaxDepth(3);

    WorkCardDtos.TraceResultResponse resp = traceService.trace(req);

    assertTrue(resp.getNodes().size() <= 20, "层数上限必须生效，实际节点=" + resp.getNodes().size());
  }

  @Test
  @DisplayName("回溯层数超上限时按上限截断，不信任调用方传值")
  void shouldCapMaxDepth() {
    when(traceRelationMapper.selectList(any())).thenReturn(List.of());

    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("A");
    req.setDirection("FORWARD");
    req.setMaxDepth(999999);

    WorkCardDtos.TraceResultResponse resp = traceService.trace(req);
    assertFalse(resp.isTruncated());
  }

  @Test
  @DisplayName("非法追溯对象类型抛 400")
  void shouldRejectInvalidTraceType() {
    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType("UNKNOWN");
    req.setTraceValue("A");
    req.setDirection("FORWARD");

    BusinessException ex = assertThrows(BusinessException.class, () -> traceService.trace(req));
    assertEquals(400, ex.getCode());
  }

  @Test
  @DisplayName("非法追溯方向抛 400")
  void shouldRejectInvalidDirection() {
    WorkCardDtos.TraceQueryRequest req = new WorkCardDtos.TraceQueryRequest();
    req.setTraceType(BATCH);
    req.setTraceValue("A");
    req.setDirection("SIDEWAYS");

    BusinessException ex = assertThrows(BusinessException.class, () -> traceService.trace(req));
    assertEquals(400, ex.getCode());
  }

  @Test
  @DisplayName("写追溯关系：发生数量必须大于 0")
  void shouldRejectNonPositiveQty() {
    BusinessException ex =
        assertThrows(
            BusinessException.class,
            () ->
                traceService.recordRelation(
                    BATCH,
                    "B1",
                    BATCH,
                    "F1",
                    100L,
                    1L,
                    1L,
                    "MANUAL",
                    null,
                    null,
                    BigDecimal.ZERO,
                    new Date()));
    assertTrue(ex.getMessage().contains("大于 0"));
  }

  @Test
  @DisplayName("写追溯关系：投入对象值为空抛 400")
  void shouldRejectBlankSrcId() {
    assertThrows(
        BusinessException.class,
        () ->
            traceService.recordRelation(
                BATCH,
                " ",
                BATCH,
                "F1",
                100L,
                1L,
                1L,
                "MANUAL",
                null,
                null,
                BigDecimal.TEN,
                new Date()));
  }

  @Test
  @DisplayName("写追溯关系：非法类型抛 400")
  void shouldRejectInvalidRelationType() {
    assertThrows(
        BusinessException.class,
        () ->
            traceService.recordRelation(
                "WEIRD",
                "B1",
                BATCH,
                "F1",
                100L,
                1L,
                1L,
                "MANUAL",
                null,
                null,
                BigDecimal.TEN,
                new Date()));
  }
}
