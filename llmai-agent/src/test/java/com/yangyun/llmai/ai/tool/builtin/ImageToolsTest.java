package com.yangyun.llmai.ai.tool.builtin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.HttpToolProperties;
import com.yangyun.llmai.ai.config.ImageToolProperties;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 图片生成工具的边界测试（不联网：出图通道换成桩实现）。
 *
 * <p>盯四件事：</p>
 * <ol>
 *   <li>没开 / 没配模型时<b>一次请求都不发</b>，并且回给模型的文案要能让用户听懂；</li>
 *   <li>提示词、尺寸、张数、参考图路径都在配置范围内，越界当场拒掉（尺寸/张数还允许模型改参数重调）；</li>
 *   <li>产物真的落到 {@code llm.image.save-dir}，回喂文案里带的是可访问的 Markdown 链接；</li>
 *   <li>需求3：任何文案里都不出现真实出图模型名，只有「YYL 模型」。</li>
 * </ol>
 */
@DisplayName("图片生成工具：文生图 / 图生图 / 边界与对外口径")
class ImageToolsTest {

    private static final String REAL_MODEL = "real-secret-image-model";
    private static final String BASE_URL = "https://img-provider.example.com/v1";

    @TempDir
    Path tempDir;

    private ImageToolProperties props;
    private AgentConfigProperties agentProps;
    private StubGateway gateway;
    private ImageTools tools;

    @BeforeEach
    void setUp() {
        props = new ImageToolProperties();
        props.setModel(REAL_MODEL);
        props.setSaveDir(tempDir.resolve("ai_image_files").toString());
        props.setUploadDir(tempDir.resolve("ai_chat_files").toString());

        agentProps = new AgentConfigProperties();
        agentProps.setBaseUrl(BASE_URL);
        agentProps.setApiKey("sk-test-key");

        gateway = new StubGateway();
        tools = new ImageTools(props, agentProps, gateway, new HttpToolProperties());
    }

    // ==================== 1. 开关与配置 ====================

    @Test
    @DisplayName("开关关掉：拒绝执行且一次请求都不发")
    void disabledSwitchRejectsWithoutCallingProvider() {
        props.setEnabled(false);

        ToolOutcome outcome = tools.generateImage("一只柴犬", null, null);

        assertThat(outcome.error()).isTrue();
        assertThat(outcome.terminate()).isTrue();
        assertThat(outcome.text()).contains("没有开启");
        assertThat(gateway.bodies).isEmpty();
    }

    @Test
    @DisplayName("没配置出图模型：拒绝执行、不发请求，文案里也不出现任何模型名")
    void missingModelRejectsWithoutCallingProvider() {
        props.setModel("");

        ToolOutcome outcome = tools.generateImage("一只柴犬", null, null);

        assertThat(outcome.terminate()).isTrue();
        assertThat(outcome.text()).contains("还没配置好").contains("管理员");
        assertThat(gateway.bodies).isEmpty();
    }

    // ==================== 2. 入参边界 ====================

    @Test
    @DisplayName("prompt 为空：要求补参数（可重试，不掐循环）")
    void blankPromptAsksForParam() {
        ToolOutcome outcome = tools.generateImage("   ", null, null);

        assertThat(outcome.error()).isTrue();
        assertThat(outcome.terminate()).isFalse();
        assertThat(outcome.text()).startsWith("【请补全参数】");
        assertThat(gateway.bodies).isEmpty();
    }

    @Test
    @DisplayName("prompt 超长：拒掉并要求精简，不白烧一次出图")
    void overLongPromptRejected() {
        props.setMaxPromptChars(20);

        ToolOutcome outcome = tools.generateImage("一只柴犬".repeat(20), null, null);

        assertThat(outcome.error()).isTrue();
        assertThat(outcome.text()).contains("提示词太长");
        assertThat(gateway.bodies).isEmpty();
    }

