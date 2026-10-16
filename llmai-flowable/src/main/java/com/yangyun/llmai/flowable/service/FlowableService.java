package com.yangyun.llmai.flowable.service;

import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;

import java.util.List;

public class FlowableService {

    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final TaskService taskService;

    public FlowableService(RepositoryService repositoryService,
                           RuntimeService runtimeService,
                           TaskService taskService) {
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
        this.taskService = taskService;
    }

    // Deploy a process definition from BPMN XML string
    public Deployment deployProcess(String processId, String bpmnXml) {
        return repositoryService.createDeployment()
                .name(processId)
                .addString(processId + ".bpmn20.xml", bpmnXml)
                .deploy();
    }

    // Start a process instance by key
    public ProcessInstance startProcess(String processKey) {
        return runtimeService.startProcessInstanceByKey(processKey);
    }

    // Get list of tasks for a given assignee
    public List<Task> getTasks(String assignee) {
        return taskService.createTaskQuery()
                .taskAssignee(assignee)
                .list();
    }

    // Complete a task
    public void completeTask(String taskId) {
        taskService.complete(taskId);
    }
}
