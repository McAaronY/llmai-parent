package com.yangyun.llmai.mes.port;

import java.math.BigDecimal;
import java.util.List;

/**
 * BOM 用料展开出站端口：MES 算用料时向 ERP/PLM 查「这个产品要什么料、各多少」。
 *
 * <p>BOM 属于 ERP/PLM 主导的基础数据，MES 不维护也不复制一份。MES 不依赖 ERP 模块， 由 app 层提供实现（{@code
 * ErpMaterialRequirementAdapter}），将来换独立 PLM 只换实现。
 *
 * <p><b>为什么要这个端口</b>：用料需求本是 BOM 直接算得出的结果，不该让人凭记忆手填。 之前领料需求量靠人工录入，导致缺料判断失真（料没齐也判齐套）。
 */
public interface MaterialRequirementPort {

  /**
   * 该产品是否配置了生效的 BOM。
   *
   * <p>单独提供探测方法，是为了让「没配 BOM」与「BOM 配置有误」得到不同处理： 前者是正常的业务空态（看板只提示），后者必须报错让人去修。若只用 {@link #explode}
   * 则两者都是一句 business 异常，调用方无法区分。
   *
   * @param productId 产品物料ID
   * @return true 表示有可用 BOM
   */
  boolean hasActiveBom(Long productId);

  /**
   * 展开某产品的用料需求。
   *
   * @param productId 产品物料ID
   * @param quantity 生产数量
   * @return 用料需求列表，空表示该产品没有启用中的 BOM
   * @throws com.yangyun.llmai.common.web.BusinessException 产品不存在、BOM 配置有误
   */
  List<Requirement> explode(Long productId, BigDecimal quantity);

  /**
   * 单条用料需求。
   *
   * <p>只保留 MES 算缺料要用的字段：物料标识、数量、类型。 冗余的层级、BOM 明细ID 等追溯字段不带到 MES 侧，避免端口契约随 ERP 内部结构变动。
   *
   * @param itemId 物料ID
   * @param itemCode 物料编码
   * @param itemName 物料名称
   * @param unit 计量单位
   * @param requirementType 需求类型：{@link #TYPE_PURCHASED} 外购件（要去仓库领）/ {@link #TYPE_SEMI_FINISHED}
   *     半成品（要先生产）
   * @param totalQty 总需求量（含损耗，已乘生产数量）
   */
  record Requirement(
      Long itemId,
      String itemCode,
      String itemName,
      String unit,
      String requirementType,
      BigDecimal totalQty) {}

  /** 需求类型：外购件，需要去仓库领料。 */
  String TYPE_PURCHASED = "PURCHASED";

  /** 需求类型：半成品，需要先由子工单生产，不是领料对象。 */
  String TYPE_SEMI_FINISHED = "SEMI_FINISHED";
}