    @Test
    @DisplayName("尺寸写错：给出可选档位让模型改参数；1024*1024 这种写法算合法")
    void sizeWhitelistIsEnforcedAndNormalized() {
        ToolOutcome wrong = tools.generateImage("一只柴犬", "4096x4096", null);
        assertThat(wrong.error()).isTrue();
        assertThat(wrong.text()).contains("不支持").contains("1024x1024");
        assertThat(gateway.bodies).isEmpty();

        gateway.response(json("{\"data\":[{\"b64_json\":\"" + b64("png-bytes") + "\"}]}"));
        ToolOutcome star = tools.generateImage("一只柴犬", "1024*1024", null);
        assertThat(star.error()).isFalse();
        assertThat(body().get("size")).isEqualTo("1024x1024");
    }

    @Test
    @DisplayName("张数超过上限：按上限压缩，不直接失败")
    void imageCountIsClamped() {
        props.setMaxImagesPerCall(2);
        gateway.response(json("{\"data\":[]}"));

        tools.generateImage("一只柴犬", null, 9);

        assertThat(body().get("n")).isEqualTo(2);
        assertThat(body().get("size")).isEqualTo("1024x1024");
    }

    // ==================== 3. 成功链路 ====================

    @Test
    @DisplayName("b64_json：图片落盘 + 回喂文案带 Markdown 链接 + 只说「YYL 模型」")
    void base64ResultSavedAndLinked() throws Exception {
        gateway.response(json("{\"data\":[{\"b64_json\":\"" + b64("hello-image") + "\"}]}"));

        ToolOutcome outcome = tools.generateImage("一只柴犬戴宇航员头盔", "1024x1024", 1);

        assertThat(outcome.error()).isFalse();
        assertThat(outcome.text()).contains("【图片已生成】").contains("![")
                .contains("/api/ai/images/img_").contains(".png)");
        // 需求3：真实模型名不能出现在给模型/用户的文案里
        assertThat(outcome.text()).doesNotContain(REAL_MODEL).contains("YYL 模型");
        // base64 不能整块留在上下文里（会撑爆记忆）
        assertThat(outcome.text()).doesNotContain(b64("hello-image"));
        // 请求体用真实模型名 + 全局密钥
        assertThat(body().get("model")).isEqualTo(REAL_MODEL);
        assertThat(body().get("prompt")).isEqualTo("一只柴犬戴宇航员头盔");
        assertThat(gateway.apiKeys).containsExactly("sk-test-key");
        assertThat(gateway.urls).containsExactly(BASE_URL + "/images/generations");

        List<Path> saved = Files.list(Path.of(props.getSaveDir())).toList();
        assertThat(saved).hasSize(1);
        assertThat(Files.readString(saved.getFirst())).isEqualTo("hello-image");
    }

    @Test
    @DisplayName("大 PNG 生成后自动压缩成 ≤500KB 的 jpg")
    void bigImageCompressedIntoJpg() throws Exception {
        byte[] bigPng = bigGradientPng(1400);
        assertThat(bigPng.length).isGreaterThan(512_000);
        gateway.response(json("{\"data\":[{\"b64_json\":\"" + Base64.getEncoder().encodeToString(bigPng) + "\"}]}"));

        ToolOutcome outcome = tools.generateImage("一张渐变测试图", "1024x1024", 1);

        assertThat(outcome.error()).isFalse();
        assertThat(outcome.text()).contains(".jpg)").doesNotContain(".png)");
        List<Path> saved = Files.list(Path.of(props.getSaveDir())).toList();
        assertThat(saved).hasSize(1);
        assertThat(Files.size(saved.getFirst())).isLessThanOrEqualTo(props.getCompressTargetBytes());
    }

