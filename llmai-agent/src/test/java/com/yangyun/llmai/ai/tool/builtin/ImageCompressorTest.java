package com.yangyun.llmai.ai.tool.builtin;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 生成图压缩的单元测试：覆盖「达标不动 / 压缩到目标内 / 压不到按最大比 / 解不了码不动」四条主线。
 */
@DisplayName("图片压缩：目标 500KB，压不到就按最大压缩比")
class ImageCompressorTest {

    private static final int TARGET = 512_000;

    @Test
    @DisplayName("本来就在目标内：原样返回、不重编码、扩展名不变")
    void smallImageUntouched() {
        byte[] png = gradientPng(200, 200);

        ImageCompressor.Result result = ImageCompressor.compress(png, TARGET);

        assertThat(result.bytes()).isSameAs(png);
        assertThat(result.extension()).isNull();
    }

    @Test
    @DisplayName("大图压到 500KB 以内：出 jpg，且比原图小得多")
    void bigImageCompressedUnderTarget() throws Exception {
        byte[] png = photoLikePng(1500);
        assertThat(png.length).as("测试前置：原图应明显大于目标").isGreaterThan(TARGET);

        ImageCompressor.Result result = ImageCompressor.compress(png, TARGET);

        assertThat(result.extension()).isEqualTo("jpg");
        assertThat(result.bytes().length).isLessThanOrEqualTo(TARGET);
        assertThat(result.bytes().length).isLessThan(png.length);
        assertThat(ImageIO.read(new java.io.ByteArrayInputStream(result.bytes()))).isNotNull();
    }

    @Test
    @DisplayName("解不了码（比如 webp/损坏）：原样返回，别生成坏文件")
    void undecodableBytesUntouched() {
        byte[] garbage = new byte[TARGET + 100];
        new Random(1).nextBytes(garbage);

        ImageCompressor.Result result = ImageCompressor.compress(garbage, TARGET);

        assertThat(result.bytes()).isSameAs(garbage);
        assertThat(result.extension()).isNull();
    }

    @Test
    @DisplayName("压不到目标时：返回能压到的最小那份（最大压缩比），仍标注 jpg")
    void incompressibleFallsBackToMaxCompression() {
        // 用一片随机噪声：JPEG 也拿它没多少办法，把目标设成几乎不可能达到的 1000 字节
        byte[] png = noisePng(1200, 1200);
        int tiny = 1000;

        ImageCompressor.Result result = ImageCompressor.compress(png, tiny);

        assertThat(result.extension()).isEqualTo("jpg");
        assertThat(result.bytes().length).isLessThan(png.length);   // 至少比原图小
        assertThat(result.bytes().length).isGreaterThan(tiny);       // 确实没达到目标 → 按最大比
    }

    // ==================== 造图 ====================

    private static byte[] gradientPng(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        for (int y = 0; y < h; y++) {
            float ratio = y / (float) (h - 1);
            g.setColor(new Color(ratio, 0.2f, 1.0f - ratio));
            g.drawLine(0, y, w, y);
        }
        g.dispose();
        return toPng(image);
    }

    /** 平滑渐变底 + 低幅度噪声：PNG（无损）被噪声撑到上 MB，JPEG（有损）能轻松吃进 500KB */
    private static byte[] photoLikePng(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(7);
        for (int y = 0; y < size; y++) {
            float ratio = y / (float) (size - 1);
            for (int x = 0; x < size; x++) {
                int r = clamp((int) (ratio * 255) + random.nextInt(17) - 8);
                int g = clamp((int) (80) + random.nextInt(17) - 8);
                int b = clamp((int) ((1.0f - ratio) * 255) + random.nextInt(17) - 8);
                image.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        return toPng(image);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static byte[] noisePng(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(42);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        return toPng(image);
    }

    private static byte[] toPng(BufferedImage image) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}