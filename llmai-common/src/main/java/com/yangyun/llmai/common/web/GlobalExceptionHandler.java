package com.yangyun.llmai.common.web;

import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;

/**
 * 全局异常兜底（对应 Go 版 PanicRecovery 中间件）： 捕获一切未处理异常，记录堆栈日志，返回统一 {@link Result} 结构。
 *
 * <p>
 * 所有返回 body 形如 {@code {"code":N, "message":"...", "data":null}}， 与正常成功响应字段顺序一致，前端可统一从 {@code code}
 * 判业务结果。
 * </p>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务异常：HTTP 200 + body.code 表达错误（保持 Go 版前端兼容约定）。 */
    @ExceptionHandler(BusinessException.class)
    public Result<Void> handleBusiness(BusinessException e) {
        return Result.err(e.getCode(), e.getMessage());
    }

    /** 参数校验失败 → 400 + 校验器错误信息。 */
    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    public Result<Void> handleValidation(BindException e) {
        String msg = "参数校验失败";
        FieldError fe = e.getBindingResult().getFieldError();
        if (fe != null) {
            msg = fe.getDefaultMessage() == null ? fe.getField() + " 参数不合法"
                    : fe.getDefaultMessage();
        }
        return Result.err(400, msg);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public Result<Void> handleConstraint(ConstraintViolationException e) {
        return Result.err(400, e.getConstraintViolations().isEmpty() ? "参数校验失败"
                : e.getConstraintViolations().iterator().next().getMessage());
    }

    @ExceptionHandler({MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class})
    public Result<Void> handleBadRequest(Exception e) {
        return Result.err(400, "请求参数不合法");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Result<Void> handleMaxUpload(MaxUploadSizeExceededException e) {
        return Result.err(400, "上传文件过大");
    }

    /** 兜底：记录完整堆栈，返回统一 500。 */
    @ExceptionHandler(Exception.class)
    public Result<Void> handleAny(Exception e) {
        log.error("未处理异常", e);
        return Result.err(500, "服务器内部错误");
    }
}
