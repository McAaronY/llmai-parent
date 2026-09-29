package com.yangyun.app.controller;

import com.yangyun.llmai.ai.config.ImageToolProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 生成图片访问接口的边界测试。
 *
 * <p>核心是「文件名的硬白名单」：路径段来自 URL，只要放开一个「..」或换了个目录就给了
 * 路径穿越的空间。所以只接受 {@code img_<时间戳>_<随机>.<png|jpg|jpeg|webp>} 一种格式。</p>
 */
@DisplayName("AI 图片访问接口：文件名白名单 + 二进制输出")
class AiImageControllerTest {

    @TempDir
    Path tempDir;

    private AiImageController controller() {
        ImageToolProperties props = new ImageToolProperties();
        props.setSaveDir(tempDir.toString());
        return new AiImageController(props);
    }

    @Test
    @DisplayName("合法图片：返回 200 + 正确的 Content-Type（png）")
    void returnsPngBytes() throws Exception {
        Files.writeString(tempDir.resolve("img_20260101_120000000_a1.png"), "png-bytes");
        ResponseEntity<Resource> resp = controller().image("img_20260101_120000000_a1.png");

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(resp.getBody()).isNotNull();
        assertThat(new String(resp.getBody().getInputStream().readAllBytes())).isEqualTo("png-bytes");
    }

    @Test
    @DisplayName("jpg/jpeg/webp 分别映射到对应 Content-Type")
    void mapsOtherImageTypes() throws Exception {
        Files.writeString(tempDir.resolve("img_20260101_120000000_b2.jpg"), "jpg-bytes");
        Files.writeString(tempDir.resolve("img_20260101_120000000_c3.webp"), "webp-bytes");

        assertThat(controller().image("img_20260101_120000000_b2.jpg").getHeaders().getContentType())
                .isEqualTo(MediaType.IMAGE_JPEG);
        assertThat(controller().image("img_20260101_120000000_c3.webp").getHeaders().getContentType())
                .isEqualTo(MediaType.parseMediaType("image/webp"));
    }

    @Test
    @DisplayName("文件名不是工具生成的格式：一律 404（哪怕文件真的存在）")
    void rejectsNonConformingNames() throws Exception {
        Files.writeString(tempDir.resolve("secret.txt"), "top secret");
        Files.writeString(tempDir.resolve("../escape.png"), "escape");

        AiImageController controller = controller();
        assertThat(controller.image("secret.txt").getStatusCode().value()).isEqualTo(404);
        assertThat(controller.image("../escape.png").getStatusCode().value()).isEqualTo(404);
        assertThat(controller.image("..%2F..%2Fetc%2Fpasswd").getStatusCode().value()).isEqualTo(404);
        assertThat(controller.image("img_x.png").getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("文件名合法但图片不存在：404")
    void returns404WhenMissing() {
        assertThat(controller().image("img_20260101_120000000_ffff.png")
                .getStatusCode().value()).isEqualTo(404);
    }
}