package com.gisnomad.vgs.auth.domain;

/** 登录结果：JWT + 用户身份。大系统接入后可换成统一认证的 token */
public class LoginResponse {
    private String token;
    private String tokenType = "Bearer";
    private long expiresIn;
    private AuthUser user;

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }
    public String getTokenType() { return tokenType; }
    public void setTokenType(String tokenType) { this.tokenType = tokenType; }
    public long getExpiresIn() { return expiresIn; }
    public void setExpiresIn(long expiresIn) { this.expiresIn = expiresIn; }
    public AuthUser getUser() { return user; }
    public void setUser(AuthUser user) { this.user = user; }
}
