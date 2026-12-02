package com.gisnomad.vgs.common;

import java.util.UUID;

/**
 * 统一响应包裹。前后端分离后所有接口统一走这个结构。
 * code=0 成功，非 0 为业务码；HTTP 状态码仍语义化。
 */
public class ApiResponse<T> {
    public int code;
    public String message;
    public T data;
    public String traceId;

    public ApiResponse() {}

    public ApiResponse(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data);
    }

    public static <T> ApiResponse<T> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> fail(int code, String message) {
        return new ApiResponse<>(code, message, null);
    }
}
