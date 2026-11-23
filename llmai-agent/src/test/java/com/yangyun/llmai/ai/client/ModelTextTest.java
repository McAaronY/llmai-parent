package com.yangyun.llmai.ai.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 模型回复文本的统一处理测试。三次线上事故各留一条用例： 正文整个写在 reasoning_content 里、正文混进结束标记、"解释 + JSON + 又一个 JSON" 的抠取。 */
class ModelTextTest {

  /** 结束标记：写成常量，避免测试源码里出现转义混乱 */
  private static final String END_TOKEN = "</" + "s>";

  private static final String THINK_CLOSE = "<" + "|end|" + ">";

  private static ChatResponse resp(String content, String reasoning, String finishReason) {
    return new ChatResponse(
        List.of(
            new ChatResponse.Choice(
                0, new ChatMessage("assistant", content, null, null, reasoning), finishReason)),
        null);
  }

  @Test
  @DisplayName("content 正常时用它，并清掉结尾的结束标记")
  void usesContentAndCleansTokens() {
    String raw =
        System.lineSeparator()
            + System.lineSeparator()
            + "[{\"a\":1}]"
            + System.lineSeparator()
            + END_TOKEN;

    assertThat(ModelText.content(resp(raw, "无关思考", "stop"))).isEqualTo("[{\"a\":1}]");
  }

  @Test
  @DisplayName("content 为空时退回 reasoning_content（带思考的供应商就这个形状）")
  void fallsBackToReasoningContent() {
    // content() 只负责"取正文 + 清洗"，抠 JSON 是 extractJson 的事
    assertThat(ModelText.content(resp("", "答案就是 [{\"targetAgent\":\"chatAgent\"}]", "stop")))
        .isEqualTo("答案就是 [{\"targetAgent\":\"chatAgent\"}]");
  }

  @Test
  @DisplayName("思考段与竖线控制 token 一律剥掉")
  void stripsAllControlTokens() {
    String messy = "Just answer" + THINK_CLOSE + " more";

    assertThat(ModelText.clean(messy)).isEqualTo("Just answer more");
    assertThat(ModelText.clean(messy)).isEqualTo("Just answer more");
    String thinking = "<" + "thinking" + ">" + "先想一想" + "<" + "/" + "thinking" + ">" + "结论是 42";
    assertThat(ModelText.clean(thinking)).isEqualTo("先想一想结论是 42");
  }

  @Test
  @DisplayName("抠 JSON：解释在前、数组在后，只取那个完整数组")
  void extractsBalancedArrayIgnoringProse() {
    String raw = "好的，结果如下：[{\"intent\":\"chat\",\"targetAgent\":\"chatAgent\"}] 希望有帮助";

    assertThat(ModelText.extractJson(raw))
        .isEqualTo("[{\"intent\":\"chat\",\"targetAgent\":\"chatAgent\"}]");
  }

  @Test
  @DisplayName("模型回两个数组时取第一个完整数组（旧实现会把中间内容一起圈进来）")
  void extractsFirstArrayOnly() {
    String raw =
        "[{\"a\":1}]"
            + System.lineSeparator()
            + "<"
            + "|end|"
            + ">"
            + System.lineSeparator()
            + "[{\"b\":2}]";

    assertThat(ModelText.extractJson(raw)).isEqualTo("[{\"a\":1}]");
  }

  @Test
  @DisplayName("围栏代码块与字符串里的括号都不会干扰")
  void handlesFenceAndInnerBrackets() {
    String fenced =
        "```json"
            + System.lineSeparator()
            + "[{\"text\":\"a]b\"}]"
            + System.lineSeparator()
            + "```";
    assertThat(ModelText.extractJson(fenced)).isEqualTo("[{\"text\":\"a]b\"}]");
  }

  @Test
  @DisplayName("没有 JSON 时返回清洗后的原文，交给调用方处理")
  void noJsonReturnsCleanText() {
    assertThat(ModelText.extractJson("就是一段散文" + END_TOKEN)).isEqualTo("就是一段散文");
  }
}
