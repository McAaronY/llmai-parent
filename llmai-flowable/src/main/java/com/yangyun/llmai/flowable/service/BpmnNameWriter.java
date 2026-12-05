package com.yangyun.llmai.flowable.service;

import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.Process;
import org.springframework.stereotype.Service;

/**
 * 部署时把前端传入的流程名称写入 BPMN 模型。
 *
 * <p>为什么需要它：Flowable 的 {@code ProcessDefinition.name} 取的是 BPMN 里 {@code <process name="...">}
 * 的值，而不是部署名称（deployment name）。前端在流程编辑器里只改「显示名称」时不会改 XML， 若只把名称写进 deployment，流程定义列表里的 name 仍是
 * null，前端就会看到空名称。
 */
@Slf4j
@Service
public class BpmnNameWriter {

  /**
   * 把流程名称写入指定流程定义节点，返回新的 BPMN XML。
   *
   * <p>名称为空、或 XML 里找不到该流程定义时原样返回，不阻断部署（名称属于展示信息，不影响流程语义）。
   *
   * @param xml BPMN XML
   * @param processKey 流程定义 key
   * @param processName 要写入的流程名称
   * @return 写入后的 XML；无需修改时返回入参原值
   */
  public String writeProcessName(String xml, String processKey, String processName) {
    if (xml == null || xml.isBlank() || processName == null || processName.isBlank()) {
      return xml;
    }
    String trimmedName = processName.trim();
    BpmnModel model = BpmnModelReader.parse(xml);
    Process process = model.getProcessById(processKey);
    if (process == null) {
      return xml;
    }
    if (trimmedName.equals(process.getName())) {
      return xml;
    }
    process.setName(trimmedName);
    log.info("部署时写入流程名称: key={} name={}", processKey, trimmedName);
    return BpmnModelReader.toXml(model);
  }
}
