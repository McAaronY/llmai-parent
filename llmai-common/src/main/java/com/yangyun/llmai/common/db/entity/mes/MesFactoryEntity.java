package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/** 制造执行系统 - 工厂表 mes_factory（顶层数据权限单位）。 */
@Data
@TableName("mes_factory")
public class MesFactoryEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 租户ID。 */
  private Long tenantId;

  /** 工厂编码。 */
  private String factoryCode;

  /** 工厂名称。 */
  private String factoryName;

  /** 工厂地址。 */
  private String address;

  /** 时区。 */
  private String timezone;

  /** 状态：active(启用)、disabled(停用)。 */
  private String status;

  /** 备注。 */
  private String remark;

  private Long createdBy;

  private Date createdAt;

  private Long updatedBy;

  private Date updatedAt;

  /** 逻辑删除：0否 1是。 */
  private Integer isDeleted;

  /** 乐观锁版本。 */
  private Integer versionNo;
}
