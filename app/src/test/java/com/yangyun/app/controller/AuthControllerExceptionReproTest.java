package com.yangyun.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.auth.UserService;
import com.yangyun.llmai.auth.oauth.OAuthService;
import com.yangyun.llmai.common.security.JwtService;
import com.yangyun.llmai.common.web.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 复现："密码错误时 BusinessException 没生效"。
 *
 * <p>此测试仅切片加载 MVC 层（AuthController + GlobalExceptionHandler），
 * 不启动 Security / WebSocket 等重组件，跑得快、结果干净。</p>
 *
 * <p>用例：POST /auth/login 用错误密码 → UserService 抛 BusinessException(400)
 *  → 期望 GlobalExceptionHandler 捕获，返回 200 + {code:400, message:"Invalid username or password"}</p>
 */
@WebMvcTest(controllers = AuthController.class)
@AutoConfigureMockMvc(addFilters = false)   // 暂时关掉 Security 过滤器，只看 MVC 自身行为
class AuthControllerExceptionReproTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private JwtService jwtService;

    @MockitoBean
    private OAuthService oauthService;

    /** 只用于解析响应文本做断言；@WebMvcTest 切片不会加载 app 自己的 JacksonConfig，故不注入 bean。 */
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void wrongPassword_businessExceptionShouldBeMappedToCode400() throws Exception {
        // 1. 让 UserService.login 抛 BusinessException(400)
        when(userService.login(anyString(), anyString()))
                .thenThrow(new BusinessException(400, "Invalid username or password"));

        // 2. 发请求
        MvcResult result = mockMvc.perform(post("/auth/login")
                        .contentType("application/json")
                        .content("{\"username\":\"alice\",\"password\":\"bad\"}"))
                .andReturn();

        // 3. 打印实际响应（debug 用）
        int status = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString();
        System.out.println("[REPRO] HTTP status = " + status);
        System.out.println("[REPRO] body = " + body);

        // 4. 断言：异常确实被映射成 {code:400, message:"Invalid username or password"}
        //    如果这条断言失败 → 说明 GlobalExceptionHandler 没生效
        assertThat(status).isEqualTo(200);
        assertThat(body).contains("\"code\":400");
        assertThat(body).contains("\"message\":\"Invalid username or password\"");

        // 5. 再用 Jackson 解一遍，确认响应结构就是规范的 {code, message, data}（data 为 null）
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("code").asInt()).isEqualTo(400);
        assertThat(json.get("message").asText()).isEqualTo("Invalid username or password");
        assertThat(json.has("data")).isTrue();
        assertThat(json.get("data").isNull()).isTrue();
    }
}