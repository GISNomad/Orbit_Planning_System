package com.gisnomad.vgs.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 认证配置。
 * mode=local 时本系统独立登录；mode=sso 时作为大系统的一部分，由统一认证发号。
 * 两种模式对上层接口一致，切换只改配置。
 */
@Component
@ConfigurationProperties(prefix = "auth")
public class AuthProperties {

    /** local / sso */
    private String mode = "local";

    private Jwt jwt = new Jwt();
    private Sso sso = new Sso();

    public static class Jwt {
        private String secret = "orbit-planning-system-local-jwt-secret-change-me-in-production-32bytes";
        private int expireMinutes = 720;
        private String issuer = "orbit-planning-system";

        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public int getExpireMinutes() { return expireMinutes; }
        public void setExpireMinutes(int expireMinutes) { this.expireMinutes = expireMinutes; }
        public String getIssuer() { return issuer; }
        public void setIssuer(String issuer) { this.issuer = issuer; }
    }

    public static class Sso {
        private String loginUrl;
        private String verifyUrl;
        private String clientId;
        private String clientSecret;
        private int connectTimeoutMs = 3000;
        private int readTimeoutMs = 5000;

        public String getLoginUrl() { return loginUrl; }
        public void setLoginUrl(String loginUrl) { this.loginUrl = loginUrl; }
        public String getVerifyUrl() { return verifyUrl; }
        public void setVerifyUrl(String verifyUrl) { this.verifyUrl = verifyUrl; }
        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
    }

    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public Jwt getJwt() { return jwt; }
    public void setJwt(Jwt jwt) { this.jwt = jwt; }
    public Sso getSso() { return sso; }
    public void setSso(Sso sso) { this.sso = sso; }
}
