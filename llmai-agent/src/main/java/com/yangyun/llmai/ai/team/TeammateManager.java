package com.yangyun.llmai.ai.team;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * 队友管理器
 * <p>
 * 对应 learn-claude-code s13: Agent Teams
 * 管理多个持久化队友，支持：
 * - spawn: 创建新队友
 * - send/broadcast: 消息投递
 * - claim_task: 原子认领任务
 * - Worktree 隔离工作目录
 * - IDLE 轮询收件箱 + 就绪任务
 */
public class TeammateManager {

    private static final Logger log = LoggerFactory.getLogger(TeammateManager.class);

    private final TeamProperties properties;
    private final AgentRegistry agentRegistry;
    private final ObjectProvider<LlmChatClient> chatClientProvider;
    private final ToolFactory toolFactory;
    private final MessageBus messageBus;
    private final ObjectMapper objectMapper;

    private final Map<String, Teammate> teammates = new ConcurrentHashMap<>();
    private final Map<String, Thread> teammateThreads = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Path teamDir;
    private final Path worktreeBase;
    private final AtomicBoolean running = new AtomicBoolean(false);

    // 静态引用用于 FileMessageBus 广播
    private static TeammateManager staticInstance;

    @Autowired
    public TeammateManager(TeamProperties properties,
                           AgentRegistry agentRegistry,
                           @Lazy ObjectProvider<LlmChatClient> chatClientProvider,
                           ToolFactory toolFactory,
                           MessageBus messageBus,
                           ObjectMapper objectMapper) {
        this.properties = properties;
        this.agentRegistry = agentRegistry;
        this.chatClientProvider = chatClientProvider;
        this.toolFactory = toolFactory;
        this.messageBus = messageBus;
        this.objectMapper = objectMapper;
        this.teamDir = Paths.get(properties.getTeamDir()).toAbsolutePath();
        this.worktreeBase = Paths.get(properties.getWorktreeBase()).toAbsolutePath();
        staticInstance = this;
    }

    private LlmChatClient getChatClient() {
        return chatClientProvider.getIfAvailable();
    }

    public void start() {
        if (!properties.isEnabled()) {
            log.info("⚠️ Team 功能已禁用");
            return;
        }
        if (running.compareAndSet(false, true)) {
            loadPersistedTeammates();
            startIdleChecker();
            log.info("🤝 TeammateManager 启动完成");
        }
    }

