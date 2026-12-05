package com.yangyun.llmai.flowable.service;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.flowable.bpmn.converter.BpmnXMLConverter;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.Process;
import org.flowable.common.engine.api.io.InputStreamProvider;

/**
 * BPMN 模型读取工具：从 BPMN XML 提取流程定义信息。
 *
 * <p>用于部署时确定 processKey（用户未显式指定时取 XML 内第一个流程），以及给节点配置回填节点名称。
 */
final class BpmnModelReader {

  private static final BpmnXMLConverter CONVERTER = new BpmnXMLConverter();

  private BpmnModelReader() {}

  /** 解析 BPMN XML 为 BpmnModel。 */
  static BpmnModel parse(String xml) {
    InputStreamProvider provider =
        () -> new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
    return CONVERTER.convertToBpmnModel(provider, true, true);
  }

  /** BpmnModel 回写为 BPMN XML（保留 BPMNDiagram 图形段）。 */
  static String toXml(BpmnModel model) {
    return new String(
        CONVERTER.convertToXML(model, StandardCharsets.UTF_8.name()), StandardCharsets.UTF_8);
  }

  /** 取第一个流程定义的 key；无流程时返回 null。 */
  static String firstProcessKey(String xml) {
    Process process = firstProcess(parse(xml));
    return process == null ? null : process.getId();
  }

  /** 取第一个流程定义；无流程时返回 null。 */
  static Process firstProcess(BpmnModel model) {
    if (model == null || model.getProcesses().isEmpty()) {
      return null;
    }
    return model.getProcesses().get(0);
  }

  /** 取指定流程下节点名称；找不到返回 null。 */
  static String findActivityName(String xml, String processKey, String activityId) {
    BpmnModel model = parse(xml);
    Process process = model.getProcessById(processKey);
    if (process == null) {
      return null;
    }
    org.flowable.bpmn.model.FlowElement element = process.getFlowElement(activityId, true);
    return element == null ? null : element.getName();
  }
}
