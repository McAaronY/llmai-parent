package com.yangyun.app.controller;

import com.yangyun.llmai.ai.skill.Skill;
import com.yangyun.llmai.ai.skill.SkillBootstrap;
import com.yangyun.llmai.ai.skill.SkillFileReader;
import com.yangyun.llmai.ai.skill.SkillProperties;
import com.yangyun.llmai.ai.skill.SkillReadException;
import com.yangyun.llmai.ai.skill.SkillRegistry;
import com.yangyun.llmai.ai.skill.SkillService;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 技能（Skills）管理接口，落在 {@code /api/admin/skills/**}（{@code SecurityConfig} 强制 ADMIN）。
 *
 * <p>对应官方 Agent Skills 协议的三层披露，排查时按顺序看：</p>
 * <ol>
 *   <li>{@code GET /status} —— 扫了哪些来源、加载了几个、哪些 SKILL.md 不合规</li>
 *   <li>{@code GET /} 与 {@code GET /{name}} —— 第 1 层目录 / 第 2 层正文</li>
 *   <li>{@code GET /{name}/file} —— 第 3 层附属文件</li>
 *   <li>{@code GET /prompt} —— 实际注入给某个 Agent 的 system 文本（提示词长什么样）</li>
 *   <li>{@code POST /reload} —— 改完 SKILL.md 不重启热加载</li>
 * </ol>
 *
 * <p>响应统一走 {@link Resp}（{@code code}/{@code message}/{@code data} 三段式）。</p>
 */
@RestController
@RequestMapping("/api/admin/skills")
@Tag(name = "AI 技能管理", description = "Skills 加载状态 / 内容查看 / 热重载（需 ADMIN）")
public class SkillAdminController {

    private static final Logger log = LoggerFactory.getLogger(SkillAdminController.class);

    private final SkillService skillService;
    private final SkillRegistry skillRegistry;
    private final SkillProperties skillProperties;
    private final SkillFileReader skillFileReader;
    private final SkillBootstrap skillBootstrap;

    public SkillAdminController(SkillService skillService, SkillRegistry skillRegistry,
                                SkillProperties skillProperties, SkillFileReader skillFileReader,
                                SkillBootstrap skillBootstrap) {
        this.skillService = skillService;
        this.skillRegistry = skillRegistry;
        this.skillProperties = skillProperties;
        this.skillFileReader = skillFileReader;
        this.skillBootstrap = skillBootstrap;
    }

    @GetMapping
    @Operation(summary = "列出已加载的技能（第 1 层元数据）")
    public Result<List<SkillView>> list(
            @Parameter(description = "只看某个 Agent 可见的技能；留空 = 全部")
            @RequestParam(required = false) String agent) {
        List<Skill> skills = (agent == null || agent.isBlank())
                ? skillRegistry.list()
                : skillService.availableFor(agent);
        return Resp.ok(skills.stream().map(SkillView::of).toList());
    }

    @GetMapping("/{name}")
    @Operation(summary = "查看技能详情（含 SKILL.md 正文）")
    public Result<SkillDetail> detail(@PathVariable String name) {
        return skillRegistry.get(name)
                .map(skill -> Resp.ok(SkillDetail.of(skill)))
                .orElseGet(() -> Resp.err(404, "未找到技能: " + name + "，可用: " + skillRegistry.names()));
    }

    @GetMapping("/{name}/file")
    @Operation(summary = "读取技能目录内的附属文件（references/scripts/assets）")
    public Result<SkillFile> file(@PathVariable String name,
                                  @Parameter(description = "技能目录内的相对路径，如 references/checklist.md")
                                  @RequestParam String path) {
        Skill skill = skillRegistry.get(name).orElse(null);
        if (skill == null) {
            return Resp.err(404, "未找到技能: " + name);
        }
        try {
            return Resp.ok(new SkillFile(name, path, skillFileReader.read(skill, path)));
        } catch (SkillReadException e) {
            return Resp.err(400, e.getMessage());
        }
    }

    @GetMapping("/prompt")
    @Operation(summary = "预览注入给指定 Agent 的技能提示词（system 消息内容）")
    public Result<String> promptPreview(@RequestParam(defaultValue = "chatAgent") String agent) {
        String block = skillService.systemPromptBlock(agent);
        return block == null
                ? Resp.err(404, "Agent[" + agent + "] 当前没有可用技能（检查 llm.skills 配置与技能 agents 绑定）")
                : Resp.ok(block);
    }

    @GetMapping("/status")
    @Operation(summary = "技能模块状态：来源、数量、告警、失败明细")
    public Result<SkillStatus> status() {
        SkillRegistry.LoadSummary summary = skillRegistry.lastSummary();
        return Resp.ok(new SkillStatus(
                skillProperties.isEnabled(),
                summary.loaded(),
                skillRegistry.names(),
                summary.sources(),
                skillProperties.getExposeMode().name(),
                skillProperties.getAgents(),
                skillProperties.getAutoLoad(),
                summary.warnings(),
                summary.errors(),
                String.valueOf(summary.loadedAt())));
    }

    @PostMapping("/reload")
    @Operation(summary = "热重载：重扫 roots/classpath 并同步技能工具注册")
    public Result<SkillStatus> reload() {
        SkillRegistry.LoadSummary summary = skillBootstrap.reload();
        log.info("🧰 技能热重载完成: {} 个技能 {}", summary.loaded(), skillRegistry.names());
        return status();
    }

    // ==================== 响应视图 ====================

    /** 第 1 层：技能元数据 */
    public record SkillView(String name,
                            String description,
                            String version,
                            String license,
                            List<String> allowedTools,
                            List<String> agents,
                            boolean autoLoad,
                            int bodyChars,
                            List<String> resources,
                            String sourcePath) {

        static SkillView of(Skill skill) {
            return new SkillView(skill.name(), skill.description(), skill.version(), skill.license(),
                    skill.allowedTools(), skill.agents(), skill.autoLoad(), skill.bodyChars(),
                    skill.resources(), skill.sourcePath());
        }
    }

    /** 第 2 层：元数据 + SKILL.md 正文 */
    public record SkillDetail(SkillView meta, String instructions) {

        static SkillDetail of(Skill skill) {
            return new SkillDetail(SkillView.of(skill), skill.instructions());
        }
    }

    /** 第 3 层：附属文件内容 */
    public record SkillFile(String skill, String path, String content) {
    }

    /** 加载状态 */
    public record SkillStatus(boolean enabled,
                              int loaded,
                              List<String> skillNames,
                              List<String> sources,
                              String exposeMode,
                              List<String> enabledAgents,
                              List<String> autoLoad,
                              List<String> warnings,
                              List<String> errors,
                              String loadedAt) {
    }
}