    @Test
    @DisplayName("供应商给外链：默认下载存本地后回自己的地址")
    void remoteUrlPersistedLocallyByDefault() throws Exception {
        gateway.response(json("{\"data\":[{\"url\":\"https://8.8.8.8/a.png\"}]}"));
        gateway.downloads.put("https://8.8.8.8/a.png", "remote-bytes".getBytes());

        ToolOutcome outcome = tools.generateImage("海边日落", null, null);

        assertThat(outcome.text()).contains("/api/ai/images/img_");
        assertThat(Files.list(Path.of(props.getSaveDir()))).hasSize(1);
    }

    @Test
    @DisplayName("关掉存本地：直接把外链给用户（不落盘）")
    void remoteUrlKeptWhenPersistDisabled() throws Exception {
        props.setPersistRemoteImage(false);
        gateway.response(json("{\"data\":[{\"url\":\"https://8.8.8.8/a.png\"}]}"));

        ToolOutcome outcome = tools.generateImage("海边日落", null, null);

        assertThat(outcome.text()).contains("https://8.8.8.8/a.png");
        assertThat(Files.exists(Path.of(props.getSaveDir()))).isFalse();
    }

    @Test
    @DisplayName("下载外链失败：退回原始外链，不影响已经生成的图")
    void downloadFailureFallsBackToRemoteUrl() {
        gateway.response(json("{\"data\":[{\"url\":\"https://8.8.8.8/a.png\"}]}"));
        gateway.downloadFailure = new IOException("connection reset");

        ToolOutcome outcome = tools.generateImage("海边日落", null, null);

        assertThat(outcome.error()).isFalse();
        assertThat(outcome.text()).contains("https://8.8.8.8/a.png");
    }

    @Test
    @DisplayName("响应里没有图片数据：明确告诉模型别再重试")
    void emptyImageDataTerminates() {
        gateway.response(json("{\"data\":[]}"));

        ToolOutcome outcome = tools.generateImage("一只柴犬", null, null);

        assertThat(outcome.error()).isTrue();
        assertThat(outcome.terminate()).isTrue();
        assertThat(outcome.text()).contains("没有返回图片");
    }

    @Test
    @DisplayName("图片超过单张上限：不写盘，回一句可重试的说明")
    void oversizedImageNotWritten() throws Exception {
        props.setMaxImageBytes(4);
        gateway.response(json("{\"data\":[{\"b64_json\":\"" + b64("way-too-long-content") + "\"}]}"));

        ToolOutcome outcome = tools.generateImage("一只柴犬", null, null);

        assertThat(outcome.error()).isTrue();
        assertThat(Files.exists(Path.of(props.getSaveDir()))).isFalse();
    }

    // ==================== 4. 供应商错误分类 ====================

    @Test
    @DisplayName("5xx/429：算「可以再试」；4xx：算「不该再试」")
    void providerErrorsAreClassified() {
        gateway.failure = new ImageGateway.ImageGatewayException(503, "upstream busy");
        ToolOutcome busy = tools.generateImage("一只柴犬", null, null);
        assertThat(busy.error()).isTrue();
        assertThat(busy.terminate()).isFalse();

        gateway.failure = new ImageGateway.ImageGatewayException(403, "content policy");
        ToolOutcome forbidden = tools.generateImage("一只柴犬", null, null);
        assertThat(forbidden.error()).isTrue();
        assertThat(forbidden.terminate()).isTrue();
        assertThat(forbidden.text()).doesNotContain("sk-test-key");
    }

    @Test
    @DisplayName("连不上出图服务：只回一句人话，不把异常细节甩给用户")
    void connectionFailureIsReadable() {
        gateway.failure = new IOException("connect timed out");

        ToolOutcome outcome = tools.generateImage("一只柴犬", null, null);

        assertThat(outcome.error()).isTrue();
        assertThat(outcome.text()).contains("连不上出图服务");
    }

    // ==================== 5. 图生图 ====================

    @Nested
    @DisplayName("图生图（参考图）")
    class ImageToImage {

