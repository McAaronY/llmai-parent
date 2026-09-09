package com.yangyun.llmai.file;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 文本文件启发式判定（对应 Go isTextFile）。
 * 只读前 4KB：BOM 判定 + 不可打印字符统计（连续 ≥10 或占比 >0.3 判二进制）。
 */
@Component
public class TextDetector {

    private static final int SAMPLE = 4096;

    public boolean isTextFile(Path path) {
        byte[] buf;
        try (InputStream in = Files.newInputStream(path)) {
            buf = in.readNBytes(SAMPLE);
        } catch (IOException e) {
            return false;
        }
        // 空文件 → 文本
        if (buf.length == 0) {
            return true;
        }
        // BOM：UTF-8 / UTF-16 LE / UTF-16 BE → 文本
        if ((buf[0] & 0xFF) == 0xEF && (buf[1] & 0xFF) == 0xBB && (buf[2] & 0xFF) == 0xBF) {
            return true;
        }
        if ((buf[0] & 0xFF) == 0xFF && (buf[1] & 0xFF) == 0xFE) {
            return true;
        }
        if ((buf[0] & 0xFF) == 0xFE && (buf[1] & 0xFF) == 0xFF) {
            return true;
        }

        int nonPrintable = 0;   // 连续不可打印计数
        int totalNonPrintable = 0;
        for (byte b : buf) {
            int v = b & 0xFF;
            boolean printable = v >= 32 && v <= 126 || v == '\n' || v == '\r' || v == '\t' || v >= 128;
            if (!printable) {
                nonPrintable++;
                totalNonPrintable++;
                if (nonPrintable >= 10) {
                    return false; // 连续不可打印 ≥ 10 → 二进制
                }
            } else {
                nonPrintable = 0;
            }
        }
        return (double) totalNonPrintable / buf.length <= 0.3; // 占比 > 0.3 → 二进制
    }
}
