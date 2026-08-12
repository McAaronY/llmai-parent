package com.yangyun.app.contoller;

import com.yangyun.app.security.jwt.JwtTokenGenerator;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/auth")
@Tag(name = "认证", description = "本地开发用 Token 签发接口")
public class AuthController {

    private final JwtTokenGenerator tokenGenerator;

    public AuthController(JwtTokenGenerator tokenGenerator) {
        this.tokenGenerator = tokenGenerator;
    }

    @PostMapping("/token")
    @Operation(summary = "签发测试 Token", description = "本地开发用，传入用户信息获取 JWT")
    public Map<String, String> issueToken(@RequestBody TokenRequest request) {
        List<String> roles = request.roles() != null ? request.roles() : List.of("user");
        String token = tokenGenerator.generateToken(
                request.userId(),
                request.email(),
                roles
        );
        return Map.of(
                "access_token", token,
                "token_type", "Bearer"
        );
    }

    @GetMapping("/token/demo")
    @Operation(summary = "快速获取 Demo Token", description = "一键获取测试用 JWT Token")
    public Map<String, String> demoToken() {
        String token = tokenGenerator.generateToken(
                "demo-user",
                "demo@llmai.com",
                List.of("user", "admin")
        );
        return Map.of(
                "access_token", token,
                "token_type", "Bearer",
                "usage", "在 Swagger 的 Authorize 输入: Bearer " + token
        );
    }

    public record TokenRequest(
            String userId,
            String email,
            List<String> roles
    ) {}
}
