package com.yangyun.llmai.ai.skill;

import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.tool.ToolMeta;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 技能模块启动引导（与 {@code AgentBootstrap} / {@code McpClientManager} 同一套路）：
 *
 * <ol>
 *   <li>扫描 {@code llm.skills.roots} 与 classpath 目录，把技能灌进 {@link SkillRegistry}</li>
 *   <li>把技能工具（{@code load_skill} / {@code read_skill_file} /
 *       {@code skill__<name>}）注册进 {@link ToolFactory}，
 *       handler 直接转调 {@link SkillService}，因此大模型的 tool_call 走的是既有统一执行链路</li>
 * </ol>
 *
 * <p>技能工具一律 {@code sync=true}：它们只是本地文件读取，同步执行既快又能保证
 * 结果顺序稳定，不必进线程池。</p>
 *
 * <p>加载失败（目录不存在、SKILL.md 不合规）只记日志，不阻塞应用启动。</p>
 */
@Component
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class SkillBootstrap {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SkillBootstrap.class);

    private final SkillService skillService;
    private final ToolFactory toolFactory;

    /** 本组件注册进 ToolFactory 的工具名，reload 时用来清理已消失的技能工具 */
    private final Set<String> registeredToolNames = new LinkedHashSet<>();

    public SkillBootstrap(SkillService skillService, ToolFactory toolFactory) {
        this.skillService = skillService;
        this.toolFactory = toolFactory;
    }

    @PostConstruct
    public void bootstrap() {
        try {
            reload();
        } catch (Exception e) {
            // 技能是增强能力，出问题时不能拖垮主流程
            log.error("❌ 技能模块初始化失败（不影响其他功能继续启动）", e);
        }
    }

    /**
     * 重扫技能 + 同步技能工具（管理接口 {@code POST /api/admin/skills/reload} 调用）。
     *
     * @return 加载概况
     */
    public synchronized SkillRegistry.LoadSummary reload() {
        SkillRegistry.LoadSummary summary = skillService.reload();
        syncTools();
        return summary;
    }

    /** 让 ToolFactory 里的技能工具与当前注册表/配置保持一致 */
    private void syncTools() {
        List<ToolMeta> wanted = skillService.skillToolMetas();
        Set<String> wantedNames = new LinkedHashSet<>();
        wanted.forEach(meta -> wantedNames.add(meta.funcName()));

        // 技能被删除或 expose-mode 变更后，收回之前的工具注册
        registeredToolNames.stream()
                .filter(name -> !wantedNames.contains(name))
                .forEach(name -> {
                    toolFactory.remove(name);
                    log.info("🧹 移除技能工具注册: {}", name);
                });

        for (ToolMeta meta : wanted) {
            if (registeredToolNames.contains(meta.funcName())) {
                continue; // 已注册，避免重复告警日志
            }
            String toolName = meta.funcName();
            toolFactory.register(ToolDefinition.builder(toolName, meta.description())
                    .schema(meta.parametersSchema())
                    .allowedAgents(meta.allowedAgents())
                    .sync(true)
                    .handler(argsJson -> skillService.invokeTool(toolName, argsJson))
                    .build());
            registeredToolNames.add(toolName);
        }
        log.info("🧰 技能工具已注册进 ToolFactory: {}", registeredToolNames);
    }
}
