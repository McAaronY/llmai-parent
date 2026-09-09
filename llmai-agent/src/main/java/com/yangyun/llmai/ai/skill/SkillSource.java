package com.yangyun.llmai.ai.skill;

import java.io.IOException;

/**
 * 技能来源 SPI：一个来源对应一个存放技能目录的根位置。
 *
 * <p>内置两种实现：{@link DirectorySkillSource}（文件系统）、
 * {@link ClasspathSkillSource}（classpath / jar 内）。
 * 后续要接数据库 / Git / HTTP 仓库时，再实现本接口并在
 * {@link SkillLoader} 里注册即可，注册中心与运行时逻辑不用改。</p>
 */
public interface SkillSource {

    /** 展示用的来源标识，如 {@code filesystem:/data/skills} */
    String location();

    /**
     * 扫描并解析该来源下的所有技能。
     *
     * <p>单个技能格式错误只计入 {@link SkillLoadReport#errors()}，
     * 不影响同一来源里其他技能（读目录失败才抛 {@link IOException}）。</p>
     */
    SkillLoadReport load() throws IOException;
}
