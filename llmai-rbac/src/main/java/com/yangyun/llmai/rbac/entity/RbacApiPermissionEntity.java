package com.yangyun.llmai.rbac.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * API 权限点表 rbac_api_permission。
 * <p>
 * 维护「接口路径模板 → 允许角色集合」的映射。路径模板用 Ant 风格，如
 * {@code /api/mes/work-orders/**}；请求到达时按 method + 路径匹配，命中则校验
 * 用户角色集合与 allowed_roles 是否有交集。
 * </p>
 */
@Data
@TableName("rbac_api_permission")
public class RbacApiPermissionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** HTTP 方法：GET/POST/PUT/DELETE/PATCH/ALL（ALL 表示任意方法）。 */
    private String method;

    /** 路径模板，Ant 风格，如 /api/mes/work-orders/**。 */
    private String path;

    /** 允许访问的角色编码集合，逗号分隔，如 admin,planner。空串表示任意登录用户可访问。 */
    private String allowedRoles;

    /** 权限描述。 */
    private String description;

    private Date createdAt;

    private Date updatedAt;
}