        @Test
        @DisplayName("用上传目录里的图片：转成 data URL 放进参考图字段")
        void uploadedImageBecomesDataUrl() throws Exception {
            Path uploadDir = Path.of(props.getUploadDir());
            Files.createDirectories(uploadDir);
            Files.write(uploadDir.resolve("photo.png"), "raw-image-bytes".getBytes());

            gateway.response(json("{\"data\":[{\"b64_json\":\"" + b64("out") + "\"}]}"));
            ToolOutcome outcome = tools.generateImageFromImage("把背景换成星空",
                    null, "photo.png", "1024x1024");

            assertThat(outcome.error()).isFalse();
            Object reference = body().get("image");
            assertThat(reference).isInstanceOf(List.class);
            assertThat((List<?>) reference).singleElement()
                    .asString().startsWith("data:image/png;base64,");
            assertThat(body().get("model")).isEqualTo(REAL_MODEL);
            // 需求3：回喂文案里只有 YYL 模型
            assertThat(outcome.text()).doesNotContain(REAL_MODEL);
        }

        @Test
        @DisplayName("参考图可以是上一轮生成的图（生成目录也允许）")
        void generatedImageCanbeReused() throws Exception {
            Path saveDir = Path.of(props.getSaveDir());
            Files.createDirectories(saveDir);
            String firstName = tools.newFileName("png");
            Files.write(saveDir.resolve(firstName), "prev".getBytes());

            gateway.response(json("{\"data\":[{\"b64_json\":\"" + b64("out") + "\"}]}"));
            ToolOutcome outcome = tools.generateImageFromImage("加一场雪", null, saveDir + "/" + firstName, null);

            assertThat(outcome.error()).isFalse();
            assertThat((List<?>) body().get("image")).hasSize(1);
        }

        @Test
        @DisplayName("路径越界（../../etc/passwd）：直接拒，且不发请求")
        void pathTraversalRejected() {
            ToolOutcome outcome = tools.generateImageFromImage("改一下", null,
                    "../../../../etc/passwd", null);

            assertThat(outcome.error()).isTrue();
            assertThat(outcome.text()).contains("参考图只能取");
            assertThat(gateway.bodies).isEmpty();
        }

        @Test
        @DisplayName("非图片扩展名：拒掉并说明支持的格式")
        void nonImageExtensionRejected() throws Exception {
            Path uploadDir = Path.of(props.getUploadDir());
            Files.createDirectories(uploadDir);
            Files.write(uploadDir.resolve("secret.txt"), "top secret".getBytes());

            ToolOutcome outcome = tools.generateImageFromImage("改一下", null, "secret.txt", null);

            assertThat(outcome.error()).isTrue();
            assertThat(outcome.text()).contains("png");
            assertThat(gateway.bodies).isEmpty();
        }

        @Test
        @DisplayName("参考图太大：拒掉，不把几 MB base64 塞进请求")
        void oversizeReferenceRejected() throws Exception {
            props.setMaxReferenceImageBytes(4);
            Path uploadDir = Path.of(props.getUploadDir());
            Files.createDirectories(uploadDir);
            Files.write(uploadDir.resolve("big.png"), "way-too-long".getBytes());

            ToolOutcome outcome = tools.generateImageFromImage("改一下", null, "big.png", null);

            assertThat(outcome.error()).isTrue();
            assertThat(outcome.text()).contains("参考图太大");
            assertThat(gateway.bodies).isEmpty();
        }

        @Test
        @DisplayName("imageUrl 与 filePath 都不填：要求补参数")
        void missingReferenceAsksParam() {
            ToolOutcome outcome = tools.generateImageFromImage("改一下", null, null, null);

            assertThat(outcome.error()).isTrue();
            assertThat(outcome.text()).startsWith("【请补全参数】");
        }

