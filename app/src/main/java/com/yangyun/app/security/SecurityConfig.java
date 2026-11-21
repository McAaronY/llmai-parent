package com.yangyun.app.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.OncePerRequestFilter;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.module.auth.LoginSession;
import com.yangyun.app.module.auth.LoginSessionStore;
import com.yangyun.app.module.auth.LoginSessionStoreUnavailableException;
import com.yangyun.llmai.common.config.AppProperties;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.security.JwtService;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 安全配置：
 * <ul>
 * <li>/api/public/**、/api/auth/**、Swagger 免鉴权；</li>
 * <li>/api/** 需 Bearer JWT；/api/admin/** 需 admin 角色；</li>
 * <li>单协议解码器：HS256（JwtService 签发，claims: user_id/username/role）；</li>
 * <li>认证失败 401 {"code":401,...}，权限不足 403 {"code":403,"message":"需要管理员权限"}。</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final ObjectMapper objectMapper;

    public SecurityConfig(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder,
            Converter<Jwt, ? extends AbstractAuthenticationToken> jwtAuthenticationConverter,
            UserMapper userMapper, RbacPermissionFilter rbacPermissionFilter,
            LoginSessionStore loginSessionStore) throws Exception {
        http.csrf(csrf -> csrf.disable()).cors(cors -> {
        }).sessionManagement(
                session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // /api/auth/me + /api/auth/password 必须登录后才能访问：
                        // 单独严格，剩余 /api/auth/** 仍走 permitAll（login/register 等）
                        .requestMatchers(HttpMethod.GET, "/api/auth/me").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/auth/password").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/auth/logout").authenticated()
                        .requestMatchers("/api/public/**", "/api/auth/**", "/swagger-ui/**",
                                "/swagger-ui.html", "/v3/api-docs/**", "/swagger-resources/**",
                                "/webjars/**", "/actuator/**", "/error")
                        .permitAll()
                        // 博客公开接口：游客可浏览已发布博客与评论
                        .requestMatchers(HttpMethod.GET, "/api/blog/posts", "/api/blog/posts/*",
                                "/api/blog/posts/*/comments")
                        .permitAll().requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // Bot 后台管理：仅管理员可操作禁言/配置/排行等
                        .requestMatchers("/api/bot/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").authenticated().anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        // 认证失败：401 + JSON body（迁移规格 5.2）
                        .authenticationEntryPoint((req, resp, e) -> {
                            String header = req.getHeader("Authorization");
                            String msg = (header != null && header.startsWith("Bearer "))
                                    ? "Invalid or expired token"
                                    : "Authorization header is required";
                            writeJson(resp, HttpStatus.UNAUTHORIZED, msg);
                        })
                        // 权限不足：403 + 需要管理员权限（迁移规格 5.3）
                        .accessDeniedHandler(
                                (req, resp, e) -> writeJson(resp, HttpStatus.FORBIDDEN, "需要管理员权限")))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(jwtDecoder)
                        .jwtAuthenticationConverter(jwtAuthenticationConverter)))
                // JWT 验签通过后回查登录态：优先 Redis 会话，Redis 不可用时回退数据库校验
                .addFilterAfter(new UserExistenceCheckFilter(userMapper, objectMapper, loginSessionStore),
                        BearerTokenAuthenticationFilter.class)
                // RBAC 细粒度权限：按接口权限点校验用户角色
                .addFilterAfter(rbacPermissionFilter,
                        UserExistenceCheckFilter.class);
        return http.build();
    }

    /** JWT 解码器：HS256，密钥与 JwtService 同源。 */
    @Bean
    public JwtDecoder jwtDecoder(@Qualifier("hubJwtKey") SecretKey hubKey) {
        return NimbusJwtDecoder.withSecretKey(hubKey).macAlgorithm(MacAlgorithm.HS256).build();
    }

    /** 新 token 的 HS256 密钥（与 JwtService 同源）。 */
    @Bean(name = "hubJwtKey")
    public SecretKey hubJwtKey(AppProperties props) {
        return Keys.hmacShaKeyFor(props.getJwtSecret().getBytes(StandardCharsets.UTF_8));
    }

    @Bean
    public Converter<Jwt, ? extends AbstractAuthenticationToken> jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new CustomJwtGrantedAuthoritiesConverter());
        return converter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** 角色提取：读取 roles 数组 + role 字符串，统一转大写（role=admin → ROLE_ADMIN）。 */
    public static class CustomJwtGrantedAuthoritiesConverter
            implements Converter<Jwt, Collection<GrantedAuthority>> {
        @Override
        public Collection<GrantedAuthority> convert(Jwt jwt) {
            Set<GrantedAuthority> authorities = new HashSet<>();
            // 多角色：优先读 roles 数组 claim（RBAC 多角色）；兼容旧 token 的单 role 字段
            Object rolesClaim = jwt.getClaims().get("roles");
            if (rolesClaim instanceof Collection<?> list) {
                for (Object o : list) {
                    if (o != null && !o.toString().isBlank()) {
                        authorities.add(new SimpleGrantedAuthority(
                                "ROLE_" + o.toString().trim().toUpperCase()));
                    }
                }
            } else {
                String role = jwt.getClaimAsString("role");
                if (role != null && !role.isBlank()) {
                    // hasRole("ADMIN") 要求 ROLE_ADMIN；历史签发的 role 为小写 admin，必须归一化
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + role.trim().toUpperCase()));
                }
            }
            return authorities;
        }
    }

    private void writeJson(HttpServletResponse resp, HttpStatus status, String message)
            throws IOException {
        resp.setStatus(status.value());
        resp.setContentType(MediaType.APPLICATION_JSON_VALUE);
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(resp.getWriter(),
                Map.of("code", status.value(), "message", message));
    }

    /**
     * 登录态回查过滤器（对应认证中间件第 5 步）。
     *
     * <p>优先用 Redis 登录会话校验：会话存在且 {@code passwordVersion} 一致 → 放行且本次请求零数据库查询；
     * 会话不存在 → 401（已登出/已改密/已过期）；Redis 不可用 → 回退原有数据库校验，
     * 避免 Redis 故障导致全站登录态失效。</p>
     */
    static class UserExistenceCheckFilter extends OncePerRequestFilter {

        private static final org.slf4j.Logger log =
                org.slf4j.LoggerFactory.getLogger(UserExistenceCheckFilter.class);

        private final UserMapper userMapper;
        private final ObjectMapper objectMapper;
        private final LoginSessionStore loginSessionStore;

        UserExistenceCheckFilter(UserMapper userMapper, ObjectMapper objectMapper,
                LoginSessionStore loginSessionStore) {
            this.userMapper = userMapper;
            this.objectMapper = objectMapper;
            this.loginSessionStore = loginSessionStore;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain chain) throws ServletException, IOException {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (!(auth instanceof JwtAuthenticationToken jwtAuth) || !auth.isAuthenticated()) {
                chain.doFilter(request, response);
                return;
            }
            Jwt jwt = jwtAuth.getToken();
            // 注意：不能用 jwt.getIssuer()，它会把 iss 强转为 java.net.URL，
            // 而 ISSUER="go-web-server" 不是合法 URL 会抛 IllegalArgumentException
            String issuer = jwt.getClaimAsString("iss");
            if (!JwtService.ISSUER.equals(issuer == null ? "" : issuer)) {
                // 历史 AI token 不受本过滤器约束
                chain.doFilter(request, response);
                return;
            }
            Long userId = ((Number) jwt.getClaims().getOrDefault("user_id", 0)).longValue();
            String username = jwt.getClaimAsString("username");
            if (userId == 0 || username == null || username.isBlank()) {
                writeUnauthorized(response, "Invalid token claims");
                return;
            }
            int tokenPasswordVersion =
                    ((Number) jwt.getClaims().getOrDefault("password_version", 0)).intValue();

            Optional<LoginSession> session;
            try {
                session = loginSessionStore.find(jwt.getTokenValue());
            } catch (LoginSessionStoreUnavailableException e) {
                log.warn("Redis 登录会话不可用，回退数据库校验: {}", e.getMessage());
                if (passesDatabaseCheck(response, username, tokenPasswordVersion)) {
                    chain.doFilter(request, response);
                }
                return;
            }
            if (session.isEmpty()) {
                // Redis 正常但没有会话：已登出 / 改密 / 过期（含上线前签发的存量 token）
                writeUnauthorized(response, "Session expired, please login again");
                return;
            }
            if (session.get().passwordVersion() != tokenPasswordVersion) {
                writeUnauthorized(response, "Password changed, please login again");
                return;
            }
            chain.doFilter(request, response);
        }

        /** Redis 不可用时的兜底校验：通过返回 {@code true}；不通过已写入 401 响应。 */
        private boolean passesDatabaseCheck(HttpServletResponse response, String username,
                int tokenPasswordVersion) throws IOException {
            if (countByUsername(username) <= 0) {
                writeUnauthorized(response, "User does not exist");
                return false;
            }
            if (currentPasswordVersion(username) != tokenPasswordVersion) {
                writeUnauthorized(response, "Password changed, please login again");
                return false;
            }
            return true;
        }

        private long countByUsername(String username) {
            return userMapper.selectCount(
                    new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username));
        }

        /** 取该用户当前 DB 里的 passwordVersion（null 当 0）。 */
        private int currentPasswordVersion(String username) {
            UserEntity u = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                    .select(UserEntity::getPasswordVersion).eq(UserEntity::getUsername, username));
            if (u == null || u.getPasswordVersion() == null) {
                return 0;
            }
            return u.getPasswordVersion();
        }

        private void writeUnauthorized(HttpServletResponse resp, String message)
                throws IOException {
            resp.setStatus(HttpStatus.UNAUTHORIZED.value());
            resp.setContentType(MediaType.APPLICATION_JSON_VALUE);
            resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(resp.getWriter(), Map.of("code", 401, "message", message));
        }
    }
}
