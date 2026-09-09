package com.yangyun.llmai.ai.agent;

import com.yangyun.llmai.ai.dto.RouteResult;
import com.yangyun.llmai.ai.fixture.TestGraph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 意图识别 Agent 测试：能力清单组装 / 结果解析 / 降级兜底
 */
class IntentRouterTest {

    private TestGraph graph;
    private IntentRouter router;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        router = graph.intentRouter;

        graph.registry.register(Agent.builder("chatAgent")
                .description("通用对话助手，回答日常问题").build());
        graph.registry.register(Agent.builder("newsAgent")
                .description("查询新闻资讯").systemPrompt("你是新闻助手").build());
    }

    @Test
    @DisplayName("意图识别：解析大模型返回的 JSON 并按置信度排序")
    void recognizeParsesRouteJson() {
        graph.http.script("""
                ```json
                [{"intent":"chat","confidence":0.7,"targetAgent":"chatAgent","toolHint":"none","message":""},
                 {"intent":"news_tool","confidence":0.95,"targetAgent":"newsAgent","toolHint":"dayNews","message":""}]
                ```
                """);

        List<RouteResult> routes = router.recognize("今天的新闻有哪些？");

        assertThat(routes).hasSize(2);
        assertThat(routes.getFirst().targetAgent()).isEqualTo("newsAgent"); // 置信度高的在前
        assertThat(routes.getFirst().toolHint()).isEqualTo("dayNews");
        assertThat(routes.get(1).targetAgent()).isEqualTo("chatAgent");
        assertThat(routes.getFirst().confidence()).isEqualTo(0.95);
    }

    @Test
    @DisplayName("意图识别请求里包含全部已注册 Agent 的能力清单")
    void promptContainsAgentList() throws Exception {
        graph.http.script("""
                [{"intent":"chat","confidence":0.9,"targetAgent":"chatAgent","toolHint":"none","message":""}]
                """);
        router.recognize("你好");

        var request = graph.http.lastRequest();
        String systemPrompt = request.get("messages").get(0).get("content").asText();
        assertThat(systemPrompt)
                .contains("- chatAgent: 通用对话助手，回答日常问题")
                .contains("- newsAgent: 查询新闻资讯");
        assertThat(request.get("model").asText())
                .isEqualTo(graph.props.getDefaultModel()); // 走全局默认模型
    }

    @Test
    @DisplayName("大模型返回非法内容时降级到默认 chatAgent（链路不中断）")
    void fallbackOnBadModelOutput() {
        graph.http.script("抱歉，我不知道该怎么回答");

        List<RouteResult> routes = router.recognize("随便说点什么");

        assertThat(routes).hasSize(1);
        assertThat(routes.getFirst().targetAgent()).isEqualTo(IntentRouter.DEFAULT_AGENT);
        assertThat(routes.getFirst().intent()).isEqualTo("fallback");
    }

    @Test
    @DisplayName("注册中心为空时直接默认路由，不发起 LLM 请求")
    void emptyRegistrySkipsLlm() {
        TestGraph g = TestGraph.create();
        List<RouteResult> routes = g.intentRouter.recognize("你好");

        assertThat(routes).hasSize(1);
        assertThat(routes.getFirst().targetAgent()).isEqualTo(IntentRouter.DEFAULT_AGENT);
        assertThat(g.http.capturedRequests).isEmpty();
    }

    @Test
    @DisplayName("parse: 同时兼容数组与对象两种返回形态")
    void parseBothShapes() {
        assertThat(router.parse("[{\"intent\":\"a\",\"confidence\":0.5,\"targetAgent\":\"x\"}]"))
                .hasSize(1);
        assertThat(router.parse("{\"routeResult\":[{\"intent\":\"b\",\"confidence\":0.5,\"targetAgent\":\"y\"}]}"))
                .hasSize(1);
        assertThat(router.parse("[]")).isEmpty();
    }
}
