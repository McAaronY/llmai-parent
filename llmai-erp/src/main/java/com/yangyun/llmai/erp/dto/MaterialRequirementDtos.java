package com.yangyun.llmai.erp.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/**
 * 用料计算结果：把「生产某产品 N 个」展开成「需要哪些料、各多少」。
 *
 * <p>这是 BOM 存在的意义——工单要算用料时查阅的结果。
 */
public class MaterialRequirementDtos {

  /** 需求类型：外购件走领料，半成品要先生产。 */
  public static final String TYPE_PURCHASED = "PURCHASED";

  public static final String TYPE_SEMI_FINISHED = "SEMI_FINISHED";

  @Data
  public static class Requirement {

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

    /** 单件用量（未乘生产数量）。 */
    private BigDecimal qtyPer;

    /** 含损耗的单件用量。 */
    private BigDecimal qtyPerWithLoss;

    /** 总需求量 = 单件含损耗用量 × 生产数量。 */
    private BigDecimal totalQty;

    /** 所在层级，1 表示产品的直接组件。 */
    private Integer lineLevel;

    /** 来自哪条 BOM 明细（便于追溯这个需求是怎么算出来的）。 */
    private Long bomItemId;

    /** 累加数量：同一种料在多处被用到时，把各处的需求合并。 */
    private BigDecimal accumulatedQty;
  }

  @Data
  public static class ExplosionResult {

    /** 生产的产品ID。 */
    private Long productId;

    /** 生产数量。 */
    private BigDecimal quantity;

    /** 使用的 BOM 版本。 */
    private String bomVersion;

    /** 展开出的全部需求（含半成品）。 */
    private List<Requirement> requirements = new ArrayList<>();

    /** 展开过程中遍历的 BOM 明细数，用于诊断「BOM 是不是配得太深」。 */
    private int visitedBomItems;

    /**
     * 只取外购件——这些才是真正要去仓库领的料。
     *
     * @return 外购件需求列表
     */
    public List<Requirement> purchasedOnly() {
      return requirements.stream()
          .filter(r -> TYPE_PURCHASED.equals(r.getRequirementType()))
          .toList();
    }

    /**
     * 只取半成品——这些需要先生产（子工单）才能给上层用。
     *
     * @return 半成品需求列表
     */
    public List<Requirement> semiFinishedOnly() {
      return requirements.stream()
          .filter(r -> TYPE_SEMI_FINISHED.equals(r.getRequirementType()))
          .toList();
    }
  }
}
