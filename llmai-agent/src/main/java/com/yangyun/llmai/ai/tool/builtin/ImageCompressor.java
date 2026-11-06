package com.yangyun.llmai.ai.tool.builtin;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;

/**
 * 生成图片落盘前的压缩：目标是把单张图片压到 {@code targetBytes}（默认 500KB）以内；
 * 实在压不到就按「最大压缩比例」输出——最低品质 + 逐步缩小尺寸里最小的那份。
 *
 * <p><b>为什么不引第三方库 / 系统命令</b>：JDK 自带的 {@link javax.imageio} 就能完成
 * JPEG 重编码和缩放，对「AI 生成的插画/照片」这一使用场景足够用，也符合项目
 * 「不能安装未授权软件」的约束。</p>
 *
 * <p><b>压缩策略（确定性，可测试）</b>：</p>
 * <ol>
 *   <li>原始字节 ≤ 目标值 → 原样返回，不重编码（重点：别把已经合格的图再劣化一次）；</li>
 *   <li>解码失败（webp / 损坏 / 全黑测试字节）→ 原样返回，扩展名不变；</li>
 *   <li>全尺寸按品质 0.9 → 0.2 逐档降，每档只要 ≤ 目标值就立即返回；</li>
 *   <li>品质到 0.2 仍超限 → 在 0.2 品质下按 0.8 → 0.33 逐步缩小尺寸；</li>
 *   <li>还超限 → 返回过程中产生的「最小那份」（即最大压缩比），并标明转成了 jpg。</li>
 * </ol>
 *
 * <p>出图统一转成 JPEG：AI 插画/照片没有透明需求，JPEG 比 PNG 省一个数量级；
 * 源图有透明通道时按白底合成，避免出现黑底。</p>
 */
public final class ImageCompressor {

    /** 全尺寸时的候选品质（从好到差） */
    private static final float[] QUALITY_STEPS = {0.9f, 0.75f, 0.6f, 0.45f, 0.3f, 0.2f};
    /** 缩小尺寸时用的基准品质（已经很低，优先保体积） */
    private static final float MIN_QUALITY = 0.2f;
    /** 逐步缩小的比例（1.0 = 原尺寸） */
    private static final double[] SCALE_STEPS = {0.8, 0.6, 0.45, 0.33};

    private ImageCompressor() {
    }

    /**
     * 压缩结果。
     *
     * @param bytes     最终字节
     * @param extension 压缩后应使用的新扩展名；{@code null} 表示没动过、沿用调用方给的扩展名
     */
    public record Result(byte[] bytes, String extension) {
    }

    /**
     * @param original    原始图片字节（png / jpg / webp / 任意）
     * @param targetBytes 目标体积上限（字节），达到即停
     */
    public static Result compress(byte[] original, int targetBytes) {
        if (original == null || original.length == 0) {
            return new Result(original, null);
        }
        if (original.length <= targetBytes) {
            return new Result(original, null);
        }
        BufferedImage image = decode(original);
        if (image == null) {
            return new Result(original, null);   // 解码不了：不生成坏文件
        }

        byte[] best = original;

        // 1) 全尺寸逐档降品质
        for (float quality : QUALITY_STEPS) {
            byte[] jpg = encodeJpeg(image, image.getWidth(), image.getHeight(), quality);
            if (jpg == null) {
                continue;
            }
            if (jpg.length <= targetBytes) {
                return new Result(jpg, "jpg");
            }
            if (jpg.length < best.length) {
                best = jpg;
            }
        }

        // 2) 最小品质下逐步缩小尺寸
        for (double scale : SCALE_STEPS) {
            int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
            byte[] jpg = encodeJpeg(image, w, h, MIN_QUALITY);
            if (jpg == null) {
                continue;
            }
            if (jpg.length <= targetBytes) {
                return new Result(jpg, "jpg");
            }
            if (jpg.length < best.length) {
                best = jpg;
            }
        }

        // 3) 不行就按最大压缩比返回（best 一定比 original 小，否则原样返回）
        return best == original ? new Result(original, null) : new Result(best, "jpg");
    }

    private static BufferedImage decode(byte[] bytes) {
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            return null;
        }
    }

    /** 缩放到 w×h 并用给定品质编码成 JPEG；任何异常返回 null（上层继续走下一档） */
    private static byte[] encodeJpeg(BufferedImage source, int w, int h, float quality) {
        try {
            BufferedImage rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            // 透明通道按白底合成：否则 png 透明会变黑
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source, 0, 0, w, h, null);
            g.dispose();

            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName(
                    "jpg".toLowerCase(Locale.ROOT));
            if (!writers.hasNext()) {
                return null;
            }
            ImageWriter writer = writers.next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
                writer.setOutput(ios);
                writer.write(null, new IIOImage(rgb, null, null), param);
            } finally {
                writer.dispose();
            }
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}