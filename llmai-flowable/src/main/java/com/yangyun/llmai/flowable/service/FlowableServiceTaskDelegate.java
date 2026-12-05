package com.yangyun.llmai.flowable.service;

import com.yangyun.llmai.common.web.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * 平台通用服务任务委托：让 BPMN 的 serviceTask 无需为每个业务写独立的 JavaDelegate， 只需在 BPMN 里配 {@code
 * flowable:delegateExpression="${flowableServiceTaskDelegate}"}， 执行参数通过流程变量传入（由流程启动时或上游节点写入）。
 *
 * <p>为什么用流程变量而非 BPMN 扩展字段：
 *
 * <ul>
 *   <li>扩展字段（flowable:field）解析依赖引擎对扩展元素的具体建模，取参易错且不易单测；
 *   <li>流程变量与「启动时动态传参」「上游计算结果」天然一致，无状态、可测、可审计；
 *   <li>本 bean 是 Spring 单例，用流程变量可完全避免单例状态污染。
 * </ul>
 *
 * <p>执行参数（从 execution 读取）：
 *
 * <table>
 *   <tr><th>变量名</th><th>说明</th></tr>
 *   <tr><td>{@code taskType}</td><td>执行策略：log / script</td></tr>
 *   <tr><td>{@code taskMessage}</td><td>log 策略：日志内容（可含 {@code ${var}} 占位，仅变量替换）</td></tr>
 *   <tr><td>{@code taskLogLevel}</td><td>log 策略：日志级别 debug/info/warn/error，默认 info</td></tr>
 *   <tr><td>{@code taskScript}</td><td>script 策略：Groovy 脚本正文，脚本内可直接引用流程变量</td></tr>
 *   <tr><td>{@code taskResultVar}</td><td>script 策略：脚本返回值写入的流程变量名，默认 {@code scriptResult}</td></tr>
 * </table>
 *
 * <p>未识别 {@code taskType} 或缺少参数时抛 {@link BusinessException}（流程执行失败并给出可读原因）， 避免静默吞掉配置错误。
 */
@Slf4j
@Component("flowableServiceTaskDelegate")
public class FlowableServiceTaskDelegate implements JavaDelegate {

  /** 流程变量名：执行策略。 */
  public static final String VAR_TASK_TYPE = "taskType";

  /** 流程变量名：log 策略的日志内容。 */
  public static final String VAR_TASK_MESSAGE = "taskMessage";

  /** 流程变量名：log 策略的日志级别。 */
  public static final String VAR_TASK_LOG_LEVEL = "taskLogLevel";

  /** 流程变量名：script 策略的脚本正文。 */
  public static final String VAR_TASK_SCRIPT = "taskScript";

  /** 流程变量名：script 策略的结果变量名。 */
  public static final String VAR_TASK_RESULT_VAR = "taskResultVar";

  /** 策略：仅记录日志。 */
  public static final String TYPE_LOG = "log";

  /** 策略：执行 Groovy 脚本。 */
  public static final String TYPE_SCRIPT = "script";

  /** 脚本结果缺省变量名。 */
  private static final String DEFAULT_RESULT_VAR = "scriptResult";

  @Override
  public void execute(DelegateExecution execution) {
    String taskType = asString(execution.getVariable(VAR_TASK_TYPE));
    if (taskType == null || taskType.isBlank()) {
      throw new BusinessException(500, "服务任务缺少 taskType 流程变量，无法执行: " + elementId(execution));
    }
    switch (taskType.trim()) {
      case TYPE_LOG -> runLog(execution);
      case TYPE_SCRIPT -> runScript(execution);
      default ->
          throw new BusinessException(
              500,
              "不支持的服务任务 taskType: " + taskType + "（支持 log/script）, 节点: " + elementId(execution));
    }
  }

  // ============================================================
  //  策略：log
  // ============================================================

  private void runLog(DelegateExecution execution) {
    String level =
        asString(execution.getVariable(VAR_TASK_LOG_LEVEL)) == null
            ? "info"
            : asString(execution.getVariable(VAR_TASK_LOG_LEVEL));
    String message =
        renderPlaceholders(asString(execution.getVariable(VAR_TASK_MESSAGE)), execution);
    String logLine = "[" + elementId(execution) + "] " + message;
    switch (level.trim().toLowerCase()) {
      case "debug" -> log.debug(logLine);
      case "warn" -> log.warn(logLine);
      case "error" -> log.error(logLine);
      default -> log.info(logLine);
    }
  }

  // ============================================================
  //  策略：script（Groovy）
  // ============================================================

  private void runScript(DelegateExecution execution) {
    String script = asString(execution.getVariable(VAR_TASK_SCRIPT));
    if (script == null || script.isBlank()) {
      throw new BusinessException(500, "脚本服务任务缺少 taskScript 流程变量: " + elementId(execution));
    }
    Object result;
    try {
      // javax.script.ScriptEngineManager 是 JDK 内置；Groovy 由 groovy-jsr223 提供 SPI。
      // 未引入依赖时 getEngineByName 返回 null，给出可读提示。
      javax.script.ScriptEngine engine =
          new javax.script.ScriptEngineManager().getEngineByName("groovy");
      if (engine == null) {
        throw new BusinessException(500, "未找到 Groovy 脚本引擎，请确认已引入 groovy-jsr223 依赖");
      }
      javax.script.Bindings bindings = engine.createBindings();
      bindings.putAll(execution.getVariables());
      bindings.put("execution", execution);
      result = engine.eval(script, bindings);
    } catch (BusinessException e) {
      throw e;
    } catch (Exception e) {
      throw new BusinessException(
          500, "脚本服务任务执行失败: " + elementId(execution) + " 原因: " + e.getMessage());
    }
    String resultVar = asString(execution.getVariable(VAR_TASK_RESULT_VAR));
    if (resultVar == null || resultVar.isBlank()) {
      resultVar = DEFAULT_RESULT_VAR;
    }
    if (result != null) {
      execution.setVariable(resultVar, result);
      log.info("脚本服务任务完成: 节点={} 结果变量={}={}", elementId(execution), resultVar, result);
    }
  }

  // ============================================================
  //  工具
  // ============================================================

  /** 把消息里的 {@code ${var}} 占位替换为流程变量值（无该变量则保留原样）。 */
  private String renderPlaceholders(String template, DelegateExecution execution) {
    if (template == null) {
      return "";
    }
    String result = template;
    int idx = result.indexOf("${");
    while (idx >= 0) {
      int end = result.indexOf('}', idx);
      if (end < 0) {
        break;
      }
      String varName = result.substring(idx + 2, end);
      Object value = execution.getVariable(varName);
      if (value != null) {
        result = result.substring(0, idx) + value + result.substring(end + 1);
        idx = result.indexOf("${", idx + 1);
      } else {
        // 无该变量时保留占位，仅推进游标避免死循环
        idx = result.indexOf("${", end + 1);
      }
    }
    return result;
  }

  private String asString(Object value) {
    return value == null ? null : String.valueOf(value);
  }

  /** 当前元素 ID（用于错误信息定位）。 */
  private String elementId(DelegateExecution execution) {
    return execution.getCurrentFlowElement() == null
        ? "(未知节点)"
        : execution.getCurrentFlowElement().getId();
  }
}
