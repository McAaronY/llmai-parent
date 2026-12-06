package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.flowable.dto.FlowableDtos;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/** {@link NodeAssigneeService} 单元测试：范围解析、会签人取值、准入判定。 */
@ExtendWith(MockitoExtension.class)
class NodeAssigneeServiceTest {

  private static final String KEY = "leaveRequest";
  private static final String ACT = "approve";

  @Mock private NodeConfigService nodeConfigService;
  @Mock private AssigneeRangeResolver resolver;
  @Mock private AssigneeRangeResolver.RangeResult rangeResult;
  @Mock private ProcessUserNameResolver nameResolver;
  @Mock private ObjectProvider<AssigneeRangeResolver> resolverProvider;
  @Mock private ObjectProvider<ProcessUserNameResolver> nameResolverProvider;

  private NodeAssigneeService service;

  @BeforeEach
  void setUp() {
    service = new NodeAssigneeService(nodeConfigService, resolverProvider, nameResolverProvider);
  }

  /** 构造节点配置响应。 */
  private FlowableDtos.NodeConfigResponse config(String depts, String roles, String users) {
    FlowableDtos.NodeConfigResponse c = new FlowableDtos.NodeConfigResponse();
    c.setProcessDefinitionKey(KEY);
    c.setActivityId(ACT);
    c.setCandidateDepartments(depts);
    c.setCandidateRoles(roles);
    c.setCandidateUsers(users);
    c.setMultiInstanceCompletion("all");
    return c;
  }

  @Test
  @DisplayName("节点未配置时返回空候选并标记兜底")
  void returnsEmptyWhenConfigMissing() {
    when(nodeConfigService.getConfig(KEY, ACT)).thenReturn(null);

    FlowableDtos.NodeAssigneeResponse resp = service.resolveAssignees(KEY, ACT);

    assertThat(resp.getCandidates()).isEmpty();
    assertThat(resp.getCountersigners()).isEmpty();
    assertThat(resp.isFallback()).isTrue();
  }

  @Test
  @DisplayName("按部门/角色范围解析出候选并带来源与姓名")
  void resolvesCandidatesFromRange() {
    when(nodeConfigService.getConfig(KEY, ACT)).thenReturn(config("5,6", "ceo", "7"));
    when(resolverProvider.getIfAvailable()).thenReturn(resolver);
    when(resolver.resolve(eq(Set.of(5L, 6L)), eq(Set.of("ceo")), eq(Set.of(7L))))
        .thenReturn(rangeResult);
    when(rangeResult.isEmpty()).thenReturn(false);
    when(rangeResult.members())
        .thenReturn(
            List.of(
                new AssigneeRangeResolver.RangeResult.Member(12L, "ROLE", "ceo"),
                new AssigneeRangeResolver.RangeResult.Member(7L, "USER", "7")));
    when(nameResolverProvider.getIfAvailable()).thenReturn(nameResolver);
    when(nameResolver.resolveName("12")).thenReturn("t_ceo");
    when(nameResolver.resolveName("7")).thenReturn("t_finance");

    FlowableDtos.NodeAssigneeResponse resp = service.resolveAssignees(KEY, ACT);

    assertThat(resp.getCandidates()).hasSize(2);
    assertThat(resp.getCandidates().get(0).getUserName()).isEqualTo("t_ceo");
    assertThat(resp.getCandidates().get(0).getSource()).isEqualTo("ROLE");
    assertThat(resp.getCandidates().get(1).getUserId()).isEqualTo(7L);
    assertThat(resp.isFallback()).isFalse();
  }

  @Test
  @DisplayName("配了范围但解析无人时标记兜底")
  void marksFallbackWhenRangeResolvesToNobody() {
    when(nodeConfigService.getConfig(KEY, ACT)).thenReturn(config("999", null, null));
    when(resolverProvider.getIfAvailable()).thenReturn(resolver);
    when(resolver.resolve(any(), any(), any())).thenReturn(rangeResult);
    when(rangeResult.isEmpty()).thenReturn(true);

    FlowableDtos.NodeAssigneeResponse resp = service.resolveAssignees(KEY, ACT);

    assertThat(resp.getCandidates()).isEmpty();
    assertThat(resp.isFallback()).isTrue();
  }

  @Test
  @DisplayName("未提供范围解析器时只展开直接指定用户")
  void fallsBackToDirectUsersWithoutResolver() {
    when(nodeConfigService.getConfig(KEY, ACT)).thenReturn(config(null, null, "3"));
    when(resolverProvider.getIfAvailable()).thenReturn(null);

    FlowableDtos.NodeAssigneeResponse resp = service.resolveAssignees(KEY, ACT);

    assertThat(resp.getCandidates()).hasSize(1);
    assertThat(resp.getCandidates().get(0).getUserId()).isEqualTo(3L);
    assertThat(resp.getCandidates().get(0).getSource()).isEqualTo("USER");
  }

  @Test
  @DisplayName("会签人范围为空时回退到审批人候选池")
  void countersignFallsBackToCandidates() {
    when(nodeConfigService.getConfig(KEY, ACT)).thenReturn(config(null, null, "3"));
    when(resolverProvider.getIfAvailable()).thenReturn(null);

    assertThat(service.countersignAssigneeIds(KEY, ACT)).containsExactly("3");
  }

  @Test
  @DisplayName("准入判定：候选池内返回 true，池外返回 false")
  void canHandleChecksCandidatePool() {
    when(nodeConfigService.getConfig(KEY, ACT)).thenReturn(config(null, null, "3"));
    when(resolverProvider.getIfAvailable()).thenReturn(null);

    assertThat(service.canHandle(KEY, ACT, "3")).isTrue();
    assertThat(service.canHandle(KEY, ACT, "9")).isFalse();
    assertThat(service.canHandle(KEY, ACT, null)).isFalse();
  }
}
