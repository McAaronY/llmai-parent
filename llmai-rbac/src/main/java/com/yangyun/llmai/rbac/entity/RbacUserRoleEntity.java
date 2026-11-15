package com.yangyun.llmai.rbac.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 用户-角色关联表 rbac_user_role（多对多）。 */
@Data
@TableName("rbac_user_role")
public class RbacUserRoleEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户ID（users.id）。 */
    private Long userId;

    /** 角色ID（rbac_role.id）。 */
    private Long roleId;

    private Date createdAt;
}