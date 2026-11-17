package com.yangyun.app.module.auth;

/**
 * Redis 登录会话存储当前不可用（连接失败、超时、集群不可读等）。
 *
 * <p>由 {@link LoginSessionStore} 在捕获 {@code DataAccessException} 后抛出，
 * 调用方（{@code UserExistenceCheckFilter}）据此回退到数据库校验，
 * 避免 Redis 故障导致全站登录态失效。</p>
 */
public class LoginSessionStoreUnavailableException extends RuntimeException {

    public LoginSessionStoreUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}