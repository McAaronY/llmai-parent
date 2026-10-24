package com.yangyun.llmai.ai.skill;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * classpath 技能来源：扫描 {@code classpath*:<location>/**&#47;SKILL.md}。
 *
 * <p>用 Spring 的 {@link PathMatchingResourcePatternResolver} 做通配，
 * 因此 IDE 里跑（{@code target/classes/skills}）和打成 fat jar 后（{@code BOOT-INF/classes/skills}）
 * 都能扫到，不需要区分是否解压。</p>
 */
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class ClasspathSkillSource implements SkillSource {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ClasspathSkillSource.class);

    private final String location;
    private final SkillMarkdownParser parser;
    private final PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    public ClasspathSkillSource(String location, SkillMarkdownParser parser) {
        this.location = location.replaceAll("^/+", "").replaceAll("/+$", "");
        this.parser = parser;
    }

    @Override
    public String location() {
        return "classpath:" + location;
    }

    @Override
    public SkillLoadReport load() throws IOException {
        List<Skill> skills = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        // 同一目录可能在不同 classpath 条目里出现，按目录去重
        Set<String> seenDirs = new LinkedHashSet<>();
        for (Resource resource : resolver.getResources("classpath*:" + location + "/**/"
                + SkillMarkdownParser.SKILL_FILE_NAME)) {
            String dir = skillDirOf(resource);
            if (dir == null || !seenDirs.add(dir)) {
                continue;
            }
            try (InputStream in = resource.getInputStream()) {
                String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                SkillParseResult result = parser.parse(content, SkillLocation.ofClasspath(dir),
                        listResources(dir));
                skills.add(result.skill());
                result.warnings().forEach(w -> warnings.add(dir + " -> " + w));
            } catch (SkillParseException e) {
                errors.add(dir + "/SKILL.md -> " + e.getMessage());
            } catch (IOException e) {
                errors.add(dir + "/SKILL.md -> 读取失败: " + e.getMessage());
            }
        }
        return new SkillLoadReport(skills, warnings, errors, List.of(location()));
    }

    /** 列出技能目录内的附属文件（相对该目录的路径） */
    private List<String> listResources(String dir) {
        Map<String, String> files = new LinkedHashMap<>();
        try {
            for (Resource resource : resolver.getResources("classpath*:" + dir + "/**")) {
                if (!resource.isReadable()) {
                    continue;   // jar / 目录里的“目录条目”不可读，直接过滤掉
                }
                String name = nameUnder(resource, dir);
                if (name == null || name.isBlank() || name.endsWith("/")
                        || SkillMarkdownParser.SKILL_FILE_NAME.equalsIgnoreCase(name)) {
                    continue;
                }
                if (SkillFiles.ignored(name)) {
                    continue;
                }
                files.putIfAbsent(name, name);
            }
        } catch (IOException e) {
            log.debug("扫描 classpath 技能附属文件失败: {} -> {}", dir, e.getMessage());
        }
        return List.copyOf(files.keySet());
    }

    /** 从资源 URL 反推技能目录的相对路径，如 {@code skills/pdf-processing} */
    private String skillDirOf(Resource resource) {
        try {
            String url = decodedUrl(resource);
            int start = url.indexOf(location + "/");
            int end = url.lastIndexOf('/');        // 去掉文件名 SKILL.md
            if (start < 0 || end <= start) {
                return null;
            }
            return url.substring(start, end);
        } catch (IOException e) {
            log.debug("无法解析 classpath 技能路径: {}", resource, e);
            return null;
        }
    }

    /** 资源在技能目录内的相对名；解析不出来返回 null */
    private String nameUnder(Resource resource, String dir) {
        try {
            String url = decodedUrl(resource);
            int index = url.indexOf(dir + "/");
            if (index < 0) {
                return null;
            }
            return url.substring(index + dir.length() + 1);
        } catch (IOException e) {
            return null;
        }
    }

    private String decodedUrl(Resource resource) throws IOException {
        String url = resource.getURL().toString();
        return url.contains("%") ? URLDecoder.decode(url, StandardCharsets.UTF_8) : url;
    }
}
