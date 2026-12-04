package com.yangyun.llmai.rag.chunk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 文本切片器：长度、重叠、条数上限与边界值。 */
class TextChunkerTest {

  @Test
  @DisplayName("空文本返回空列表")
  void blankTextReturnsEmpty() {
    TextChunker chunker = new TextChunker(100, 20, 10);
    assertThat(chunker.split(null)).isEmpty();
    assertThat(chunker.split("   \n\n  ")).isEmpty();
  }

  @Test
  @DisplayName("短文本整段作为一个切片")
  void shortTextSingleChunk() {
    TextChunker chunker = new TextChunker(100, 20, 10);
    List<String> chunks = chunker.split("第一段\n\n第二段");
    assertThat(chunks).hasSize(1);
    assertThat(chunks.get(0)).contains("第一段").contains("第二段");
  }

  @Test
  @DisplayName("多段落按容量装箱，每块不超过上限")
  void paragraphsPackedWithinLimit() {
    TextChunker chunker = new TextChunker(50, 10, 100);
    String paragraph = "甲".repeat(40);
    List<String> chunks = chunker.split(paragraph + "\n\n" + paragraph + "\n\n" + paragraph);
    assertThat(chunks).hasSizeGreaterThan(1);
    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.length()).isLessThanOrEqualTo(50));
  }

  @Test
  @DisplayName("超长段落带重叠地硬切，内容不丢")
  void longParagraphSplitWithOverlap() {
    TextChunker chunker = new TextChunker(100, 20, 100);
    String text = "abcdefghij".repeat(30); // 300 字符
    List<String> chunks = chunker.split(text);
    assertThat(chunks).hasSizeGreaterThan(1);
    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.length()).isLessThanOrEqualTo(100));
    // 相邻切片必须有重叠（前一块尾部 == 后一块头部）
    String first = chunks.get(0);
    String second = chunks.get(1);
    assertThat(first.substring(first.length() - 20)).isEqualTo(second.substring(0, 20));
  }

  @Test
  @DisplayName("切片数超过上限时截断并标注")
  void truncatesWhenExceedingMaxChunks() {
    TextChunker chunker = new TextChunker(100, 10, 3);
    String text = "字".repeat(2000);
    List<String> chunks = chunker.split(text);
    assertThat(chunks).hasSize(3);
    assertThat(chunks.get(2)).contains("已截断");
  }

  @Test
  @DisplayName("非法构造参数被拒绝")
  void invalidArgumentsRejected() {
    assertThatThrownBy(() -> new TextChunker(10, 5, 10))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TextChunker(100, 100, 10))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
