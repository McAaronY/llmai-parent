package com.yangyun.llmai.ai.skill;



import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 文件系统技能来源：扫描 {@code root} 下（最多 maxScanDepth 层）所有 {@code SKILL.md}，
 * 每个包含 SKILL.md 的目录就是一个技能。
 *
 * <p>因此下面两种放法都被支持：</p>
 * <pre>
 * root/SKILL.md                      # root 本身就是一个技能
 * root/pdf-processing/SKILL.md       # root 下每个子目录一个技能（官方推荐）
 * root/team-a/pdf/SKILL.md           # 嵌套一层也可以（深度 3，受 maxScanDepth 控制）
 * </pre>
 *
 * <p>扫描深度按 {@code Files.walk(root, maxScanDepth)} 语义：
 * SKILL.md 相对 root 的路径深度不得超过 maxScanDepth。</p>
 */

public class DirectorySkillSource implements SkillSource {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DirectorySkillSource.class);
    
    /** 单个技能最多登记的附属文件数量，避免误指向超大目录 */
    private static final int MAX_LISTED_RESOURCES = 200;

    private final Path root;
    private final SkillMarkdownParser parser;
    private final int maxScanDepth;

    public DirectorySkillSource(Path root, SkillMarkdownParser parser, int maxScanDepth) {
        this.root = root.toAbsolutePath().normalize();
        this.parser = parser;
        this.maxScanDepth = Math.max(1, maxScanDepth);
    }

    @Override
    public String location() {
        return "filesystem:" + root;
    }

    @Override
    public SkillLoadReport load() throws IOException {
        if (!Files.isDirectory(root)) {
            log.debug("技能目录不存在，跳过: {}", root);
            return SkillLoadReport.empty();
        }
        List<Skill> skills = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (Path skillMd : findSkillFiles()) {
            Path dir = skillMd.getParent();
            try {
                SkillParseResult result = parser.parse(SkillFiles.readUtf8(skillMd),
                        SkillLocation.ofDirectory(dir), listResources(dir));
                skills.add(result.skill());
                result.warnings().forEach(w -> warnings.add(dir + " -> " + w));
            } catch (SkillParseException e) {
                errors.add(skillMd + " -> " + e.getMessage());
            } catch (IOException e) {
                errors.add(skillMd + " -> 读取失败: " + e.getMessage());
            }
        }
        return new SkillLoadReport(skills, warnings, errors, List.of(location()));
    }

    /** 找出 root 下（含 root 自身）所有 SKILL.md，按路径排序保证加载顺序稳定 */
    private List<Path> findSkillFiles() throws IOException {
        try (Stream<Path> stream = Files.walk(root, maxScanDepth)) {
            return stream.filter(SkillFiles::isSkillFile)
                    .filter(path -> !SkillFiles.ignored(root.relativize(path)))
                    .sorted(Comparator.naturalOrder())
                    .toList();
        }
    }

    /** 技能目录内的附属文件（相对路径，排除 SKILL.md 自身） */
    private List<String> listResources(Path dir) throws IOException {
        try (Stream<Path> stream = Files.walk(dir, maxScanDepth)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> !SkillFiles.isSkillFile(path))
                    .filter(path -> !SkillFiles.ignored(dir.relativize(path)))
                    .map(path -> dir.relativize(path).toString().replace('\\', '/'))
                    .sorted()
                    .limit(MAX_LISTED_RESOURCES)
                    .toList();
        }
    }
}
