package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 线边库存余额表 mes_stock。
 *
 * <p>物料 + 批次 + 序列号 + 库位四者组合唯一；余额任何变动必须同事务写一条 {@link MesStockTransactionEntity}。可用量 = qtyOnHand -
 * qtyAllocated。
 *
 * <p>batchNo 与 sn 参与唯一索引，数据库为 NOT NULL，不启用时写空串而非 null。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_stock")
public class MesStockEntity extends MesBaseEntity {

  private Long itemId;

  /** 批次号，不启用批次时为空串。 */
  private String batchNo;

  /** 序列号，不启用序列号时为空串。 */
  private String sn;

  private Long locationId;

  /** 现有量。 */
  private BigDecimal qtyOnHand;

  /** 已分配量。 */
  private BigDecimal qtyAllocated;

  /** 库存状态：NORMAL(正常，唯一可投料)、PENDING_QC(待检)、FROZEN(冻结)、SCRAPPED(报废)。 */
  private String stockStatus;

  /** 过期时间，按保质期天数推算。 */
  private Date expireAt;
}
