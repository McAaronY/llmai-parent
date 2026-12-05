package com.yangyun.llmai.rbac.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Date;
import java.util.List;
import lombok.Data;

/** 部门管理数据传输对象。 */
public class DepartmentDtos {

  /** 部门状态合法值。 */
  private static final String STATUS_PATTERN = "active|disabled";

  /** 部门编码合法值：字母数字下划线中划线，2~50 位。 */
  private static final String CODE_PATTERN = "^[A-Za-z0-9_-]{2,50}$";

  @Data
  public static class CreateDepartmentRequest {
    @NotBlank(message = "部门编码不能为空")
    @Pattern(regexp = CODE_PATTERN, message = "部门编码只能包含字母、数字、下划线、中划线，长度 2~50")
    private String code;

    @NotBlank(message = "部门名称不能为空")
    @Size(max = 100, message = "部门名称长度不能超过 100")
    private String name;

    /** 上级部门 ID；不传表示顶级部门。 */
    private Long parentId;

    /** 部门负责人用户 ID；可不传，后续再指定。 */
    private Long leaderId;

    private Integer sortOrder;

    @Pattern(regexp = STATUS_PATTERN, message = "部门状态不合法，仅支持 active/disabled")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdateDepartmentRequest {
    @Pattern(regexp = CODE_PATTERN, message = "部门编码只能包含字母、数字、下划线、中划线，长度 2~50")
    private String code;

    @Size(max = 100, message = "部门名称长度不能超过 100")
    private String name;

    /** 上级部门 ID；传 0 表示移动到顶级。 */
    private Long parentId;

    private Long leaderId;

    private Integer sortOrder;

    @Pattern(regexp = STATUS_PATTERN, message = "部门状态不合法，仅支持 active/disabled")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 部门列表项（扁平结构，前端按 parentId 自行组树）。 */
  @Data
  public static class DepartmentResponse {
    private Long id;
    private String code;
    private String name;
    private Long parentId;
    private String parentName;
    private Long leaderId;
    private String path;
    private Integer level;
    private Integer sortOrder;
    private String status;
    private String remark;

    /** 直属成员数量。 */
    private Integer memberCount;

    /** 直属下级部门数量。 */
    private Integer childCount;

    private Date createdAt;
    private Date updatedAt;
  }

  /** 部门树节点（children 递归）。 */
  @Data
  public static class DepartmentTreeNode {
    private Long id;
    private String code;
    private String name;
    private Long parentId;
    private Long leaderId;
    private Integer level;
    private Integer sortOrder;
    private String status;
    private Integer memberCount;

    /** 下级部门。 */
    private List<DepartmentTreeNode> children;
  }

  /** 批量添加成员请求。 */
  @Data
  public static class AddMemberRequest {
    @NotEmpty(message = "成员列表不能为空")
    @Size(max = 100, message = "单次添加成员不能超过 100 个")
    private List<@NotNull(message = "成员用户ID不能为空") Long> userIds;

    /** 是否管理岗：1 是 0 否；不传按 0。 */
    @Min(value = 0, message = "isManager 只能为 0 或 1")
    @Max(value = 1, message = "isManager 只能为 0 或 1")
    private Integer isManager;
  }

  /** 部门成员。 */
  @Data
  public static class DepartmentMemberResponse {
    private Long id;
    private Long departmentId;
    private Long userId;
    private String username;
    private Integer isManager;
    private Date createdAt;
  }

  /** 设置部门负责人的请求。 */
  @Data
  public static class SetLeaderRequest {
    /** 负责人用户 ID；传 null 表示清空负责人。 */
    private Long leaderId;
  }
}
