package com.jobcompass.common;

/** 统一响应外壳 {code, message, data}；code 非 0 为业务错误。 */
public record ApiResponse<T>(int code, String message, T data) {
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data);
    }

    public static ApiResponse<Object> error(int code, String message) {
        return new ApiResponse<>(code, message, null);
    }
}
