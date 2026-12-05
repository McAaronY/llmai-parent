package com.yangyun.llmai.rbac.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 部门表 departments。
 *
 * <p>部门是树形结构，{@code parentId} 为 NULL 表示顶级部门。{@code path} 存 {@code /1/5/9/} 形式的祖先路径 （含自身），便于一次 LIKE
 * 查出整棵子树，避免递归查询。{@code leaderId} 是部门负责人， 审批流程里的“部门主管”取该字段。
 *
 * <p>删除采用逻辑删除（{@code deleted=1}）：部门常被历史审批单据引用，物理删除会破坏这些关联的可读性。
 */
@Data
@TableName("departments")
public class DepartmentEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 部门编码，全局唯一。 */
  private String code;

  /** 部门名称。 */
  private String name;

  /** 上级部门 ID；NULL 表示顶级部门。 */
  private Long parentId;

  /** 部门负责人用户 ID（审批流程的“部门主管”）。 */
  private Long leaderId;

  /** 层级路径 {@code /1/5/9/}（含自身），用于子树查询。 */
  private String path;

  /** 层级深度，顶级为 1。 */
  private Integer level;

  /** 排序号，数字越小越靠前。 */
  private Integer sortOrder;

  /** 状态：active 启用 / disabled 停用。 */
  private String status;

  /** 备注。 */
  private String remark;

  /** 逻辑删除标记：1 已删 0 未删。 */
  @TableLogic private Integer deleted;

  private Date createdAt;

  private Date updatedAt;
}
