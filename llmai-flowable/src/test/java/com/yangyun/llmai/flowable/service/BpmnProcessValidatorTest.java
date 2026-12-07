package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** BpmnProcessValidator 单元测试：部署前校验会导致运行时卡死的流程结构。 */
class BpmnProcessValidatorTest {

  private final BpmnProcessValidator validator = new BpmnProcessValidator();

  /** 合法流程（并行汇聚每个入口来自不同前驱）校验通过。 */
  @Test
  void validParallelJoinPasses() {
    List<String> errors =
        validator.validate(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="examples">
                <process id="p" name="并行流程">
                    <startEvent id="start"/>
                    <sequenceFlow id="f0" sourceRef="start" targetRef="fork"/>
                    <parallelGateway id="fork"/>
                    <sequenceFlow id="f1" sourceRef="fork" targetRef="a"/>
                    <sequenceFlow id="f2" sourceRef="fork" targetRef="b"/>
                    <userTask id="a"/>
                    <userTask id="b"/>
                    <sequenceFlow id="f3" sourceRef="a" targetRef="join"/>
                    <sequenceFlow id="f4" sourceRef="b" targetRef="join"/>
                    <parallelGateway id="join"/>
                    <sequenceFlow id="f5" sourceRef="join" targetRef="end"/>
                    <endEvent id="end"/>
                </process>
            </definitions>
            """);
    assertThat(errors).isEmpty();
  }

  /** 排他网关多个出口指向同一并行汇聚点：拦截。 */
  @Test
  void exclusiveGatewayMultipleOutletsToSameJoinIsRejected() {
    List<String> errors =
        validator.validate(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="examples">
                <process id="p" name="并行流程">
                    <startEvent id="start"/>
                    <sequenceFlow id="f0" sourceRef="start" targetRef="fork"/>
                    <parallelGateway id="fork"/>
                    <sequenceFlow id="f1" sourceRef="fork" targetRef="a"/>
                    <sequenceFlow id="f2" sourceRef="fork" targetRef="b"/>
                    <userTask id="a"/>
                    <userTask id="b"/>
                    <sequenceFlow id="f3" sourceRef="a" targetRef="gw"/>
                    <sequenceFlow id="f4" sourceRef="b" targetRef="gw"/>
                    <exclusiveGateway id="gw"/>
                    <sequenceFlow id="f5" sourceRef="gw" targetRef="join" name="通过"/>
                    <sequenceFlow id="f6" sourceRef="gw" targetRef="join" name="驳回"/>
                    <parallelGateway id="join"/>
                    <sequenceFlow id="f7" sourceRef="join" targetRef="end"/>
                    <endEvent id="end"/>
                </process>
            </definitions>
            """);
    assertThat(errors).hasSize(1);
    assertThat(errors.get(0)).contains("并行汇聚", "排他网关");
  }

  /** 并行分支流向普通结束事件（而非汇聚点）：会导致汇聚卡死，拦截。 */
  @Test
  void parallelBranchWithPlainEndIsRejected() {
    List<String> errors =
        validator.validate(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="examples">
                <process id="p" name="并行流程">
                    <startEvent id="start"/>
                    <sequenceFlow id="f0" sourceRef="start" targetRef="fork"/>
                    <parallelGateway id="fork"/>
                    <sequenceFlow id="f1" sourceRef="fork" targetRef="a"/>
                    <sequenceFlow id="f2" sourceRef="fork" targetRef="b"/>
                    <userTask id="a"/>
                    <userTask id="b"/>
                    <sequenceFlow id="f3" sourceRef="a" targetRef="join"/>
                    <sequenceFlow id="f4" sourceRef="b" targetRef="earlyEnd"/>
                    <sequenceFlow id="f5" sourceRef="b" targetRef="join"/>
                    <parallelGateway id="join"/>
                    <sequenceFlow id="f6" sourceRef="join" targetRef="end"/>
                    <endEvent id="earlyEnd"/>
                    <endEvent id="end"/>
                </process>
            </definitions>
            """);
    assertThat(errors).anySatisfy(e -> assertThat(e).contains("提前结束", "earlyEnd"));
  }

  /** 并行分支用终止结束事件结束整个流程：是正确建模，不拦截。 */
  @Test
  void parallelBranchWithTerminateEndPasses() {
    List<String> errors =
        validator.validate(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="examples">
                <process id="p" name="并行流程">
                    <startEvent id="start"/>
                    <sequenceFlow id="f0" sourceRef="start" targetRef="fork"/>
                    <parallelGateway id="fork"/>
                    <sequenceFlow id="f1" sourceRef="fork" targetRef="a"/>
                    <sequenceFlow id="f2" sourceRef="fork" targetRef="b"/>
                    <userTask id="a"/>
                    <userTask id="b"/>
                    <sequenceFlow id="f3" sourceRef="a" targetRef="join"/>
                    <sequenceFlow id="f4" sourceRef="b" targetRef="earlyEnd"/>
                    <sequenceFlow id="f5" sourceRef="b" targetRef="join"/>
                    <parallelGateway id="join"/>
                    <sequenceFlow id="f6" sourceRef="join" targetRef="end"/>
                    <endEvent id="earlyEnd"><terminateEventDefinition/></endEvent>
                    <endEvent id="end"/>
                </process>
            </definitions>
            """);
    assertThat(errors).isEmpty();
  }
}