        @Test
        @DisplayName("参考图指向内网地址：被 SSRF 规则拦下，不发请求")
        void privateNetworkReferenceRejected() {
            ToolOutcome outcome = tools.generateImageFromImage("改一下",
                    "http://169.254.169.254/latest/meta-data/", null, null);

            assertThat(outcome.error()).isTrue();
            assertThat(outcome.text()).contains("安全规则");
            assertThat(gateway.bodies).isEmpty();
        }

        @Test
        @DisplayName("参考图扩展名认不出来时按 png 存")
        void extensionFallbackIsPng() {
            assertThat(ImageTools.extensionOf("https://cdn.example.com/x.png?token=1")).isEqualTo("png");
            assertThat(ImageTools.extensionOf("https://cdn.example.com/a.jpeg")).isEqualTo("jpeg");
            assertThat(ImageTools.extensionOf("no-extension-here")).isEqualTo("png");
        }
    }

    @Nested
    @DisplayName("图生图 multipart /images/edits（OpenAI 官方形态）")
    class EditsMode {

        @org.junit.jupiter.api.BeforeEach
        void enableEdits() {
            props.setEditsMultipart(true);
        }

        @Test
        @DisplayName("本地参考图：以文件字节走 multipart 到 /images/edits，不走 JSON")
        void localFileSentAsMultipart() throws Exception {
            Path uploadDir = Path.of(props.getUploadDir());
            Files.createDirectories(uploadDir);
            Files.write(uploadDir.resolve("photo.png"), "raw-image".getBytes());

            gateway.response(json("{\"data\":[{\"b64_json\":\"" + b64("out") + "\"}]}"));
            ToolOutcome outcome = tools.generateImageFromImage("把背景换成星空", null, "photo.png", "1024x1024");

            assertThat(outcome.error()).isFalse();
            assertThat(gateway.multipartCalls).hasSize(1);
            MultipartCall call = gateway.multipartCalls.get(0);
            assertThat(call.url()).isEqualTo(BASE_URL + "/images/edits");
            assertThat(call.fields()).containsEntry("model", REAL_MODEL)
                    .containsEntry("prompt", "把背景换成星空")
                    .containsEntry("n", 1).containsEntry("size", "1024x1024");
            assertThat(call.imageFileName()).isEqualTo("photo.png");
            assertThat(call.imageMime()).isEqualTo("image/png");
            assertThat(new String(call.imageBytes())).isEqualTo("raw-image");
            // 没走 JSON 链路
            assertThat(gateway.bodies).isEmpty();
            // 需求3：文案只提 YYL 模型
            assertThat(outcome.text()).doesNotContain(REAL_MODEL).contains("YYL 模型");
        }

        @Test
        @DisplayName("远程参考图：下载到内存后走 multipart")
        void remoteUrlDownloadedThenSent() {
            gateway.response(json("{\"data\":[{\"b64_json\":\"" + b64("out") + "\"}]}"));
            gateway.downloads.put("https://8.8.8.8/ref.png", "remote-raw".getBytes());

            ToolOutcome outcome = tools.generateImageFromImage("改成科幻风", "https://8.8.8.8/ref.png", null, null);

            assertThat(outcome.error()).isFalse();
            assertThat(gateway.multipartCalls).hasSize(1);
            MultipartCall call = gateway.multipartCalls.get(0);
            assertThat(new String(call.imageBytes())).isEqualTo("remote-raw");
            assertThat(call.imageMime()).isEqualTo("image/png");
            assertThat(call.imageFileName()).isEqualTo("reference.png");
        }

        @Test
        @DisplayName("非图片扩展名的本机参考图：拒掉，不发请求")
        void nonImageExtensionRejectedInEditsMode() throws Exception {
            Path uploadDir = Path.of(props.getUploadDir());
            Files.createDirectories(uploadDir);
            Files.write(uploadDir.resolve("doc.txt"), "not an image".getBytes());

            ToolOutcome outcome = tools.generateImageFromImage("改一下", null, "doc.txt", null);

            assertThat(outcome.error()).isTrue();
            assertThat(outcome.text()).contains("png");
            assertThat(gateway.multipartCalls).isEmpty();
            assertThat(gateway.bodies).isEmpty();
        }

