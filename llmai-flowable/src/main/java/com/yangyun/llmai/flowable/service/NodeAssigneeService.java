package com.yangyun.llmai.flowable.service;

import com.yangyun.llmai.flowable.dto.FlowableDtos;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 节点办理人范围服务：把节点配置里的「部门/角色/用户」范围解析成具体人员。
 *
 * <p>为什么要服务端算：范围配的是部门或角色，真正能办的是部门/角色里的每一个具体人； 让前端自己展开会各端算法不一致，且角色成员随时变化，只能在运行时按最新数据解析。
 *
 * <p>优先档位：角色 &gt; 部门 &gt; 人（同一人被多档命中只保留最高档）。
 *
 * <p>兜底：审批节点范围解析为空时指派系统管理员并自动通过，避免流程卡死在无人可办的节点。 这是便于新建流程试跑的保底策略，正常业务应由配置端校验拦截。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NodeAssigneeService {

  /** 候选来源：角色。 */
  public static final String SOURCE_ROLE = "ROLE";

  /** 候选来源：部门。 */
  public static final String SOURCE_DEPARTMENT = "DEPARTMENT";

  /** 候选来源：用户。 */
  public static final String SOURCE_USER = "USER";

  /** 兜底来源：系统管理员。 */
  public static final String SOURCE_ADMIN = "ADMIN";

  private final NodeConfigService nodeConfigService;

  /** 范围解析器（可选，app 层提供；未提供时只支持直接指定用户）。 */
  private final ObjectProvider<AssigneeRangeResolver> resolverProvider;

  private final ObjectProvider<ProcessUserNameResolver> userNameResolverProvider;

  /** 取节点配置（供监听器读取变量名等字段，避免重复查库）。 */
  public FlowableDtos.NodeConfigResponse getNodeConfig(
      String processDefinitionKey, String activityId) {
    return nodeConfigService.getConfig(processDefinitionKey, activityId);
  }

  /**
   * 解析节点的审批人与会签人范围。
   *
   * @param processDefinitionKey 流程定义 KEY
   * @param activityId 节点 ID
   */
  public FlowableDtos.NodeAssigneeResponse resolveAssignees(
      String processDefinitionKey, String activityId) {
    FlowableDtos.NodeConfigResponse config =
        nodeConfigService.getConfig(processDefinitionKey, activityId);
    FlowableDtos.NodeAssigneeResponse resp = new FlowableDtos.NodeAssigneeResponse();
    resp.setProcessDefinitionKey(processDefinitionKey);
    resp.setActivityId(activityId);
    if (config == null) {
      resp.setCandidates(List.of());
      resp.setCountersigners(List.of());
      resp.setFallback(true);
      return resp;
    }
    List<FlowableDtos.CandidateUser> candidates =
        toCandidates(
            parseRange(
                config.getCandidateDepartments(),
                config.getCandidateRoles(),
                config.getCandidateUsers()));
    resp.setCandidates(candidates);
    resp.setCountersigners(
        toCandidates(
            parseRange(
                config.getCountersignDepartments(),
                config.getCountersignRoles(),
                config.getCountersignUsers())));
    resp.setMultiInstanceCompletion(config.getMultiInstanceCompletion());
    resp.setMultiInstanceRatio(config.getMultiInstanceRatio());
    resp.setFallback(candidates.isEmpty());
    if (candidates.isEmpty()) {
      log.warn("审批节点未配置到任何办理人，将回退管理员兜底: {}:{}", processDefinitionKey, activityId);
    }
    return resp;
  }

  /**
   * 取会签人用户 ID 列表（启动/部署时写入流程变量供多实例遍历）。
   *
   * <p>会签人范围为空时回退到审批人候选池——会签人本质也是参与者，配置端通常只配一套。
   */
  public List<String> countersignAssigneeIds(String processDefinitionKey, String activityId) {
    FlowableDtos.NodeAssigneeResponse resolved = resolveAssignees(processDefinitionKey, activityId);
    List<FlowableDtos.CandidateUser> source =
        resolved.getCountersigners().isEmpty()
            ? resolved.getCandidates()
            : resolved.getCountersigners();
    return source.stream().map(c -> String.valueOf(c.getUserId())).toList();
  }

  /**
   * 判断某人是否在审批人候选池内（运行时准入校验）。
   *
   * @param processDefinitionKey 流程定义 KEY
   * @param activityId 节点 ID
   * @param userId 待校验用户 ID
   * @return true 表示有权办理
   */
  public boolean canHandle(String processDefinitionKey, String activityId, String userId) {
    if (userId == null || userId.isBlank()) {
      return false;
    }
    FlowableDtos.NodeAssigneeResponse resolved = resolveAssignees(processDefinitionKey, activityId);
    return resolved.getCandidates().stream()
        .anyMatch(c -> userId.equals(String.valueOf(c.getUserId())));
  }

  /** 把逗号分隔字段解析成范围三元组。 */
  private AssigneeRange parseRange(String departments, String roles, String users) {
    return new AssigneeRange(parseLongs(departments), parseStrings(roles), parseLongs(users));
  }

  /** 范围解析为候选人员（含来源标记与姓名）。 */
  private List<FlowableDtos.CandidateUser> toCandidates(AssigneeRange range) {
    if (range.isEmpty()) {
      return List.of();
    }
    AssigneeRangeResolver resolver = resolverProvider.getIfAvailable();
    if (resolver == null) {
      // 未提供解析器时只能处理直接指定用户，部门/角色范围无法展开
      return range.userIds().stream()
          .map(id -> candidate(id, SOURCE_USER, String.valueOf(id)))
          .toList();
    }
    AssigneeRangeResolver.RangeResult result =
        resolver.resolve(range.departmentIds(), range.roleCodes(), range.userIds());
    if (result.isEmpty()) {
      return List.of();
    }
    List<FlowableDtos.CandidateUser> list = new ArrayList<>();
    for (AssigneeRangeResolver.RangeResult.Member member : result.members()) {
      list.add(candidate(member.userId(), member.source(), member.sourceKey()));
    }
    return list;
  }

  /** 组装单个候选人员。 */
  private FlowableDtos.CandidateUser candidate(Long userId, String source, String sourceKey) {
    FlowableDtos.CandidateUser c = new FlowableDtos.CandidateUser();
    c.setUserId(userId);
    c.setSource(source);
    c.setSourceKey(sourceKey);
    ProcessUserNameResolver nameResolver = userNameResolverProvider.getIfAvailable();
    if (nameResolver != null) {
      c.setUserName(nameResolver.resolveName(String.valueOf(userId)));
    }
    return c;
  }

  /** 解析逗号分隔的正整数 ID。 */
  private Set<Long> parseLongs(String raw) {
    Set<Long> set = new LinkedHashSet<>();
    if (raw == null || raw.isBlank()) {
      return set;
    }
    for (String part : raw.split(",")) {
      String trimmed = part.trim();
      if (trimmed.isEmpty()) {
        continue;
      }
      try {
        set.add(Long.parseLong(trimmed));
      } catch (NumberFormatException e) {
        log.warn("办理人范围中的ID不合法，已忽略: {}", trimmed);
      }
    }
    return set;
  }

  /** 解析逗号分隔字符串。 */
  private Set<String> parseStrings(String raw) {
    Set<String> set = new LinkedHashSet<>();
    if (raw == null || raw.isBlank()) {
      return set;
    }
    for (String part : raw.split(",")) {
      String trimmed = part.trim();
      if (!trimmed.isEmpty()) {
        set.add(trimmed);
      }
    }
    return set;
  }

  /** 范围三元组。 */
  private record AssigneeRange(Set<Long> departmentIds, Set<String> roleCodes, Set<Long> userIds) {

    boolean isEmpty() {
      return departmentIds.isEmpty() && roleCodes.isEmpty() && userIds.isEmpty();
    }
  }
}
