package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.Process;
import org.junit.jupiter.api.Test;

/** BpmnModelReader 单元测试：BPMN XML 解析（纯 POJO，无 mock）。 */
class BpmnModelReaderTest {

  private static final String BPMN =
      """
          <?xml version="1.0" encoding="UTF-8"?>
          <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                       xmlns:flowable="http://flowable.org/bpmn"
                       targetNamespace="examples">
              <process id="leaveRequest" name="请假流程">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="approve"/>
                  <userTask id="approve" name="主管审批"/>
                  <sequenceFlow id="f2" sourceRef="approve" targetRef="end"/>
                  <endEvent id="end"/>
              </process>
          </definitions>
          """;

  @Test
  void parseExtractsProcessKeyAndName() {
    BpmnModel model = BpmnModelReader.parse(BPMN);
    Process process = BpmnModelReader.firstProcess(model);
    assertThat(process).isNotNull();
    assertThat(process.getId()).isEqualTo("leaveRequest");
    assertThat(process.getName()).isEqualTo("请假流程");
  }

  @Test
  void firstProcessKeyReadsFromXml() {
    assertThat(BpmnModelReader.firstProcessKey(BPMN)).isEqualTo("leaveRequest");
  }

  @Test
  void findActivityNameReturnsTaskName() {
    assertThat(BpmnModelReader.findActivityName(BPMN, "leaveRequest", "approve")).isEqualTo("主管审批");
  }

  @Test
  void findActivityNameReturnsNullForUnknownNode() {
    assertThat(BpmnModelReader.findActivityName(BPMN, "leaveRequest", "not-exist")).isNull();
    assertThat(BpmnModelReader.findActivityName(BPMN, "wrongProcess", "approve")).isNull();
  }

  @Test
  void invalidXmlThrows() {
    assertThatThrownBy(() -> BpmnModelReader.parse("<definitions></broken"))
        .isInstanceOf(Exception.class);
  }

  @Test
  void xmlWithoutProcessReturnsNullKey() {
    String noProcess =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="x"/>
            """;
    assertThat(BpmnModelReader.firstProcessKey(noProcess)).isNull();
  }
}
