package com.yangyun.llmai.rbac.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Date;
import java.util.List;

/** 角色权限管理（RBAC）数据传输对象。 */
public class RbacDtos {

    @Data
    public static class CreateRoleGroupRequest {
        @NotBlank(message = "分组编码不能为空")
        @Size(max = 50, message = "分组编码长度不能超过 50")
        private String code;

        @NotBlank(message = "分组名称不能为空")
        @Size(max = 100, message = "分组名称长度不能超过 100")
        private String name;

        private Integer sortOrder;
        private String remark;
    }

    @Data
    public static class UpdateRoleGroupRequest {
        private String code;
        private String name;
        private Integer sortOrder;
        private String remark;
    }

    @Data
    public static class RoleGroupResponse {
        private Long id;
        private String code;
        private String name;
        private Integer sortOrder;
        private String remark;
        private Integer roleCount;
    }

    @Data
    public static class CreateRoleRequest {
        @NotBlank(message = "角色编码不能为空")
        @Size(max = 50, message = "角色编码长度不能超过 50")
        private String code;

        @NotBlank(message = "角色名称不能为空")
        @Size(max = 100, message = "角色名称长度不能超过 100")
        private String name;

        private Long groupId;
        private String remark;
    }

    @Data
    public static class UpdateRoleRequest {
        private String name;
        private Long groupId;
        private String remark;
    }

    @Data
    public static class RoleResponse {
        private Long id;
        private String code;
        private String name;
        private Long groupId;
        private Integer builtin;
        private String remark;
        private Date createdAt;
        private Date updatedAt;
    }

    @Data
    public static class CreateApiPermissionRequest {
        @NotBlank(message = "HTTP 方法不能为空")
        private String method;

        @NotBlank(message = "路径模板不能为空")
        private String path;

        /** 允许访问的角色编码集合，逗号分隔；空串表示任意登录用户可访问。 */
        private String allowedRoles;

        private String description;
    }

    @Data
    public static class UpdateApiPermissionRequest {
        private String method;
        private String path;
        private String allowedRoles;
        private String description;
    }

    @Data
    public static class ApiPermissionResponse {
        private Long id;
        private String method;
        private String path;
        private String allowedRoles;
        private String description;
        private Date createdAt;
        private Date updatedAt;
    }

    @Data
    public static class AssignRolesRequest {
        @NotNull(message = "用户ID不能为空")
        private Long userId;

        @NotNull(message = "角色ID列表不能为空")
        private List<Long> roleIds;
    }

    @Data
    public static class UserRolesResponse {
        private Long userId;
        private String username;
        private List<RoleResponse> roles;
    }
}