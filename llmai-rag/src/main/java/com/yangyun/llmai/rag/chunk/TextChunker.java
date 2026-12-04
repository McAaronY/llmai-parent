package com.yangyun.llmai.rag.chunk;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本切片器：把长文档切成适合向量化的短块（chunk）。
 *
 * <p>策略（简单、可预测，不做花哨的语义切分）：
 *
 * <ol>
 *   <li>先按空行分段，段落内再把连续空白压成单空格；
 *   <li>逐段累加到接近 {@code size} 就切一块；单段超长时按 {@code size} 硬切， 相邻块之间保留 {@code overlap}
 *       个字符的重叠，避免一句话被拦腰截断；
 *   <li>条数超过 {@code maxChunksPerDoc} 时截断并在最后一块标注，避免一份超大文件把向量库打爆。
 * </ol>
 */
public final class TextChunker {

  private final int size;
  private final int overlap;
  private final int maxChunks;

  public TextChunker(int size, int overlap, int maxChunks) {
    if (size < 50) {
      throw new IllegalArgumentException("切片大小不能小于 50 字符: " + size);
    }
    if (overlap < 0 || overlap >= size) {
      throw new IllegalArgumentException("切片重叠必须 >=0 且小于切片大小: " + overlap);
    }
    this.size = size;
    this.overlap = overlap;
    this.maxChunks = Math.max(1, maxChunks);
  }

  /**
   * 切片。
   *
   * @param text 正文
   * @return 切片列表（空文本返回空列表）
   */
  public List<String> split(String text) {
    List<String> chunks = new ArrayList<>();
    if (text == null || text.isBlank()) {
      return chunks;
    }
    String normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim();

    StringBuilder current = new StringBuilder();
    for (String rawParagraph : normalized.split("\n\\s*\n")) {
      String paragraph = rawParagraph.replaceAll("[ \\t\\x0B\\f]+", " ").trim();
      if (paragraph.isEmpty()) {
        continue;
      }
      // 超长段落：先把已累积的块落盘，再按窗口硬切
      if (paragraph.length() > size) {
        flush(chunks, current);
        for (String piece : hardSplit(paragraph)) {
          chunks.add(piece);
          if (chunks.size() >= maxChunks) {
            markTruncated(chunks);
            return chunks;
          }
        }
        continue;
      }
      // 正常段落：放得下就继续累，放不下先落盘
      if (current.length() > 0 && current.length() + paragraph.length() + 1 > size) {
        flush(chunks, current);
        if (chunks.size() >= maxChunks) {
          markTruncated(chunks);
          return chunks;
        }
      }
      if (current.length() > 0) {
        current.append('\n');
      }
      current.append(paragraph);
    }
    flush(chunks, current);

    if (chunks.size() > maxChunks) {
      List<String> limited = new ArrayList<>(chunks.subList(0, maxChunks));
      markTruncated(limited);
      return limited;
    }
    return chunks;
  }

  private void flush(List<String> chunks, StringBuilder current) {
    if (current.length() > 0) {
      chunks.add(current.toString());
      current.setLength(0);
    }
  }

  /** 按固定窗口 + 重叠硬切超长段落 */
  private List<String> hardSplit(String paragraph) {
    List<String> pieces = new ArrayList<>();
    int step = Math.max(1, size - overlap);
    for (int start = 0; start < paragraph.length(); start += step) {
      int end = Math.min(paragraph.length(), start + size);
      String piece = paragraph.substring(start, end).trim();
      if (!piece.isEmpty()) {
        pieces.add(piece);
      }
      if (end >= paragraph.length()) {
        break;
      }
    }
    return pieces;
  }

  /** 标记「后续内容被截断」，让大模型知道这份文档没读全 */
  private void markTruncated(List<String> chunks) {
    if (chunks.isEmpty()) {
      return;
    }
    int last = chunks.size() - 1;
    chunks.set(last, chunks.get(last) + "\n（本段之后的内容超过单文档切片上限，已截断）");
  }
}
