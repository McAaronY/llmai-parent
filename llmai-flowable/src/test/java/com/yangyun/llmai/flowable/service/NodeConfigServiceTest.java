package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.listener.ProcessEventListener;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/** NodeConfigService 单元测试：节点配置的 upsert / 查询 / 删除 / 列表归一化。 */
@ExtendWith(MockitoExtension.class)
class NodeConfigServiceTest {

  private static final String DEF_KEY = "leaveRequest";
  private static final String ACT_ID = "approve";

  @Mock private FlowableNodeConfigMapper nodeConfigMapper;

  @Mock private ObjectProvider<ProcessEventListener> eventListenerProvider;

  private NodeConfigService service;

  @BeforeEach
  void setUp() {
    service = new NodeConfigService(nodeConfigMapper, eventListenerProvider);
  }

  @Test
  void saveInsertsWhenAbsentAndNormalizesLists() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    FlowableDtos.NodeConfigRequest req = new FlowableDtos.NodeConfigRequest();
    req.setRoles(" admin , ,user ");
    req.setUsers(" 1, 2");
    req.setEventStart(1);
    req.setEventResult(0);
    req.setRejectTarget("  apply  ");
    req.setAssigneeVariable(" approverId ");
    req.setResultVariable(" myResult ");
    req.setApproverVariable(" myApprover ");

    FlowableDtos.NodeConfigResponse resp = service.saveConfig(DEF_KEY, ACT_ID, req);

