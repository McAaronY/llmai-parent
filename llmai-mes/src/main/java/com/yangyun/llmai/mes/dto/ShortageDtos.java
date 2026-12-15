package com.yangyun.llmai.mes.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import lombok.Data;

/**
 * 缺料看板：按 BOM 展开算出「这个工单要用什么料、厂里够不够」。
 *
 * <p><b>设计立场</b>：缺料只提示、不拦截投产。 现实车间是「缺什么补什么」，料不全也常先干能干的活， 若做成「不齐套禁止开工」会把生产管死。因此本 DTO
 * 不含任何「是否允许投产」的判定。
 */
public class ShortageDtos {

  /**
   * 单项物料的供需对比。
   *
   * <p>{@code sufficient} 直接给出结论，前端不必自己比数字， 避免两端口径不一致（如前端用 &gt; 后端用 &gt;=）。
   */
  @Data
  public static class ShortageItem {

    /** 物料ID。 */
    private Long itemId;

    /** 物料编码。 */
    private String itemCode;

    /** 物料名称。 */
    private String itemName;

    /** 计量单位。 */
    private String unit;

    /** 需求类型：PURCHASED 外购件 / SEMI_FINISHED 半成品。 */
    private String requirementType;

    /** 按 BOM 展开出的总需求量（含损耗）。 */
    private BigDecimal requiredQty;

    /** 全厂当前可用库存（只算 NORMAL 状态）。 */
    private BigDecimal stockQty;

    /** 缺口 = 需求量 - 库存量；库存充足时为 0，不出现负数。 */
    private BigDecimal gapQty;

    /** 库存是否足够。 */
    private boolean sufficient;
  }

  /** 缺料看板结果。 */
  @Data
  public static class ShortageResponse {

    /** 工单ID。 */
    private Long orderId;

    /** 工单号。 */
    private String orderNo;

    /** 产出物料ID。 */
    private Long productId;

    /** 计划生产数量。 */
    private BigDecimal planQty;

    /** 工单锁定的 BOM 版本。 */
    private String bomVersion;

    /** 逐项供需对比，按缺料优先、再按物料编码排序。 */
    private List<ShortageItem> items = new ArrayList<>();

    /** 缺料项数（库存不足的物料个数）。 */
    private int shortageCount;

    /** 是否存在缺料。 */
    private boolean hasShortage;

    /** 本次计算时间。 */
    private Date calculatedAt;

    /**
     * BOM 未展开出任何需求时的说明。
     *
     * <p>常见原因：产品未配 BOM、BOM 未启用。空列表配上这句提示， 比只显示「无缺料」更不容易误导——没需求不等于料齐了。
     */
    private String emptyReason;
  }
}
