package com.gisnomad.vgs.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 加密配置。切换实现（本地 SM4 / 第三方加密机）只改配置，不动业务代码。
 */
@Component
@ConfigurationProperties(prefix = "crypto")
public class CryptoProperties {

    /** 总开关：false 时 TypeHandler 明文透传，用于存量库平滑迁移 */
    private boolean enabled = true;

    /** local / remote */
    private String provider = "local";

    /** 密文前缀算法标识，便于识别与迁移 */
    private String algorithm = "SM4";
    private String version = "v1";

    private Local local = new Local();
    private Remote remote = new Remote();

    public static class Local {
        private String key;   // Base64，32 字节（SM4-128 用前 16 字节）
        private String iv;    // Base64，16 字节

        public String getKey() { return key; }
        public void setKey(String key) { this.key = key; }
        public String getIv() { return iv; }
        public void setIv(String iv) { this.iv = iv; }
    }

    public static class Remote {
        private String url;
        private String encryptPath = "/encrypt";
        private String decryptPath = "/decrypt";
        private String appId;
        private String appKey;
        private int connectTimeoutMs = 3000;
        private int readTimeoutMs = 5000;

        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getEncryptPath() { return encryptPath; }
        public void setEncryptPath(String encryptPath) { this.encryptPath = encryptPath; }
        public String getDecryptPath() { return decryptPath; }
        public void setDecryptPath(String decryptPath) { this.decryptPath = decryptPath; }
        public String getAppId() { return appId; }
        public void setAppId(String appId) { this.appId = appId; }
        public String getAppKey() { return appKey; }
        public void setAppKey(String appKey) { this.appKey = appKey; }
        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getAlgorithm() { return algorithm; }
    public void setAlgorithm(String algorithm) { this.algorithm = algorithm; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public Local getLocal() { return local; }
    public void setLocal(Local local) { this.local = local; }
    public Remote getRemote() { return remote; }
    public void setRemote(Remote remote) { this.remote = remote; }
}
