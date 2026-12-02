package com.gisnomad.vgs.auth.domain;

import jakarta.validation.constraints.NotBlank;

/** 登录请求。支持密码明文（内层自动做老算法兼容）或 sso 票据 */
public class LoginRequest {
    @NotBlank(message = "用户名不能为空")
    private String username;

    /** local 模式为明文密码；sso 模式可放 ticket */
    private String password;

    /** 前端若已按老规则做过 base64+尾串混淆，置 true 让后端先解码 */
    private boolean encoded;

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public boolean isEncoded() { return encoded; }
    public void setEncoded(boolean encoded) { this.encoded = encoded; }
}
