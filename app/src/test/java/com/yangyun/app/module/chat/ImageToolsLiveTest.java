package com.yangyun.app.module.chat;

import com.yangyun.llmai.ai.config.ImageToolProperties;
import com.yangyun.llmai.ai.tool.builtin.ImageTools;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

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

    private static final String LINK_PREFIX = "/api/ai/images/";

    @Autowired
    private ImageTools imageTools;
    @Autowired
    private ImageToolProperties props;

    @Test
    @DisplayName("用配置里的出图模型生成一张小图：成功并把文件写到 save-dir")
    void realImageGeneration() throws Exception {
        ToolOutcome outcome = imageTools.generateImage("一只柴犬戴宇航员头盔，扁平插画风格", "512x512", 1);

        if (outcome.error()) {
            org.junit.jupiter.api.Assertions.fail("真连出图失败，工具返回：" + outcome.text());
        }
        assertThat(outcome.text()).contains("YYL 模型").doesNotContain("agnes");

        String fileName = extractFileName(outcome.text());

        Path file = Paths.get(props.getSaveDir()).toAbsolutePath().normalize().resolve(fileName);
        try {
            assertThat(file).exists();
            assertThat(Files.size(file)).isGreaterThan(0);
            System.out.println("[LIVE_IMAGE_OK] 生成文件=" + file + " 大小=" + Files.size(file) + "B");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** 从文案里抠出图片文件名（不做正则：测试脚手架里的大文本偶发 regex 栈溢出，indexOf 最直白可靠） */
    private static String extractFileName(String text) {
        int start = text == null ? -1 : text.indexOf(LINK_PREFIX);
        if (start < 0) {
            throw new AssertionError("文案里没有图片链接：" + text);
        }
        int nameStart = start + LINK_PREFIX.length();
        int end = text.indexOf(")", nameStart);
        if (end < 0) {
            throw new AssertionError("图片链接没有闭合括号：" + text);
        }
        return text.substring(nameStart, end);
    }

    @Test
    @DisplayName("图生图真连：先出一张底图，再喂回 generateImageFromImage（默认 JSON image 数组）")
    void realImageToImage() throws Exception {
        // 1) 先得一张底图
        ToolOutcome base = imageTools.generateImage("浅蓝色背景上的白色圆形", "512x512", 1);
        org.junit.jupiter.api.Assertions.assertFalse(base.error(), "出底图失败：" + base.text());
        String baseFile = extractFileName(base.text());
        String resultFile = null;

        try {
            // 2) 以刚生成的图为参考图再改一笔（走文件路径，验证「图片生成图片」闭环）
            ToolOutcome changed = imageTools.generateImageFromImage("保留这个圆形，把背景改成日落橙色", null,
                    baseFile, "512x512");
            org.junit.jupiter.api.Assertions.assertFalse(changed.error(),
                    "[LIVE_IMG2IMG_FAIL] " + changed.text());
            assertThat(changed.text()).contains("YYL 模型").doesNotContain("agnes");
            resultFile = extractFileName(changed.text());
            System.out.println("[LIVE_IMG2IMG_OK] " + baseFile + " -> " + resultFile);
        } finally {
            // 底图和结果图都要清理，别把真连测试的出图留库
            for (String name : new String[]{baseFile, resultFile}) {
                if (name != null) {
                    Files.deleteIfExists(Paths.get(props.getSaveDir()).toAbsolutePath()
                            .normalize().resolve(name));
                }
            }
        }
    }
}