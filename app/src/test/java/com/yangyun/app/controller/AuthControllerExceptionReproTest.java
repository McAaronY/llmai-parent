package com.yangyun.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.module.auth.LoginSessionStore;
import com.yangyun.llmai.auth.UserService;
import com.yangyun.llmai.auth.oauth.OAuthService;
import com.yangyun.llmai.common.security.JwtService;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.GlobalExceptionHandler;
import com.yangyun.llmai.rbac.service.RbacService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 复现："密码错误时 BusinessException 没生效"。
 *
 * <p>用 standalone MockMvc（AuthController + GlobalExceptionHandler），
 * 不启动 Spring 上下文 / Security / WebSocket，跑得快、结果干净。</p>
 *
 * <p>用例：POST /api/auth/login 用错误密码 → UserService 抛 BusinessException(400)
 *  → 期望 GlobalExceptionHandler 捕获，返回 200 + {code:400, message:"Invalid username or password"}</p>
 */
@ExtendWith(MockitoExtension.class)
class AuthControllerExceptionReproTest {

    @Mock
    private UserService userService;

    @Mock
    private JwtService jwtService;

    @Mock
    private OAuthService oauthService;

    @Mock
    private RbacService rbacService;

    @Mock
    private LoginSessionStore loginSessionStore;

    private MockMvc mockMvc;

    /** 只用于解析响应文本做断言 */
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        AuthController controller = new AuthController(
                userService, jwtService, oauthService, rbacService, loginSessionStore);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void wrongPassword_businessExceptionShouldBeMappedToCode400() throws Exception {
        // 1. 让 UserService.login 抛 BusinessException(400)
        when(userService.login(anyString(), anyString()))
                .thenThrow(new BusinessException(400, "Invalid username or password"));

        // 2. 发请求
        MvcResult result = mockMvc.perform(post("/api/auth/login")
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
