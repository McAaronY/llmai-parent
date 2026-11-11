package com.yangyun.llmai.flowable.controller;

import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.flowable.service.FlowableService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/flowable")
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class FlowableController {

    @Autowired
    private FlowableService flowableService;

    // Deploy process (for demo, hardcoded simple BPMN)
    @PostMapping("/deploy-demo")
    public Result<Deployment> deployDemoProcess() {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="examples">
                    <process id="demoProcess" name="Demo Process">
                        <startEvent id="start"/>
                        <sequenceFlow id="flow1" sourceRef="start" targetRef="end"/>
                        <endEvent id="end"/>
                    </process>
                </definitions>
                """;
        Deployment deployment = flowableService.deployProcess("demoProcess", bpmn);
        return Resp.ok(deployment);
    }

    @PostMapping("/start/{processKey}")
    public Result<ProcessInstance> startProcess(@PathVariable String processKey) {
        ProcessInstance pi = flowableService.startProcess(processKey);
        return Resp.ok(pi);
    }

    @GetMapping("/tasks")
    public Result<List<Task>> getTasks(@RequestParam String assignee) {
        List<Task> tasks = flowableService.getTasks(assignee);
        return Resp.ok(tasks);
    }

    @PostMapping("/complete/{taskId}")
    public Result<Void> completeTask(@PathVariable String taskId) {
        flowableService.completeTask(taskId);
        return Resp.okMsg("Task completed");
    }
}
