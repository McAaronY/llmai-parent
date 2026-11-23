package com.yangyun.llmai.ai.skill;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 启用技能模块配置绑定（{@code llm.skills.*}）。
 *
 * <p>运行时的 Bean（{@link SkillRegistry} / {@link SkillService} / {@link SkillBootstrap}） 都在 {@code
 * com.yangyun.llmai.ai.skill} 包下由组件扫描装配，这里只负责 properties。
 *
 * @see SkillProperties
 * @see <a
 *     href="file:../../../../../../docs/modules/llmai-skills.md">docs/modules/llmai-skills.md</a>
 */
@Configuration
@EnableConfigurationProperties(SkillProperties.class)
public class SkillConfig {}
