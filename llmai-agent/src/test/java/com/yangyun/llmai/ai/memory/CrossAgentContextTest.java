package com.yangyun.llmai.ai.memory;

import com.yangyun.llmai.ai.fixture.TestGraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 「统一会话、上下文共享」的核心测试：同一个 sessionId 里换 Agent 时，
 * 其它 Agent 已确认的事实要共享给当前 Agent（解决「chatAgent 聊完景点 → blogAgent
 * 写博客却不知道“这两个景点”指什么」的问题）。
 */
@DisplayName("跨 Agent 上下文共享：同会话里其它助手的事实要送进来")
class CrossAgentContextTest {

    @Test
    @DisplayName("同 session 换 Agent：能看到其它 Agent 的 facts，且不把自己的 facts 再重复塞一次")
    void sharesFactsFromOtherAgentsInSameSession() {
        TestGraph graph = TestGraph.create().withSemanticMemory();
        String session = "sess-cross";

        SemanticMemory chatMemory = new SemanticMemory(session, "chatAgent");
        chatMemory.setFacts(List.of(
                "推荐景点：大峡谷国家公园、纽约自由女神像",
                "补充推荐：黄石国家公园、1 号公路"));
        graph.memory.saveSemantic(chatMemory);

        String ctxForBlog = graph.semanticMemory.crossAgentContext(session, "blogAgent");

        assertThat(ctxForBlog)
                .contains("通用助手")               // 来源标了人性化名字
                .contains("大峡谷国家公园")          // facts 真的带进来了
                .contains("自由女神像")
                .contains("不是用户本轮的新指令");    // 明确这是已知信息
    }

    @Test
    @DisplayName("边界：没有其它 Agent / 语义记忆关闭 / 当前 Agent 自身，都不产出共享块")
    void returnsNullWhenNothingToShare() {
        TestGraph graph = TestGraph.create().withSemanticMemory();
        String session = "sess-empty";

        // 没有任何记录
        assertThat(graph.semanticMemory.crossAgentContext(session, "blogAgent")).isNull();

        // 只有自己一条记录：自己的 facts 不能重复喂给自己
        SemanticMemory blogMemory = new SemanticMemory(session, "blogAgent");
        blogMemory.setFacts(List.of("自己已经知道的事"));
        graph.memory.saveSemantic(blogMemory);
        assertThat(graph.semanticMemory.crossAgentContext(session, "blogAgent")).isNull();

        // 语义记忆关闭时也不产出
        TestGraph off = TestGraph.create(); // 默认 semanticProps.enabled=false
        SemanticMemory chat = new SemanticMemory("x", "chatAgent");
        chat.setFacts(List.of("A"));
        off.memory.saveSemantic(chat);
        assertThat(off.semanticMemory.crossAgentContext("x", "blogAgent")).isNull();
    }
}