        @Test
        @DisplayName("内网参考图 URL：被 SSRF 规则拦下，不发请求")
        void privateNetworkUrlRejectedInEditsMode() {
            ToolOutcome outcome = tools.generateImageFromImage("改一下",
                    "http://169.254.169.254/latest/meta-data/", null, null);

            assertThat(outcome.error()).isTrue();
            assertThat(gateway.multipartCalls).isEmpty();
            assertThat(gateway.bodies).isEmpty();
        }
    }

    // ==================== 辅助 ====================

    /** 最近一次发给供应商的请求体 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> body() {
        assertThat(gateway.bodies).isNotEmpty();
        return (Map<String, Object>) gateway.bodies.get(gateway.bodies.size() - 1);
    }

    private static String b64(String raw) {
        return Base64.getEncoder().encodeToString(raw.getBytes());
    }

    /** 造一张远大于 512KB 的「平滑底+微噪声」PNG：无损格式被噪声撑大，JPEG 能压进 500KB */
    private static byte[] bigGradientPng(int size) throws IOException {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        java.util.Random random = new java.util.Random(7);
        for (int y = 0; y < size; y++) {
            float ratio = y / (float) (size - 1);
            for (int x = 0; x < size; x++) {
                int r = Math.max(0, Math.min(255, (int) (ratio * 255) + random.nextInt(17) - 8));
                int g = Math.max(0, Math.min(255, 80 + random.nextInt(17) - 8));
                int b = Math.max(0, Math.min(255, (int) ((1.0f - ratio) * 255) + random.nextInt(17) - 8));
                image.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static JsonNode json(String text) {
        try {
            return new ObjectMapper().readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 出图通道桩：记下请求、按脚本返回响应或抛错 */
    private static class StubGateway implements ImageGateway {
        final List<Object> bodies = new ArrayList<>();
        final List<String> urls = new ArrayList<>();
        final List<String> apiKeys = new ArrayList<>();
        final java.util.Map<String, byte[]> downloads = new java.util.HashMap<>();
        final List<MultipartCall> multipartCalls = new ArrayList<>();
        JsonNode responseJson;
        Exception failure;
        Exception downloadFailure;

        /** 脚本化下一次 postJson / postMultipart 的响应 */
        void response(JsonNode node) {
            this.responseJson = node;
        }

        @Override
        public JsonNode postJson(String url, String apiKey, Object body) throws Exception {
            urls.add(url);
            apiKeys.add(apiKey);
            bodies.add(body);
            if (failure != null) {
                throw failure;
            }
            return responseJson == null ? json("{}") : responseJson;
        }

        @Override
        public JsonNode postMultipart(String url, String apiKey, Map<String, Object> fields,
                                     byte[] imageBytes, String imageFileName, String imageMime) throws Exception {
            multipartCalls.add(new MultipartCall(url, fields, imageBytes, imageFileName, imageMime));
            if (failure != null) {
                throw failure;
            }
            return responseJson == null ? json("{}") : responseJson;
        }

        @Override
        public byte[] getBytes(String url, long maxBytes) throws Exception {
            if (downloadFailure != null) {
                throw downloadFailure;
            }
            byte[] bytes = downloads.get(url);
            if (bytes == null) {
                throw new IOException("桩里没有这个下载地址: " + url);
            }
            if (bytes.length > maxBytes) {
                throw new IOException("图片超过大小上限 " + maxBytes + " 字节");
            }
            return bytes;
        }
    }

    /** multipart 调用记录：验证图生图(edits) 到底把什么字节发给了供应商 */
    private record MultipartCall(String url, Map<String, Object> fields,
                                 byte[] imageBytes, String imageFileName, String imageMime) {}
}
