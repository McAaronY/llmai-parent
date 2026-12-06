package com.yangyun.app.module.flow;

import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import java.util.Date;
import java.util.Map;

/**
 * 流程结束事件：把引擎事件与「流程业务绑定配置」合在一起交给业务处理器。
 *
 * <p>变量名不写死在代码里——单据 ID、审批结果、审批人、意见分别存在哪个流程变量， 全部来自 {@link #binding()}（数据库配置）。业务侧用 {@link
 * #businessId()} 等便捷方法取值， 不必自己关心变量叫什么。
 *
 * @param processInstanceId 流程实例 ID
 * @param businessKey 启动流程时传入的业务主键
 * @param cancelled 是否因终止/删除而结束（true=被取消，false=正常走到结束节点）
 * @param binding 该流程的业务绑定配置（流程未配置绑定时为 null）
 * @param variables 结束时刻的流程变量快照
 * @param endedAt 流程结束时间
 */
public record ProcessFinishedEvent(
    String processInstanceId,
    String businessKey,
    boolean cancelled,
    FlowableProcessBindingEntity binding,
    Map<String, Object> variables,
    Date endedAt) {

  /** 审批动作写入的元变量名，记录实际使用的审批结果/审批人变量名。 */
  public static final String VAR_APPROVAL_SCHEMA = "approvalSchema";

  /** 元变量中「结果变量名」的键。 */
  public static final String SCHEMA_KEY_RESULT = "resultVariable";

  /** 元变量中「审批人变量名」的键。 */
  public static final String SCHEMA_KEY_APPROVER = "approverVariable";

  /** 审批时间变量名（固定）。 */
  public static final String VAR_APPROVED_AT = "approvedAt";

  /** 审批结果默认变量名。 */
  private static final String VAR_RESULT_DEFAULT = "approved";

  /** 审批人默认变量名。 */
  private static final String VAR_APPROVER_DEFAULT = "approvedBy";

  /** 流程定义 key。 */
  public String processKey() {
    return binding == null ? null : binding.getProcessDefinitionKey();
  }

  /** 业务类型编码（对应业务处理器注册键）。 */
  public String businessType() {
    return binding == null ? null : binding.getBusinessType();
  }

  /**
   * 业务单据 ID（字符串形式）。
   *
   * <p>流程配了 {@code business_id_variable} 就取该变量，否则退回流程实例 businessKey。
   */
  public String businessId() {
    if (binding != null && hasText(binding.getBusinessIdVariable())) {
      return stringVariable(binding.getBusinessIdVariable());
    }
    return businessKey;
  }

  /**
   * 审批结果（布尔）；取不到返回 null。
   *
   * <p>变量名来自审批动作写的元变量 {@code approvalSchema}（各节点可自定义名字）， 元变量缺失时退回平台默认名 {@code approved}。
   */
  public Boolean result() {
    Object value = variable(approvalVariableName(SCHEMA_KEY_RESULT, VAR_RESULT_DEFAULT));
    return value instanceof Boolean flag ? flag : null;
  }

  /** 审批人 ID；取不到返回 null。变量名规则同 {@link #result()}。 */
  public Long approverId() {
    return longVariable(approvalVariableName(SCHEMA_KEY_APPROVER, VAR_APPROVER_DEFAULT));
  }

  /** 审批时间；取不到返回 null（由调用方决定用当前时间兜底）。 */
  public Date approveTime() {
    Object value = variable(VAR_APPROVED_AT);
    return value instanceof Date date ? date : null;
  }

  /**
   * 从元变量 approvalSchema 中取实际变量名；缺失时用平台默认名。
   *
   * @param schemaKey 元变量里的键
   * @param defaultValue 平台默认变量名
   */
  private String approvalVariableName(String schemaKey, String defaultValue) {
    Object schema = variable(VAR_APPROVAL_SCHEMA);
    if (schema instanceof Map<?, ?> map
        && map.get(schemaKey) instanceof String name
        && !name.isBlank()) {
      return name;
    }
    return defaultValue;
  }

  /** 取流程变量；不存在返回 null。 */
  public Object variable(String name) {
    return name == null || variables == null ? null : variables.get(name);
  }

  /** 取流程变量并转 Long（兼容 Integer/Long/String）。 */
  public Long longVariable(String name) {
    Object value = variable(name);
    if (value instanceof Number number) {
      return number.longValue();
    }
    if (value instanceof String text && !text.isBlank()) {
      try {
        return Long.parseLong(text.trim());
      } catch (NumberFormatException ignored) {
        return null;
      }
    }
    return null;
  }

  /** 取流程变量的字符串形式；不存在返回 null。 */
  public String stringVariable(String name) {
    Object value = variable(name);
    return value == null ? null : value.toString();
  }

  private static boolean hasText(String value) {
    return value != null && !value.isBlank();
  }
}
