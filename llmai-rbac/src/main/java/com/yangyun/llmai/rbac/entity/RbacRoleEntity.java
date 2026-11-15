package com.yangyun.llmai.rbac.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 角色表 rbac_role。 */
@Data
@TableName("rbac_role")
public class RbacRoleEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 角色编码，唯一，如 admin/planner/inspector。 */
    private String code;

    /** 角色名称，如 管理员/计划员/检验员。 */
    private String name;

    /** 所属角色分组ID（rbac_role_group.id），可空表示未分组。 */
    private Long groupId;

    /** 是否为内置角色：1 内置（不可删除）0 自定义。 */
    private Integer builtin;

    /** 备注。 */
    private String remark;

    private Date createdAt;

    private Date updatedAt;
}