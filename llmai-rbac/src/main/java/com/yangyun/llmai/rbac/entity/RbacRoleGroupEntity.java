package com.yangyun.llmai.rbac.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 角色分组表 rbac_role_group。 */
@Data
@TableName("rbac_role_group")
public class RbacRoleGroupEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 分组编码，唯一，如 platform/oa/mes。 */
    private String code;

    /** 分组名称，如 平台管理组/办公OA组/制造MES组。 */
    private String name;

    /** 排序号，数字越小越靠前。 */
    private Integer sortOrder;

    /** 备注。 */
    private String remark;

    private Date createdAt;

    private Date updatedAt;
}