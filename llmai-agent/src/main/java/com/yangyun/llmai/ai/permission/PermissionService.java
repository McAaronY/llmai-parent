package com.yangyun.llmai.ai.permission;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 权限服务：统一权限决策入口
 *
 * <p>维护有序的 {@link PermissionRule} 列表，按优先级从高到低依次评估。 任一规则返回非 {@link PermissionDecision#ALLOW}
 * 时立即短路返回。
 *
 * <p>支持运行时动态注册/注销规则，以及配置文件驱动的规则初始化。
 */
@Service
public class PermissionService {

  private static final Logger log = LoggerFactory.getLogger(PermissionService.class);

  private final List<PermissionRule> rules = new CopyOnWriteArrayList<>();
  private final boolean enabled;

  public PermissionService(
      @Value("${llm.permission.enabled:true}") boolean enabled, List<PermissionRule> initialRules) {
    this.enabled = enabled;
    if (initialRules != null) {
      rules.addAll(initialRules);
      sortRules();
      log.info("✅ PermissionService 初始化完成: enabled={}, 规则数={}", enabled, rules.size());
      rules.forEach(r -> log.info("  - {} (priority={})", r.getName(), r.getPriority()));
    }
  }

  /**
   * 核心权限检查入口
   *
   * @param agentName 调用 Agent 名称
   * @param toolName 工具名称
   * @param args 工具参数
   * @return 权限决策
   */
  public PermissionDecision check(String agentName, String toolName, Map<String, Object> args) {
    return checkVerdict(agentName, toolName, args).decision();
  }

  /**
   * 带理由的权限检查：需要把拒绝原因回喂给大模型时用这个入口。
   *
   * @param agentName 调用 Agent 名称
   * @param toolName 工具名称
   * @param args 工具参数
   * @return 含理由的决策
   */
  public PermissionVerdict checkVerdict(
      String agentName, String toolName, Map<String, Object> args) {
    if (!enabled) {
      return PermissionVerdict.of(PermissionDecision.ALLOW);
    }
    for (PermissionRule rule : rules) {
      PermissionVerdict verdict = rule.evaluateWithReason(agentName, toolName, args);
      if (verdict.decision() != PermissionDecision.ALLOW) {
        log.debug(
            "权限决策: agent={}, tool={}, rule={}, decision={}",
            agentName,
            toolName,
            rule.getName(),
            verdict.decision());
        return verdict;
      }
    }
    return PermissionVerdict.of(PermissionDecision.ALLOW);
  }

  /** 注册新规则（运行时动态添加） */
  public void registerRule(PermissionRule rule) {
    if (rule == null) return;
    rules.removeIf(r -> r.getName().equals(rule.getName())); // 同名替换
    rules.add(rule);
    sortRules();
    log.info("➕ 注册权限规则: {} (priority={})", rule.getName(), rule.getPriority());
  }

  /** 注销规则 */
  public boolean unregisterRule(String ruleName) {
    boolean removed = rules.removeIf(r -> r.getName().equals(ruleName));
    if (removed) {
      log.info("➖ 注销权限规则: {}", ruleName);
    }
    return removed;
  }

  /** 获取所有规则（按优先级排序） */
  public List<PermissionRule> getRules() {
    return List.copyOf(rules);
  }

  /** 是否启用权限检查 */
  public boolean isEnabled() {
    return enabled;
  }

  private void sortRules() {
    rules.sort(Comparator.comparingInt(PermissionRule::getPriority).reversed());
  }
}