    verify(nodeConfigMapper).insert(any(FlowableNodeConfigEntity.class));
    verify(nodeConfigMapper, never()).updateById(any(FlowableNodeConfigEntity.class));
    assertThat(resp.getRoles()).isEqualTo("admin,user");
    assertThat(resp.getUsers()).isEqualTo("1,2");
    assertThat(resp.getEventStart()).isEqualTo(1);
    assertThat(resp.getEventResult()).isEqualTo(0);
    assertThat(resp.getRejectTarget()).isEqualTo("apply");
    assertThat(resp.getAssigneeVariable()).isEqualTo("approverId");
    assertThat(resp.getResultVariable()).isEqualTo("myResult");
    assertThat(resp.getApproverVariable()).isEqualTo("myApprover");
  }

  @Test
  void saveEvictsEngineCache() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    ProcessEventListener listener = org.mockito.Mockito.mock(ProcessEventListener.class);
    when(eventListenerProvider.getIfAvailable()).thenReturn(listener);

    service.saveConfig(DEF_KEY, ACT_ID, new FlowableDtos.NodeConfigRequest());

    org.mockito.Mockito.verify(listener).evictConfigCache(DEF_KEY);
  }

  @Test
  void saveDefaultsDynamicVariableNamesToNull() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);

    FlowableDtos.NodeConfigResponse resp =
        service.saveConfig(DEF_KEY, ACT_ID, new FlowableDtos.NodeConfigRequest());

    assertThat(resp.getAssigneeVariable()).isNull();
    assertThat(resp.getResultVariable()).isNull();
    assertThat(resp.getApproverVariable()).isNull();
  }

  @Test
  void saveUpdatesWhenExists() {
    FlowableNodeConfigEntity existing = new FlowableNodeConfigEntity();
    existing.setId(7L);
    existing.setProcessDefinitionKey(DEF_KEY);
    existing.setActivityId(ACT_ID);
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(existing);

    FlowableDtos.NodeConfigRequest req = new FlowableDtos.NodeConfigRequest();
    req.setRoles("admin");

    FlowableDtos.NodeConfigResponse resp = service.saveConfig(DEF_KEY, ACT_ID, req);

    verify(nodeConfigMapper).updateById(any(FlowableNodeConfigEntity.class));
    verify(nodeConfigMapper, never()).insert(any(FlowableNodeConfigEntity.class));
    assertThat(resp.getId()).isEqualTo(7L);
    // 未传的事件开关归一为 0
    assertThat(resp.getEventStart()).isEqualTo(0);
    assertThat(resp.getEventResult()).isEqualTo(0);
  }

  @Test
  void saveBlankListsBecomeNull() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    FlowableDtos.NodeConfigRequest req = new FlowableDtos.NodeConfigRequest();
    req.setRoles("   ");
    req.setUsers("");

    FlowableDtos.NodeConfigResponse resp = service.saveConfig(DEF_KEY, ACT_ID, req);

    assertThat(resp.getRoles()).isNull();
    assertThat(resp.getUsers()).isNull();
  }

  @Test
  void countersignKeepsRangeAndLegacyAssigneesOnly() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    FlowableDtos.NodeConfigRequest req = new FlowableDtos.NodeConfigRequest();
    req.setCandidateDepartments("5");
    req.setMultiInstanceAssignees("1, 2");

    FlowableDtos.NodeConfigResponse resp = service.saveConfig(DEF_KEY, ACT_ID, req);

    assertThat(resp.getCandidateDepartments()).isEqualTo("5");
    assertThat(resp.getMultiInstanceAssignees()).isEqualTo("1,2");
  }

  @Test
  @DisplayName("会签结构字段归 BPMN，节点配置不再报错也不保存结构")
  void countersignDoesNotValidateStructureFields() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    FlowableDtos.NodeConfigRequest req = new FlowableDtos.NodeConfigRequest();
    req.setCountersignUsers("1,2");

    FlowableDtos.NodeConfigResponse resp = service.saveConfig(DEF_KEY, ACT_ID, req);

    assertThat(resp.getCountersignUsers()).isEqualTo("1,2");
    // 结构字段已从响应/保存中移除
    assertThat(resp.getMultiInstanceAssignees()).isNull();
  }

  @Test
  @DisplayName("会签人列表必须为数字 ID")
  void countersignRejectsNonNumericAssignees() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    FlowableDtos.NodeConfigRequest req = new FlowableDtos.NodeConfigRequest();
    req.setMultiInstanceAssignees("u1");

    assertThatThrownBy(() -> service.saveConfig(DEF_KEY, ACT_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("必须为数字");
  }

  @Test
  void getConfigReturnsNullWhenAbsent() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    assertThat(service.getConfig(DEF_KEY, ACT_ID)).isNull();
  }

  @Test
  void listConfigsMapsEntities() {
    FlowableNodeConfigEntity e = new FlowableNodeConfigEntity();
    e.setId(1L);
    e.setProcessDefinitionKey(DEF_KEY);
    e.setActivityId(ACT_ID);
    e.setRoles("admin");
    e.setEventStart(1);
    e.setEventResult(1);
    when(nodeConfigMapper.selectList(any())).thenReturn(List.of(e));

    List<FlowableDtos.NodeConfigResponse> list = service.listConfigs(DEF_KEY);

    assertThat(list).hasSize(1);
    assertThat(list.get(0).getActivityId()).isEqualTo(ACT_ID);
    assertThat(list.get(0).getRoles()).isEqualTo("admin");
  }

  @Test
  void deleteConfigReturnsFalseWhenAbsent() {
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);
    assertThat(service.deleteConfig(DEF_KEY, ACT_ID)).isFalse();
    verify(nodeConfigMapper, never()).deleteById(any(Long.class));
  }

  @Test
  void deleteConfigRemovesWhenPresent() {
    FlowableNodeConfigEntity e = new FlowableNodeConfigEntity();
    e.setId(9L);
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(e);

    assertThat(service.deleteConfig(DEF_KEY, ACT_ID)).isTrue();
    verify(nodeConfigMapper).deleteById(9L);
  }

  @Test
  void validateRejectTargetRejectsUnknownNode() {
    String xml =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         targetNamespace="examples">
                <process id="p1">
                    <startEvent id="start"/>
                    <userTask id="approve" name="审批"/>
                    <endEvent id="end"/>
                </process>
            </definitions>
            """;
    service.validateRejectTarget(xml, "p1", "approve");
    assertThatThrownBy(() -> service.validateRejectTarget(xml, "p1", "no-such-node"))
        .isInstanceOf(BusinessException.class);
  }
}
