package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.util.Date;
import lombok.Data;

/**
 * ERP 业务实体公共字段基类。
 *
 * <p>与 {@code MesBaseEntity} 的差异只有两点，且这两点都是刻意为之：
 *
 * <ul>
 *   <li><b>没有 factoryId</b>：ERP 管的是集团级经营数据（物料、BOM、供应商、采购）， 不属于某个工厂。「某工厂用哪些物料」是另一回事，由工厂级清单表达。
 *       车间执行才需要 factoryId，那是 MES 的职责。
 *   <li><b>没有 status</b>：各单据状态列名不统一（入库单是 receipt_status、 生产计划是 plan_status），收敛到基类会迫使子类改列名，得不偿失。
 *       需要状态列的实体自行声明。
 * </ul>
 */
@Data
public abstract class ErpBaseEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 租户ID，SaaS 或多事业部隔离。 */
  private Long tenantId;

  /** 备注。 */
  private String remark;

  /** 创建人。 */
  private Long createdBy;

  /** 创建时间，由数据库默认值维护。 */
  private Date createdAt;

  /** 更新人。 */
  private Long updatedBy;

  /** 更新时间，由数据库 {@code ON UPDATE} 维护。 */
  private Date updatedAt;

  /** 逻辑删除：0 否 1 是。采购入库单等凭证类记录禁止物理删除。 */
  private Integer isDeleted;

  /** 乐观锁版本。 */
  private Integer versionNo;
}
