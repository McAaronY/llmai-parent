package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 统一字典表 mes_dict。
 *
 * <p>不良代码、停机原因、工序类型、报工类型、处置方式统一维护，禁止在业务表里写死字符串。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_dict")
public class MesDictEntity extends MesStatefulEntity {

  /** 字典类型：DEFECT_CODE、DOWN_REASON、OP_TYPE、REPORT_TYPE、DISPOSITION。 */
  private String dictType;

  /** 字典编码。 */
  private String dictCode;

  /** 字典显示名。 */
  private String dictLabel;

  /** 排序号，越小越靠前。 */
  private Integer sortOrder;

  /** 父级编码，用于级联字典。 */
  private String parentCode;

  /** 扩展属性（JSON 文本）。 */
  private String extAttr;
}
