package com.gisnomad.vgs.auth;

/** 认证失败异常，统一由 Controller 转成 401 */
public class AuthException extends RuntimeException {
    public AuthException(String message) { super(message); }
    public AuthException(String message, Throwable cause) { super(message, cause); }
}
