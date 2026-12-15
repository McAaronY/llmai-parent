package com.yangyun.app.config.erp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.entity.erp.ErpBomEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpBomMapper;
import com.yangyun.llmai.erp.context.ErpTenantContext;
import com.yangyun.llmai.erp.dto.MaterialRequirementDtos;
import com.yangyun.llmai.erp.service.ErpBomExplosionService;
import com.yangyun.llmai.mes.port.MaterialRequirementPort;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * BOM 用料展开适配器：MES 算缺料时通过此适配器查 ERP 的 BOM。
 *
 * <p>BOM 是 ERP/PLM 主导的基础数据，MES 不维护副本。此适配器把 ERP 的用料计算结果 翻译成 MES 端口的精简结构，两模块之间只通过端口与 record 交互。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ErpMaterialRequirementAdapter implements MaterialRequirementPort {

  /** BOM 生效状态。 */
  private static final String BOM_STATUS_ACTIVE = "ACTIVE";

  private final ErpBomExplosionService bomExplosionService;
  private final ErpBomMapper bomMapper;

  @Override
  public boolean hasActiveBom(Long productId) {
    LambdaQueryWrapper<ErpBomEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpBomEntity::getItemId, productId);
    wrapper.eq(ErpBomEntity::getIsDeleted, 0);
    wrapper.eq(ErpBomEntity::getStatus, BOM_STATUS_ACTIVE);
    return bomMapper.selectCount(wrapper) > 0;
  }

  @Override
  public List<Requirement> explode(Long productId, BigDecimal quantity) {
    MaterialRequirementDtos.ExplosionResult result =
        bomExplosionService.explode(productId, quantity);

    // 全部需求（含半成品）都返回：看板上让人看到半成品这层缺不缺，
    // 是否算缺料由调用方按类型自行决定
    List<Requirement> requirements =
        result.getRequirements().stream()
            .map(
                r ->
                    new Requirement(
                        r.getItemId(),
                        r.getItemCode(),
                        r.getItemName(),
                        r.getUnit(),
                        r.getRequirementType(),
                        r.getTotalQty()))
            .toList();

    log.info(
        "[MES 缺料] BOM 展开 产品={} 数量={} 版本={} 需求项={}",
        productId,
        quantity,
        result.getBomVersion(),
        requirements.size());
    return requirements;
  }
}
