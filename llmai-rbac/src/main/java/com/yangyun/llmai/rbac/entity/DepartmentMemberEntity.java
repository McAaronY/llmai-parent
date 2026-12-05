package com.yangyun.llmai.rbac.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 部门成员表 department_members。
 *
 * <p>一人可属多个部门（如兼任），因此用关联表而非在 users 上单独加 department_id 列。 {@code isManager}
 * 标记管理岗，用于区分“普通成员”与“部门管理者”。
 */
@Data
@TableName("department_members")
public class DepartmentMemberEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 部门 ID（departments.id）。 */
  private Long departmentId;

  /** 用户 ID（users.id）。 */
  private Long userId;

  /** 是否管理岗：1 是 0 否。 */
  private Integer isManager;

  private Date createdAt;

  private Date updatedAt;
}
