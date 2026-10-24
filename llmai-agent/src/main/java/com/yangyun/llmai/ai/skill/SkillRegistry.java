package com.yangyun.llmai.ai.skill;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 技能注册中心：技能名 -> {@link Skill} 的进程内仓库。
 *
 * <p>与 {@code AgentRegistry} / {@code ToolFactory} 同一定位：
 * 启动时由 {@link SkillBootstrap} 批量灌入，运行期可通过管理接口热重载。</p>
 */
@Component
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class SkillRegistry {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SkillRegistry.class);

    private final Map<String, Skill> skills = new ConcurrentHashMap<>();

    /** 最近一次加载概况，供 /api/admin/skills/status 查看 */
    private volatile LoadSummary lastSummary = LoadSummary.empty();

    /** 全量替换（重载场景） */
    public synchronized void reloadAll(Collection<Skill> newSkills) {
        skills.clear();
        (newSkills == null ? List.<Skill>of() : newSkills).forEach(skill -> skills.put(skill.name(), skill));
        log.info("🧰 技能注册中心已重载，当前技能: {}", names());
    }

    /** 注册或覆盖单个技能 */
    public Skill register(Skill skill) {
        Skill old = skills.put(skill.name(), skill);
        if (old != null) {
            log.warn("⚠️ 技能 {} 已存在，执行覆盖注册（旧来源={} 新来源={}）",
                    skill.name(), old.sourcePath(), skill.sourcePath());
        }
        return skill;
    }

    public Optional<Skill> get(String name) {
        return Optional.ofNullable(name == null ? null : skills.get(name.trim()));
    }

    /** 取技能，取不到抛异常（工具执行路径用，异常文案直接回给大模型） */
    public Skill require(String name) {
        return get(name).orElseThrow(() -> new IllegalArgumentException(
                "未找到技能: " + name + "，可用技能: " + names()));
    }

    public boolean remove(String name) {
        return skills.remove(name) != null;
    }

    public List<Skill> list() {
        return skills.values().stream().sorted(Comparator.comparing(Skill::name)).toList();
    }

    public List<String> names() {
        return list().stream().map(Skill::name).toList();
    }

    public int size() {
        return skills.size();
    }

    public boolean isEmpty() {
        return skills.isEmpty();
    }

    public LoadSummary lastSummary() {
        return lastSummary;
    }

    public void recordSummary(LoadSummary summary) {
        this.lastSummary = summary == null ? LoadSummary.empty() : summary;
    }

    /**
     * 一次加载的结果概况。
     *
     * @param loadedAt 加载时间
     * @param loaded   成功加载数量
     * @param sources  扫描过的来源
     * @param warnings 告警明细
     * @param errors   被跳过的技能明细
     */
    public record LoadSummary(Instant loadedAt, int loaded, List<String> sources,
                              List<String> warnings, List<String> errors) {

        public static LoadSummary empty() {
            return new LoadSummary(Instant.EPOCH, 0, List.of(), List.of(), List.of());
        }
    }
}
