package com.yangyun.llmai.file;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

/** 文本文件启发式判定（对应 Go isTextFile）。 只读前 4KB：BOM 判定 + 不可打印字符统计（连续 ≥10 或占比 >0.3 判二进制）。 */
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
    return isText(buf);
  }

  /**
   * 内存字节版（上传文件还没落盘 / 已落对象存储时用，避免读回）。 与 {@link #isTextFile(Path)} 同一套启发式：BOM 判定 + 不可打印字符统计（连续 ≥10
   * 或占比 >0.3 判二进制）。
   */
  public boolean isText(byte[] data) {
    byte[] buf = data == null ? new byte[0] : (data.length > SAMPLE ? slice(data, SAMPLE) : data);
    // 空文件 → 文本
    if (buf.length == 0) {
      return true;
    }
    // BOM：UTF-8 / UTF-16 LE / UTF-16 BE → 文本
    if (buf.length >= 3
        && (buf[0] & 0xFF) == 0xEF
        && (buf[1] & 0xFF) == 0xBB
        && (buf[2] & 0xFF) == 0xBF) {
      return true;
    }
    if (buf.length >= 2 && (buf[0] & 0xFF) == 0xFF && (buf[1] & 0xFF) == 0xFE) {
      return true;
    }
    if (buf.length >= 2 && (buf[0] & 0xFF) == 0xFE && (buf[1] & 0xFF) == 0xFF) {
      return true;
    }

    int nonPrintable = 0; // 连续不可打印计数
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

  private static byte[] slice(byte[] src, int length) {
    byte[] out = new byte[length];
    System.arraycopy(src, 0, out, 0, length);
    return out;
  }
}
