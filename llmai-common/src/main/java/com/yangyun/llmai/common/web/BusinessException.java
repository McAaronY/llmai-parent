package com.yangyun.llmai.common.web;

import lombok.Getter;

/**
 * 业务异常：携带 body 中的 code 与 message，HTTP 状态保持 200（兼容 Go 版前端约定）。
 */
@Getter
public class BusinessException extends RuntimeException {

    private final int code;

    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
    }

    public static BusinessException badRequest(String message) {
        return new BusinessException(400, message);
    }

    public static BusinessException notFound(String message) {
        return new BusinessException(404, message);
    }

    public static BusinessException serverError(String message) {
        return new BusinessException(500, message);
    }
}
