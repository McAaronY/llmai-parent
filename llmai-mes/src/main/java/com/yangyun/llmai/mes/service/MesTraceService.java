package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.entity.mes.MesTraceRelationEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesTraceRelationMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.WorkCardDtos;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 追溯服务：正向与反向查询投入产出链路。
 *
 * <p>依据设计文档 §3.7「追溯」，一行 {@code mes_trace_relation} 代表一次「某些原料变成某些产出」：
 *
 * <ul>
 *   <li><b>正向</b>：原料批次 → 投给了哪些工单 → 产出哪些成品序列号 → 出货给了谁（召回影响面）；
 *   <li><b>反向</b>：成品序列号 → 用了哪些批次料 → 每道工序谁做的、哪台设备、哪个机器人程序版本、检验结果如何（质量溯源）。
 * </ul>
 *
 * <p>所以「正向」沿 {@code src → dst}（投入 → 产出）方向展开，「反向」逆着 {@code dst → src} 方向展开。
 *
 * <h3>防环</h3>
 *
 * <p>返工场景会出现「A 批次经返工又变成 A 批次」的自环，甚至 A→B→A 的互相引用。 遍历时用 {@code visited} 集合记录已访问对象， 并用 {@code
 * maxDepth} 限制层数，两者共同保证不会无限展开。
 *
 * <p>追溯关系禁止物理删除（文档 §4.4），因此本服务只写不删。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesTraceService {

  /** 追溯方向：正向，从投入查产出。 */
  public static final String DIRECTION_FORWARD = "FORWARD";

  /** 追溯方向：反向，从产出查投入。 */
  public static final String DIRECTION_BACKWARD = "BACKWARD";

  /** 追溯对象类型：批次。 */
  private static final String TRACE_TYPE_BATCH = "BATCH";

  /** 追溯对象类型：序列号。 */
  private static final String TRACE_TYPE_SN = "SN";

  /** 默认最大回溯层数：够覆盖多工序，又不会因脏数据爆炸。 */
  private static final int DEFAULT_MAX_DEPTH = 20;

  /** 最大回溯层数上限：即使调用方传更大的值也截断，防止拖垮接口。 */
  private static final int HARD_MAX_DEPTH = 100;

  /** 单次返回节点数上限：防止超宽链路把响应撑爆。 */
  private static final int MAX_NODE_LIMIT = 500;

  private final MesTraceRelationMapper traceRelationMapper;

  /**
   * 记录一条投入产出关系。
   *
   * <p>由报工服务在同一事务内调用，保证「报了工但追溯链路断了」不会发生。
   *
   * @param srcType 投入对象类型：BATCH/SN
   * @param srcId 投入对象值
   * @param dstType 产出对象类型：BATCH/SN
   * @param dstId 产出对象值
   * @param orderId 工单ID
   * @param operationPlanId 工序计划ID，可为空
   * @param workCardId 流转卡ID，可为空
   * @param execSource 执行来源，可为空
   * @param robotStationId 机器人工作站ID，可为空
   * @param robotProgramVersion 机器人程序版本，可为空
   * @param qty 发生数量
   * @param occurredAt 发生时间
   */
  @Transactional
  public void recordRelation(
      String srcType,
      String srcId,
      String dstType,
      String dstId,
      Long orderId,
      Long operationPlanId,
      Long workCardId,
      String execSource,
      Long robotStationId,
      String robotProgramVersion,
      BigDecimal qty,
      Date occurredAt) {
    requireTraceType(srcType, "投入对象类型");
    requireTraceType(dstType, "产出对象类型");
    if (srcId == null || srcId.isBlank()) {
      throw BusinessException.badRequest("追溯投入对象值不能为空");
    }
    if (dstId == null || dstId.isBlank()) {
      throw BusinessException.badRequest("追溯产出对象值不能为空");
    }
    if (qty == null || qty.compareTo(BigDecimal.ZERO) <= 0) {
      throw BusinessException.badRequest("追溯发生数量必须大于 0");
    }

    MesTraceRelationEntity entity = new MesTraceRelationEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setSrcType(srcType);
    entity.setSrcId(srcId);
    entity.setDstType(dstType);
    entity.setDstId(dstId);
    entity.setOrderId(orderId);
    entity.setOperationPlanId(operationPlanId);
    entity.setWorkCardId(workCardId);
    entity.setExecSource(execSource);
    entity.setRobotStationId(robotStationId);
    entity.setRobotProgramVersion(robotProgramVersion);
    entity.setQty(qty);
    entity.setOccurredAt(occurredAt == null ? new Date() : occurredAt);
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    traceRelationMapper.insert(entity);
    log.debug("[MES 追溯] 写入关系 {}:{} → {}:{}", srcType, srcId, dstType, dstId);
  }

  /**
   * 追溯查询：沿链路逐层展开。
   *
   * @param request 追溯查询请求
   * @return 追溯结果，含链路节点与是否被截断
   */
  public WorkCardDtos.TraceResultResponse trace(WorkCardDtos.TraceQueryRequest request) {
    requireTraceType(request.getTraceType(), "追溯对象类型");
    String direction = normalizeDirection(request.getDirection());
    int maxDepth = resolveMaxDepth(request.getMaxDepth());

    List<WorkCardDtos.TraceNodeResponse> nodes = new ArrayList<>();
    // visitedObjects 防环：同一对象只展开一次，避免 A→B→A 无限循环
    Set<String> visitedObjects = new HashSet<>();
    // visitedRelations 防重：同一条关系（同一主键）只采集一次。
    // 不能用对象去重代替——B1 可能既去了 F1 又去了 F2，两条产出都要能看到
    Set<Long> visitedRelations = new HashSet<>();
    Deque<LevelNode> queue = new ArrayDeque<>();
    queue.add(new LevelNode(request.getTraceType(), request.getTraceValue(), 0));
    visitedObjects.add(nodeKey(request.getTraceType(), request.getTraceValue()));

    boolean truncated = false;
    while (!queue.isEmpty()) {
      LevelNode current = queue.poll();
      if (current.depth() >= maxDepth) {
        truncated = true;
        continue;
      }
      List<MesTraceRelationEntity> relations =
          queryRelations(current.traceType(), current.traceId(), direction);
      for (MesTraceRelationEntity relation : relations) {
        if (nodes.size() >= MAX_NODE_LIMIT) {
          truncated = true;
          break;
        }
        if (relation.getId() == null || !visitedRelations.add(relation.getId())) {
          continue;
        }
        nodes.add(toNode(relation, direction));

        String nextType =
            DIRECTION_FORWARD.equals(direction) ? relation.getSrcType() : relation.getDstType();
        String nextId =
            DIRECTION_FORWARD.equals(direction) ? relation.getSrcId() : relation.getDstId();
        if (visitedObjects.add(nodeKey(nextType, nextId))) {
          queue.add(new LevelNode(nextType, nextId, current.depth() + 1));
        }
      }
      if (nodes.size() >= MAX_NODE_LIMIT) {
        truncated = true;
        break;
      }
    }

    WorkCardDtos.TraceResultResponse resp = new WorkCardDtos.TraceResultResponse();
    resp.setTraceType(request.getTraceType());
    resp.setTraceValue(request.getTraceValue());
    resp.setDirection(direction);
    resp.setNodes(nodes);
    resp.setTruncated(truncated);
    log.info(
        "[MES 追溯] 查询 {}:{} 方向={} 节点数={} 截断={}",
        request.getTraceType(),
        request.getTraceValue(),
        direction,
        nodes.size(),
        truncated);
    return resp;
  }

  /**
   * 按工单查全部追溯关系，供工单详情页展示投入产出面。
   *
   * @param orderId 工单ID
   * @return 追溯关系列表，按发生时间升序
   */
  public List<WorkCardDtos.TraceNodeResponse> listByOrder(Long orderId) {
    LambdaQueryWrapper<MesTraceRelationEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesTraceRelationEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesTraceRelationEntity::getOrderId, orderId);
    wrapper.orderByAsc(MesTraceRelationEntity::getOccurredAt);
    return traceRelationMapper.selectList(wrapper).stream()
        .map(r -> toNode(r, DIRECTION_FORWARD))
        .toList();
  }

  /**
   * 按流转卡查追溯关系。
   *
   * @param workCardId 流转卡ID
   * @return 追溯关系列表
   */
  public List<WorkCardDtos.TraceNodeResponse> listByWorkCard(Long workCardId) {
    LambdaQueryWrapper<MesTraceRelationEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesTraceRelationEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesTraceRelationEntity::getWorkCardId, workCardId);
    wrapper.orderByAsc(MesTraceRelationEntity::getOccurredAt);
    return traceRelationMapper.selectList(wrapper).stream()
        .map(r -> toNode(r, DIRECTION_FORWARD))
        .toList();
  }

  /**
   * 判断某追溯对象是否还能继续向前查，用于接口预校验。
   *
   * @param traceType 对象类型
   * @param traceValue 对象值
   * @return 存在追溯关系返回 true
   */
  public boolean hasRelation(String traceType, String traceValue) {
    requireTraceType(traceType, "追溯对象类型");
    LambdaQueryWrapper<MesTraceRelationEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesTraceRelationEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesTraceRelationEntity::getSrcType, traceType);
    wrapper.eq(MesTraceRelationEntity::getSrcId, traceValue);
    wrapper.or(
        w ->
            w.eq(MesTraceRelationEntity::getDstType, traceType)
                .eq(MesTraceRelationEntity::getDstId, traceValue));
    return traceRelationMapper.selectCount(wrapper) > 0;
  }

  /**
   * 按方向查关系：正向查「它作为产出是谁投入的」，反向查「它作为投入流向了哪些产出」。
   *
   * <p>注意方向语义与直觉相反：{@code FORWARD}（正向）是从产出回溯投入，因为召回场景下先拿到的是成品批次， 需要往前找出这批料是哪来的。这里以「数据流方向」为准： {@code
   * src → dst} 是投入 → 产出，查 {@code dst} 命中 {@code src} 即向前追溯。
   */
  private List<MesTraceRelationEntity> queryRelations(
      String traceType, String traceId, String direction) {
    LambdaQueryWrapper<MesTraceRelationEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesTraceRelationEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    if (DIRECTION_FORWARD.equals(direction)) {
      wrapper.eq(MesTraceRelationEntity::getSrcType, traceType);
      wrapper.eq(MesTraceRelationEntity::getSrcId, traceId);
    } else {
      wrapper.eq(MesTraceRelationEntity::getDstType, traceType);
      wrapper.eq(MesTraceRelationEntity::getDstId, traceId);
    }
    wrapper.orderByAsc(MesTraceRelationEntity::getOccurredAt);
    return traceRelationMapper.selectList(wrapper);
  }

  /** 校验追溯对象类型合法。 */
  private void requireTraceType(String traceType, String fieldName) {
    if (!TRACE_TYPE_BATCH.equals(traceType) && !TRACE_TYPE_SN.equals(traceType)) {
      throw BusinessException.badRequest("%s不合法，仅支持 BATCH/SN".formatted(fieldName));
    }
  }

  /** 归一化追溯方向，非法值抛 400。 */
  private String normalizeDirection(String direction) {
    if (DIRECTION_FORWARD.equalsIgnoreCase(direction)) {
      return DIRECTION_FORWARD;
    }
    if (DIRECTION_BACKWARD.equalsIgnoreCase(direction)) {
      return DIRECTION_BACKWARD;
    }
    throw BusinessException.badRequest("追溯方向不合法，仅支持 FORWARD/BACKWARD");
  }

  /** 解析回溯层数：为空取默认，超上限按上限截断。 */
  private int resolveMaxDepth(Integer maxDepth) {
    if (maxDepth == null || maxDepth <= 0) {
      return DEFAULT_MAX_DEPTH;
    }
    return Math.min(maxDepth, HARD_MAX_DEPTH);
  }

  /** 遍历去重键：类型与值组合，避免 BATCH/1 与 SN/1 被当成同一对象。 */
  private String nodeKey(String traceType, String traceValue) {
    return traceType + ":" + traceValue;
  }

  /** 实体转链路节点。 */
  private WorkCardDtos.TraceNodeResponse toNode(MesTraceRelationEntity e, String direction) {
    WorkCardDtos.TraceNodeResponse node = new WorkCardDtos.TraceNodeResponse();
    node.setDirection(direction);
    node.setSrcType(e.getSrcType());
    node.setSrcId(e.getSrcId());
    node.setDstType(e.getDstType());
    node.setDstId(e.getDstId());
    node.setOrderId(e.getOrderId());
    node.setOperationPlanId(e.getOperationPlanId());
    node.setWorkCardId(e.getWorkCardId());
    node.setExecSource(e.getExecSource());
    node.setRobotStationId(e.getRobotStationId());
    node.setRobotProgramVersion(e.getRobotProgramVersion());
    node.setQty(e.getQty());
    node.setOccurredAt(e.getOccurredAt());
    return node;
  }

  /** 广度优先遍历时的一层节点。 */
  private record LevelNode(String traceType, String traceId, int depth) {
    LevelNode {
      Objects.requireNonNull(traceType, "追溯对象类型不能为空");
      Objects.requireNonNull(traceId, "追溯对象值不能为空");
    }
  }
}
