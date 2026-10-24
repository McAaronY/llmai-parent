package com.yangyun.llmai.ai.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 任务服务：持久化任务管理，支持依赖图和认领机制
 * <p>
 * 每个任务存储为 JSON 文件（.tasks/task_{id}.json），支持并发安全访问。
 */
@Component
public class TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);
    private static final Path TASKS_DIR = Paths.get(".tasks");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AtomicInteger idGenerator = new AtomicInteger(0);
    private final Map<Integer, TaskRecord> tasks = new ConcurrentHashMap<>();

    public TaskService() {
        try {
            Files.createDirectories(TASKS_DIR);
            loadAllTasks();
            if (!tasks.isEmpty()) {
                idGenerator.set(tasks.keySet().stream().max(Integer::compareTo).orElse(0));
                log.info("📋 任务服务初始化完成: 已加载 {} 个任务", tasks.size());
            }
        } catch (IOException e) {
            log.error("❌ 初始化任务目录失败: {}", e.getMessage());
        }
    }

    /**
     * 创建新任务
     */
    public TaskRecord create(String subject, String description, String createdBy) {
        int id = idGenerator.incrementAndGet();
        TaskRecord record = new TaskRecord(
                id, subject, description, TaskStatus.PENDING, null, List.of(), createdBy,
                System.currentTimeMillis(), System.currentTimeMillis()
        );
        tasks.put(id, record);
        saveTask(record);
        log.info("➕ 创建任务: id={}, subject={}", id, subject);
        return record;
    }

    /**
     * 获取任务
     */
    public TaskRecord get(int id) {
        return tasks.get(id);
    }

    /**
     * 更新任务状态和依赖
     */
    public TaskRecord update(int id, TaskStatus status, List<Integer> addBlockedBy, List<Integer> removeBlockedBy) {
        TaskRecord record = tasks.get(id);
        if (record == null) return null;

        List<Integer> newBlockedBy = new ArrayList<>(record.blockedBy());
        if (addBlockedBy != null) newBlockedBy.addAll(addBlockedBy);
        if (removeBlockedBy != null) newBlockedBy.removeAll(removeBlockedBy);
        newBlockedBy = newBlockedBy.stream().distinct().toList();

        TaskRecord updated = new TaskRecord(
                id, record.subject(), record.description(), status, record.owner(),
                newBlockedBy, record.createdBy(), record.createdAt(), System.currentTimeMillis()
        );
        tasks.put(id, updated);
        saveTask(updated);

        // 如果标记为完成，自动解除下游依赖
        if (status == TaskStatus.COMPLETED) {
            releaseDownstreamDependencies(id);
        }

        log.info("📝 更新任务: id={}, status={}", id, status);
        return updated;
    }

    /**
     * 原子认领任务
     */
    public TaskRecord claim(int id, String owner) {
        TaskRecord record = tasks.get(id);
        if (record == null || record.status() != TaskStatus.PENDING) {
            return null;
        }
        TaskRecord claimed = record.withStatus(TaskStatus.IN_PROGRESS).withOwner(owner);
        tasks.put(id, claimed);
        saveTask(claimed);
        log.info("✅ 认领任务: id={}, owner={}", id, owner);
        return claimed;
    }

    /**
     * 列出所有任务
     */
    public List<TaskRecord> listAll() {
        return List.copyOf(tasks.values()).stream()
                .sorted(Comparator.comparingInt(TaskRecord::id))
                .toList();
    }

    /**
     * 列出指定状态的任务
     */
    public List<TaskRecord> listByStatus(TaskStatus status) {
        return tasks.values().stream()
                .filter(t -> t.status() == status)
                .toList();
    }

    /**
     * 删除任务
     */
    public boolean delete(int id) {
        TaskRecord record = tasks.remove(id);
        if (record != null) {
            deleteTaskFile(id);
            log.info("🗑️ 删除任务: id={}", id);
            return true;
        }
        return false;
    }

    // ===== 内部方法 =====

    private void saveTask(TaskRecord record) {
        try {
            Path file = TASKS_DIR.resolve("task_" + record.id() + ".json");
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), record);
        } catch (IOException e) {
            log.error("❌ 保存任务失败: id={}, error={}", record.id(), e.getMessage());
        }
    }

    private void deleteTaskFile(int id) {
        try {
            Files.deleteIfExists(TASKS_DIR.resolve("task_" + id + ".json"));
        } catch (IOException e) {
            log.warn("⚠️ 删除任务文件失败: id={}, error={}", id, e.getMessage());
        }
    }

    private void loadAllTasks() {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(TASKS_DIR, "task_*.json")) {
            for (Path file : stream) {
                try {
                    TaskRecord record = MAPPER.readValue(file.toFile(), TaskRecord.class);
                    tasks.put(record.id(), record);
                } catch (IOException e) {
                    log.warn("⚠️ 加载任务失败: file={}, error={}", file.getFileName(), e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("⚠️ 扫描任务目录失败: {}", e.getMessage());
        }
    }

    private void releaseDownstreamDependencies(int completedTaskId) {
        for (TaskRecord task : tasks.values()) {
            if (task.blockedBy().contains(completedTaskId)) {
                List<Integer> newBlocked = task.blockedBy().stream()
                        .filter(id -> id != completedTaskId)
                        .toList();
                if (newBlocked.size() < task.blockedBy().size()) {
                    // 有依赖被解除，更新任务
                    TaskRecord updated = new TaskRecord(
                            task.id(), task.subject(), task.description(), task.status(),
                            task.owner(), newBlocked, task.createdBy(), task.createdAt(),
                            System.currentTimeMillis()
                    );
                    tasks.put(task.id(), updated);
                    saveTask(updated);
                    log.debug("🔓 解除依赖: task={}, 移除对 task_{}.json 的依赖", task.id(), completedTaskId);
                }
            }
        }
    }
}
