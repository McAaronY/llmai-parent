package com.yangyun.app.controller;

import java.time.Instant;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.yangyun.app.module.auth.LoginSession;
import com.yangyun.app.module.auth.LoginSessionStore;
import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.auth.UserService;
import com.yangyun.llmai.auth.dto.CurrentUserResponse;
import com.yangyun.llmai.auth.oauth.OAuthService;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.security.JwtService;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.rbac.service.RbacService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequestMapping("/api/auth")
@Slf4j
@Tag(name = "认证", description = "注册 / 登录（JWT 签发）")
public class AuthController {

    private final UserService userService;
    private final JwtService jwtService;
    private final OAuthService oauthService;
    private final RbacService rbacService;
    private final LoginSessionStore loginSessionStore;

    public AuthController(UserService userService, JwtService jwtService, OAuthService oauthService,
            RbacService rbacService, LoginSessionStore loginSessionStore) {
        this.userService = userService;
        this.jwtService = jwtService;
        this.oauthService = oauthService;
        this.rbacService = rbacService;
        this.loginSessionStore = loginSessionStore;
    }

    /** User-Agent 最长保留字符数，防止超长请求头撑大 Redis 会话值 */
    private static final int MAX_USER_AGENT_CHARS = 256;

    public record LoginRequest(
            @NotBlank(message = "username 必填") String username,
            @NotBlank(message = "password 必填") String password) {
    }

    public record RegisterRequest(
            @NotBlank(message = "username 必填") @Size(min = 3, message = "username 长度不能少于 3 位") String username,
            @NotBlank(message = "password 必填") @Size(min = 8, message = "password 长度不能少于 8 位") String password) {
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "oldPassword 必填") String oldPassword,
            @NotBlank(message = "newPassword 必填") @Size(min = 8, message = "newPassword 长度不能少于 8 位") String newPassword) {
    }

    /** 登录成功载荷：data.token / data.expires / data.role（结构保持不变）。 */
    public record LoginResponse(String token, long expires, String role) {
    }

    @PostMapping("/login")
    @Operation(summary = "登录签发 JWT")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest req,
            HttpServletRequest httpRequest) {
        var user = userService.login(req.username(), req.password());
        // 携带 passwordVersion 用于"改密后让旧 token 失效"
        int pv = user.getPasswordVersion() == null ? 0 : user.getPasswordVersion();
        // 合并 RBAC 多角色：users.role 主角色 + rbac_user_role 附加角色 → roles 数组写入 JWT
        java.util.Set<String> extraRoles = rbacService.listUserRoleCodes(user.getId());
        String token = jwtService.generate(user.getId(), user.getUsername(), user.getRole(), extraRoles, pv);
        long expires = Instant.now().getEpochSecond() + JwtService.EXPIRE_SECONDS;
        // 登录信息写 Redis：后续请求以 Redis 会话为准，登出/改密可让 token 立即失效
        loginSessionStore.save(new LoginSession(
                user.getId(),
                user.getUsername(),
                user.getRole(),
                pv,
                Instant.now(),
                Instant.ofEpochSecond(expires),
                clientIp(httpRequest),
                userAgent(httpRequest)), token);
        // 登录凭证放在 data 下，前端从 data.token / data.expires / data.role 取
        return Resp.ok(new LoginResponse(token, expires, user.getRole()));
    }

    /**
     * 退出登录：删除 Redis 里当前 token 对应的会话，token 立即失效。
     * <p>Redis 故障时仍返回成功（前端清除本地 token 即可完成登出），见 {@link LoginSessionStore#delete}。</p>
     */
    @PostMapping("/logout")
    @Operation(summary = "退出登录（删除服务端会话）")
    public Result<Void> logout() {
        String token = SecurityUtils.getCurrentToken();
        if (token == null) {
            throw BusinessException.badRequest("未登录");
        }
        loginSessionStore.delete(token);
        return Resp.okMsg("已退出登录");
    }

    /** 登录来源 IP：反向代理场景优先取 X-Forwarded-For 首个地址。 */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr == null ? "" : remoteAddr;
    }

    /** 登录来源 User-Agent，超长截断，避免异常请求头撑大 Redis 值。 */
    private static String userAgent(HttpServletRequest request) {
        String userAgent = request.getHeader("User-Agent");
        if (userAgent == null) {
            return "";
        }
        return userAgent.length() > MAX_USER_AGENT_CHARS
                ? userAgent.substring(0, MAX_USER_AGENT_CHARS)
                : userAgent;
    }

    @PostMapping("/register")
    @Operation(summary = "注册新用户")
    public Result<Void> register(@Valid @RequestBody RegisterRequest req) {
        userService.register(req.username(), req.password());
        return Resp.okMsg("User registered successfully");
    }

    /**
     * 修改密码。
     * <p>
     * 需要登录态：用户名从 SecurityContext 拿，不接受请求体里传 username（防越权改他人密码）。
     * 修改成功后该用户所有未过期的 JWT 都会失效，前端应引导其用新密码重新登录。
     * </p>
     */
    @PutMapping("/password")
    @Operation(summary = "修改当前登录用户密码（成功后旧 JWT 失效）")
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        String username = SecurityUtils.getCurrentUsername();
        if ("anonymous".equals(username)) {
            throw BusinessException.badRequest("未登录");
        }
        userService.changePassword(username, req.oldPassword(), req.newPassword());
        return Resp.okMsg("密码修改成功，请重新登录");
    }

    /**
     * 获取当前登录用户信息（来自 JWT + DB）。
     * <p>
     * 需要 Bearer Token：
     * {@code userId/username/role/issuedAt/expiresAt} 直接来自 JWT claims，
     * {@code passwordVersion} 实时查 DB —— 让前端在改密后能通过本接口确认新 token 已生效。
     * </p>
     * <p>
     * 返回体结构（统一 {@link Result} 格式）：
     * 
     * <pre>
     * { "code": 200,
     *   "message": "ok",
     *   "data": {
     *     "userId": 1, "username": "xiaoyang", "role": "admin",
     *     "passwordVersion": 3, "issuedAt": 1762128000, "expiresAt": 1762135200
     *   }
     * }
     * </pre>
     * 
     * 后续追加字段（avatar、email 等）只动 {@link CurrentUserResponse}，
     * 外层 {@code data} 包装路径不变，前端解析路径稳定。
     * </p>
     */
    @GetMapping("/me")
    @Operation(summary = "获取当前登录用户信息")
    public Result<CurrentUserResponse> me() {
        Map<String, Object> claims = SecurityUtils.getCurrentUserClaims();
        if (claims.isEmpty()) {
            // SecurityConfig 已把 /auth/me 设为 authenticated()，
            // 走到这里说明已通过 JWT 校验；claims 为空属异常情况
            throw BusinessException.badRequest("未登录");
        }
        String username = SecurityUtils.getCurrentUsername();
        UserEntity user = userService.findByUsername(username);
        if (user == null) {
            // 极端：token 还有效但 DB 已被删 → 强制重新登录
            throw BusinessException.badRequest("用户不存在");
        }
        CurrentUserResponse data = CurrentUserResponse.of(
                user,
                claims.get("user_id"),
                claims.get("iat"),
                claims.get("exp"));
        return Resp.ok(data);
    }

}