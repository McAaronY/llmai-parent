package com.yangyun.app.module.chat;

import com.yangyun.llmai.ai.config.ImageToolProperties;
import com.yangyun.llmai.ai.tool.ImageTools;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真连出图接口的验证用例（默认不跑，会消耗出图额度；离线 {@code mvn test} 不受影响）：
 *
 * <pre>
 * mvn -o -pl app test -Dtest=ImageToolsLiveTest -Dimage.live=true -DfailIfNoTests=false
 * </pre>
 *
 * <p>为什么要有这个：单元测试里的出图通道是桩，验证不了「供应商到底认不认 {@code llm.image.model}
 * 这个模型、{@code /images/generations} 这个接口、{@code b64_json} 这个返回格式」。这三样只有
 * 真发一次请求才知道，所以留一个手工开关，改配置/换供应商后跑一次。</p>
 *
 * <p>跑完只删除本次生成的图片文件，不碰目录里其他东西。</p>
 */
@EnabledIfSystemProperty(named = "image.live", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("AI 图片生成（真连）：配置的模型能出图、产物落盘、文案只说 YYL 模型")
class ImageToolsLiveTest {

    private static final Pattern LINK = Pattern.compile("/api/ai/images/(img_[0-9]{8}_[0-9]{9}_[0-9a-f]+\\.(png|jpg|jpeg|webp))");

    @Autowired
    private ImageTools imageTools;
    @Autowired
    private ImageToolProperties props;

    @Test
    @DisplayName("用配置里的出图模型生成一张小图：成功并把文件写到 save-dir")
    void realImageGeneration() throws Exception {
        ToolOutcome outcome = imageTools.generateImage("一只柴犬戴宇航员头盔，扁平插画风格", "512x512", 1);

        if (outcome.error()) {
            // 失败也要在报告里给出「谁出的错」，别让真连测试吞掉根因
            org.junit.jupiter.api.Assertions.fail("真连出图失败，工具返回：" + outcome.text());
        }
        assertThat(outcome.text()).contains("YYL 模型").doesNotContain("agnes");

        Matcher matcher = LINK.matcher(outcome.text());
        assertThat(matcher.find()).as("文案里应带图片链接：%s", outcome.text()).isTrue();
        String fileName = matcher.group(1);

        Path file = Paths.get(props.getSaveDir()).toAbsolutePath().normalize().resolve(fileName);
        try {
            assertThat(file).exists();
            assertThat(Files.size(file)).isGreaterThan(0);
            System.out.println("[LIVE_IMAGE_OK] 生成文件=" + file + " 大小=" + Files.size(file) + "B");
        } finally {
            Files.deleteIfExists(file);
        }
    }
}