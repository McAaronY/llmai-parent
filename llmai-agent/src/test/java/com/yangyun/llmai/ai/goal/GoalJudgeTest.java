package com.yangyun.llmai.ai.goal;

import com.yangyun.llmai.ai.fixture.TestGraph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Goal Judge 的 fail-closed 行为测试（Fix C）。
 *
 * <p>背景：Goal Loop 的作用是「模型空回答时自动再催一轮」。旧实现里判断器一旦不可用
 * 或抛异常，就 {@code continueWith("继续执行")}，等于在不知道目标是否达成的情况下
 * 继续续轮。判断器本身挂了时这尤其危险——每轮都失败、每轮都「默认继续」，
 * 最多白烧 {@code max-auto-continues} 次 LLM 调用，用户只是干等。</p>
 *
 * <p>这里的约定：<b>不确定就停</b>。停下的代价是本轮少催一次（用户随时可以再问），
 * 继续的代价是成倍的延迟和费用，两者不对称。</p>
 */
@DisplayName("目标判断器：不可用/异常时 fail-closed")
class GoalJudgeTest {

    private TestGraph graph;
    private GoalProperties props;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        props = new GoalProperties();
        props.setEnabled(true);
    }

    /** 用给定 provider 构造判断器（provider 决定 chatClient 是否可用） */
    private GoalJudge judgeWith(ObjectProvider<com.yangyun.llmai.ai.client.LlmChatClient> provider) {
        return new GoalJudge(provider, props);
    }

    /** chatClient 不可用的 provider */
    private static ObjectProvider<com.yangyun.llmai.ai.client.LlmChatClient> emptyProvider() {
        return new StaticListableBeanFactory().getBeanProvider(
                com.yangyun.llmai.ai.client.LlmChatClient.class);
    }

    /** chatClient 可用的 provider */
    private ObjectProvider<com.yangyun.llmai.ai.client.LlmChatClient> availableProvider() {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("chatClient", graph.chatClient);
        return factory.getBeanProvider(com.yangyun.llmai.ai.client.LlmChatClient.class);
    }

    private GoalJudgement judge(GoalJudge judge, int continueCount) {
        return judge.judge("帮用户查到珠海天气", List.of(), "空回答", continueCount,
                "chatAgent", "通用对话助手");
    }

    @Test
    @DisplayName("LlmChatClient 不可用：停止续轮，不再「默认继续」")
    void stopsWhenChatClientUnavailable() {
        GoalJudgement j = judge(judgeWith(emptyProvider()), 0);

        assertThat(j.shouldContinue())
                .as("判断器不可用时不能默认继续，否则等于无依据烧 LLM 额度")
                .isFalse();
        assertThat(j.reason()).contains("不可用");
    }

    @Test
    @DisplayName("判断器返回非法 JSON：停止续轮")
    void stopsWhenResponseUnparsable() {
        // 模型没按协议输出 JSON，parseJudgement 会抛异常
        graph.http.script("我觉得还是再试一次吧");

        GoalJudgement j = judge(judgeWith(availableProvider()), 0);

        assertThat(j.shouldContinue())
                .as("模型没在认真判断时，不能把它的输出当成「还有事没做」的依据")
                .isFalse();
        assertThat(j.reason()).contains("解析失败");
    }

    @Test
    @DisplayName("判断器请求抛异常：停止续轮")
    void stopsWhenChatThrows() {
        graph.http.script("__THROW_TIMEOUT__");

        GoalJudgement j = judge(judgeWith(availableProvider()), 0);

        assertThat(j.shouldContinue())
                .as("判断器异常时继续续轮，会每轮再异常一次，把 max-auto-continues 全烧完")
                .isFalse();
    }

    @Test
    @DisplayName("续轮次数已达上限：停止（启动前检查，不调用模型）")
    void stopsAtMaxAutoContinues() {
        props.setMaxAutoContinues(2);

        GoalJudgement j = judge(judgeWith(availableProvider()), 2);

        assertThat(j.shouldContinue()).isFalse();
        assertThat(j.reason()).contains("最大自动续轮限制");
        // 达到上限时不应该再浪费一次判断模型调用
        assertThat(graph.http.capturedRequests).isEmpty();
    }

    @Test
    @DisplayName("模型明确说 shouldContinue:true 才继续")
    void continuesOnlyWhenModelSaysSo() {
        graph.http.script("""
                {"shouldContinue":true,"reason":"天气工具还没返回结果，需要再调一次",
                 "nextActionHint":"先用 queryWeather 查珠海","goalAchieved":false,"goalImpossible":false}
                """);

        GoalJudgement j = judge(judgeWith(availableProvider()), 0);

        assertThat(j.shouldContinue()).isTrue();
        assertThat(j.nextActionHint()).isEqualTo("先用 queryWeather 查珠海");
    }
}
