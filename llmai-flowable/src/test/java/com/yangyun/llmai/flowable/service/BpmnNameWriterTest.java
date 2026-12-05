package com.yangyun.llmai.flowable.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * BpmnNameWriter 单元测试：部署时把前端传入的流程名称写入 BPMN 的 process name。
 *
 * <p>覆盖点：正常写入、名称为空跳过、名称相同不重复转换、XML 里无该流程 key 时原样返回。
 */
class BpmnNameWriterTest {

  private static final String PROCESS_KEY = "leaveRequest";

  private final BpmnNameWriter writer = new BpmnNameWriter();

  private static String bpmn(String processName) {
    return
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                     xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                     targetNamespace="http://flowable.org/bpmn">
          <process id="%s" name="%s" isExecutable="true">
            <startEvent id="start" />
          </process>
        </definitions>
        """
        .formatted(PROCESS_KEY, processName);
  }

  @Test
  @DisplayName("写入流程名称后 <process name> 变为新值")
  void writesProcessName() {
    String result = writer.writeProcessName(bpmn("旧名称"), PROCESS_KEY, "请假申请");

    assertTrue(result.contains("name=\"请假申请\""), "结果应包含新名称: " + result);
    assertTrue(!result.contains("旧名称"), "旧名称应被替换");
  }

  @Test
  @DisplayName("名称为空时原样返回，不做转换")
  void skipsBlankName() {
    String xml = bpmn("旧名称");

    assertSame(xml, writer.writeProcessName(xml, PROCESS_KEY, null));
    assertSame(xml, writer.writeProcessName(xml, PROCESS_KEY, "   "));
  }

  @Test
  @DisplayName("XML 为空时原样返回")
  void skipsBlankXml() {
    assertSame(null, writer.writeProcessName(null, PROCESS_KEY, "请假申请"));
    String blank = "  ";
    assertSame(blank, writer.writeProcessName(blank, PROCESS_KEY, "请假申请"));
  }

  @Test
  @DisplayName("名称与现有值相同时原样返回，避免无意义转换")
  void skipsSameName() {
    String xml = bpmn("请假申请");

    assertSame(xml, writer.writeProcessName(xml, PROCESS_KEY, "请假申请"));
  }

  @Test
  @DisplayName("XML 中找不到该流程 key 时原样返回")
  void skipsUnknownProcessKey() {
    String xml = bpmn("旧名称");

    assertSame(xml, writer.writeProcessName(xml, "otherKey", "请假申请"));
  }

  @Test
  @DisplayName("名称首尾空格被裁剪")
  void trimsName() {
    String result = writer.writeProcessName(bpmn("旧名称"), PROCESS_KEY, "  请假申请  ");

    assertTrue(result.contains("name=\"请假申请\""));
  }

  @Test
  @DisplayName("写入后仍可被解析回 BpmnModel，流程定义与节点保留")
  void resultIsParsable() {
    String result = writer.writeProcessName(bpmn("旧名称"), PROCESS_KEY, "请假申请");

    var model = BpmnModelReader.parse(result);
    var process = model.getProcessById(PROCESS_KEY);
    assertEquals("请假申请", process.getName());
    assertEquals(1, process.getFlowElements().size());
  }
}
