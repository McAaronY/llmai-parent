package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.util.Date;
import lombok.Data;

/**
 * MES 业务实体公共字段基类。
 *
 * <p>依据《MES 系统模块与数据表设计说明》§4.1「通用约定」：所有业务表统一带下列公共字段， 后文各表字段明细不再重复列出。本类把这些字段收敛到一处，子类只声明自己的业务字段。
 *
 * <h3>继承档位（15 张表按字段集合是否吻合选择）</h3>
 *
 * <ul>
 *   <li><b>直接继承本类</b>（9 张）：工单、工序计划、领料任务、流转卡、报工、不良、库位、追溯、 字典、工作中心、物料 —— 字段与通用约定完全一致，含 {@code status}
 *       列；
 *   <li><b>继承 {@link MesStatelessEntity}</b>（2 张）：{@code mes_stock}、{@code mes_stock_transaction}
 *       —— 这两张表没有名为 {@code status} 的列（库存状态列名是 {@code stock_status}，流水表根本没有状态列）。若直接继承本类，父类 {@code
 *       status} 会按驼峰转下划线映射到不存在的 {@code status} 列，插入与查询都会报「Unknown column」；
 *   <li><b>不继承</b>（2 张）：{@code mes_audit_log} 是仅追加的审计日志，无 {@code status}、无 {@code remark}、无 {@code
 *       updated_by}/{@code updated_at}（记录不可修改）、无逻辑删除与乐观锁；{@code mes_factory}
 *       是数据权限的顶层单位，不存在「所属工厂」，故无 {@code factoryId}。这两张表字段差异过大， 套用任何中间基类都会引入无意义字段。
 * </ul>
 */
@Data
public abstract class MesBaseEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 租户ID，SaaS 或多事业部隔离。 */
  private Long tenantId;

  /** 工厂ID，数据权限最小粒度。 */
  private Long factoryId;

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

  /** 逻辑删除：0 否 1 是。工单、报工、库存流水、检验、追溯关系禁止物理删除。 */
  private Integer isDeleted;

  /** 乐观锁版本。 */
  private Integer versionNo;
}
