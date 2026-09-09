package com.yangyun.app;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 集成测试：webEnvironment 必须用 RANDOM_PORT 启动真实 Servlet 容器。
 *
 * <p>默认的 MOCK 环境使用 MockServletContext，不含 jakarta.websocket.server.ServerContainer 属性，
 * 会导致 WebSocketConfig#CreateWebSocketContainer（ServletServerContainerFactoryBean）初始化失败，
 * 进而整个 ApplicationContext 加载失败。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppApplicationTests {

    @Test
    void contextLoads() {
    }
    @Test
    void test(){

            String exampleValue = """
            {
              "name": "demo_tool",
              "description": "演示用自定义工具",
              "schemaJson": "{\"type\":\"object\",\"properties\":{\"input\":{\"type\":\"string\"}}}",
              "allowedAgents": ["agent_01"],
              "sync": true,
              "fixedResult": "{\"result\":\"hello demo\"}"
            }
            """;
            System.out.println(exampleValue);

    }

}
