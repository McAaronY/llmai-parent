package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * ERP - 供应商档案 erp_supplier。
 *
 * <p>一期只做「能下单、能收货」，账期、资质、评级、价格历史都不在此表—— 那些属于采购管理深化，字段宁可少也不要留一堆永远为空的列。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("erp_supplier")
public class ErpSupplierEntity extends ErpBaseEntity {

  /** 供应商编码，租户内唯一。 */
  private String supplierCode;

  /** 供应商名称。 */
  private String supplierName;

  /** 联系人。 */
  private String contactPerson;

  /** 联系电话。 */
  private String contactPhone;

  /** 地址。 */
  private String address;

  /** 纳税人识别号。 */
  private String taxNo;

  /** 状态：ACTIVE 合作中 / INACTIVE 已暂停 / BLOCKED 已拉黑。 */
  private String status;
}