    public void stop() {
        if (running.compareAndSet(true, false)) {
            scheduler.shutdown();
            // 关闭所有队友线程
            for (Map.Entry<String, Thread> entry : teammateThreads.entrySet()) {
                String name = entry.getKey();
                Thread thread = entry.getValue();
                shutdown(name);
                try {
                    thread.join(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            teammateThreads.clear();
            log.info("🤝 TeammateManager 已停止");
        }
    }

    /**
     * 创建新队友
     *
     * @param name     队友名称（唯一）
     * @param role     角色描述（如 "code-reviewer", "tester", "researcher"）
     * @param prompt   初始任务提示词
     * @return 队友名称
     */
    public String spawn(String name, String role, String prompt) {
        if (teammates.containsKey(name)) {
            throw new IllegalStateException("队友已存在: " + name);
        }

        // 创建 worktree 目录
        Path worktreePath = worktreeBase.resolve(name);
        try {
            Files.createDirectories(worktreePath);
            // 尝试初始化 git worktree（如果在 git 仓库中）
            initWorktreeIfGitRepo(name, worktreePath);
        } catch (Exception e) {
            log.warn("创建 worktree 失败，使用普通目录: {}", e.getMessage());
        }

        Teammate teammate = Teammate.create(name, role, worktreePath.toString());
        teammates.put(name, teammate);
        persistTeammate(teammate);

        // 启动队友循环线程
        Thread thread = new Thread(() -> runTeammateLoop(teammate, prompt), "teammate-" + name);
        thread.setDaemon(true);
        thread.start();
        teammateThreads.put(name, thread);

        log.info("🤝 生成队友: {} ({}) worktree={}", name, role, worktreePath);
        return name;
    }

    /**
     * 关闭队友
     */
    public void shutdown(String name) {
        Teammate teammate = teammates.get(name);
        if (teammate == null) {
            return;
        }
        teammates.put(name, teammate.withStatus(TeammateStatus.SHUTDOWN));
        persistTeammate(teammates.get(name));
        log.info("🤝 队友关闭: {}", name);
    }

    /**
     * 广播消息
     */
    public void broadcast(String from, String content) {
        messageBus.broadcast(from, content);
    }

    /**
     * 发送消息给指定队友
     */
    public void send(String from, String to, String content) {
        messageBus.send(from, to, content);
    }

    /**
     * 列出所有队友
     */
    public List<Teammate> listAll() {
        return new ArrayList<>(teammates.values());
    }

    /**
     * 获取指定队友
     */
    public Optional<Teammate> get(String name) {
        return Optional.ofNullable(teammates.get(name));
    }

    /**
     * 队友主循环
     */
    private void runTeammateLoop(Teammate initialTeammate, String initialPrompt) {
        String name = initialTeammate.name();
        String role = initialTeammate.role();
        Path worktree = Paths.get(initialTeammate.worktreePath());

        try {
            // 构建队友专用 Agent
            Agent teammateAgent = buildTeammateAgent(name, role);

            // 处理初始任务
            if (initialPrompt != null && !initialPrompt.isBlank()) {
                teammates.put(name, teammates.get(name).withStatus(TeammateStatus.WORK).touch());
                processTask(teammateAgent, initialPrompt, worktree);
            }

            // 进入 IDLE 阶段：轮询收件箱 + 就绪任务
            teammates.put(name, teammates.get(name).withStatus(TeammateStatus.IDLE).touch());

            while (running.get() && getTeammateStatus(name) != TeammateStatus.SHUTDOWN) {
                try {
                    // 1. 轮询收件箱
                    List<MessageBus.Message> messages = messageBus.pollInbox(name);
                    for (MessageBus.Message msg : messages) {
                        if (getTeammateStatus(name) == TeammateStatus.SHUTDOWN) break;
                        teammates.put(name, teammates.get(name).withStatus(TeammateStatus.WORK).touch());
                        processMessage(teammateAgent, msg, worktree);
                    }

                    // 2. 检查是否有可认领的任务（来自 TaskSystem）
                    // TODO: 集成 TaskService.claim()

                    // 3. 空闲等待
                    if (getTeammateStatus(name) == TeammateStatus.IDLE) {
                        Thread.sleep(properties.getPollInterval() * 1000L);
                    }

                    // 4. 检查空闲超时
                    Teammate current = teammates.get(name);
                    if (current != null && current.status() == TeammateStatus.IDLE) {
                        long idleMs = System.currentTimeMillis() - current.lastActiveAt();
                        if (idleMs > properties.getIdleTimeout() * 1000L) {
                            log.info("🤝 队友 {} 空闲超时，自动关闭", name);
                            shutdown(name);
                            break;
                        }
                    }

                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    log.error("🤝 队友 {} 循环异常: {}", name, e.getMessage(), e);
                    try {
                        Thread.sleep(5000); // 错误后等待
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        } finally {
            teammateThreads.remove(name);
            log.info("🤝 队友 {} 循环结束", name);
        }
    }

    /**
     * 处理接收到的消息
     */
    private void processMessage(Agent agent, MessageBus.Message msg, Path worktree) {
        String content = String.format("收到来自 %s 的消息：\n%s", msg.from(), msg.content());
        processTask(agent, content, worktree);
    }

    /**
     * 执行任务
     */
    private void processTask(Agent agent, String prompt, Path worktree) {
        LlmChatClient chatClient = getChatClient();
        if (chatClient == null) {
            log.warn("🤝 队友 {} LlmChatClient 不可用，跳过任务执行", agent.getName());
            return;
        }
        try {
            // 切换到 worktree 目录执行
            Path oldDir = Paths.get(".").toAbsolutePath();
            try {
                // 注意：Java 无法直接切换当前进程的工作目录
                // 这里通过在 prompt 中注入工作目录信息，让工具使用相对路径
                String enrichedPrompt = prompt + "\n\n[工作目录: " + worktree.toAbsolutePath() + "]";
                chatClient.runWithToolsResult(agent, enrichedPrompt, "team-" + agent.getName() + "-" + System.currentTimeMillis());
            } finally {
                // 工作目录由工具内部处理
            }
        } catch (Exception e) {
            log.error("🤝 队友任务执行失败: {}", e.getMessage(), e);
        } finally {
            // 任务完成后回到 IDLE
            Teammate current = teammates.get(agent.getName());
            if (current != null && current.status() == TeammateStatus.WORK) {
                teammates.put(agent.getName(), current.withStatus(TeammateStatus.IDLE).touch());
            }
        }
    }

    /**
     * 构建队友专用 Agent
     */
    private Agent buildTeammateAgent(String name, String role) {
        String systemPrompt = String.format("""
                你是团队中的一员：%s
                角色：%s
                
                你拥有以下能力：
                - 使用工具完成任务
                - 通过 send_message 与其他队友通信
                - 通过 claim_task 认领任务
                - 完成任务后自动回到待命状态
                
                工作原则：
                1. 收到任务立即执行，执行中状态为 WORK
                2. 任务完成或无任务时状态为 IDLE，轮询收件箱
                3. 遇到阻塞或需要协作时，主动发送消息给其他队友
                4. 保持专注，不做与当前任务无关的事情
                """, name, role);

        // 从现有 Agent 复制工具列表，或使用默认工具集
        Agent baseAgent = agentRegistry.get("chatAgent").orElse(null);
        List<String> tools = baseAgent != null ? baseAgent.getTools() : List.of();

        return Agent.builder(name)
                .description(role)
                .systemPrompt(systemPrompt)
                .tools(tools)
                .build();
    }

    /**
     * 尝试初始化 git worktree
     */
    private void initWorktreeIfGitRepo(String name, Path worktreePath) throws IOException, InterruptedException {
        // 检查是否在 git 仓库中
        Path gitDir = Paths.get(".").toAbsolutePath().resolve(".git");
        if (Files.exists(gitDir)) {
            ProcessBuilder pb = new ProcessBuilder("git", "worktree", "add", "-f", worktreePath.toString(), "HEAD");
            pb.inheritIO();
            Process process = pb.start();
            int exitCode = process.waitFor();
            if (exitCode == 0) {
                log.info("🤝 Git worktree 创建成功: {} -> {}", name, worktreePath);
            } else {
                log.warn("Git worktree 创建失败，exitCode={}", exitCode);
            }
        }
    }

    /**
     * 获取队友状态
     */
    private TeammateStatus getTeammateStatus(String name) {
        Teammate t = teammates.get(name);
        return t != null ? t.status() : TeammateStatus.SHUTDOWN;
    }

    /**
     * 持久化队友信息
     */
    private void persistTeammate(Teammate teammate) {
        try {
            Files.createDirectories(teamDir);
            Path file = teamDir.resolve(teammate.name() + ".json");
            String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(teammate);
            Files.writeString(file, json);
        } catch (IOException e) {
            log.error("持久化队友失败: {}", teammate.name(), e);
        }
    }

    /**
     * 加载持久化的队友
     */
    private void loadPersistedTeammates() {
        try {
            if (!Files.exists(teamDir)) {
                return;
            }
            Files.list(teamDir)
                    .filter(p -> p.toString().endsWith(".json"))
                    .forEach(p -> {
                        try {
                            Teammate teammate = objectMapper.readValue(p.toFile(), Teammate.class);
                            teammates.put(teammate.name(), teammate);
                            log.info("🤝 恢复队友: {}", teammate.name());
                        } catch (IOException e) {
                            log.error("加载队友失败: {}", p, e);
                        }
                    });
        } catch (IOException e) {
            log.error("加载队友列表失败", e);
        }
    }

    /**
     * 启动空闲检查器
     */
    private void startIdleChecker() {
        scheduler.scheduleAtFixedRate(() -> {
            if (!running.get()) return;
            long now = System.currentTimeMillis();
            for (Map.Entry<String, Teammate> entry : teammates.entrySet()) {
                Teammate t = entry.getValue();
                if (t.status() == TeammateStatus.IDLE) {
                    long idleMs = now - t.lastActiveAt();
                    if (idleMs > properties.getIdleTimeout() * 1000L) {
                        log.info("🤝 队友 {} 空闲超时 ({}s)，标记为 SHUTDOWN", t.name(), properties.getIdleTimeout());
                        teammates.put(t.name(), t.withStatus(TeammateStatus.SHUTDOWN));
                        persistTeammate(teammates.get(t.name()));
                    }
                }
            }
        }, properties.getIdleTimeout(), properties.getIdleTimeout(), TimeUnit.SECONDS);
    }

    // 静态方法供 FileMessageBus 使用
    public static List<Teammate> getAllTeammatesStatic() {
        if (staticInstance != null) {
            return new ArrayList<>(staticInstance.teammates.values());
        }
        return Collections.emptyList();
    }
}