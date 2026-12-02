package com.gisnomad.vgs.crypto;

import com.gisnomad.vgs.crypto.CryptoProperties.Remote;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 第三方加密机适配器 —— 回答"能否配合 MyBatis 调用第三方接口加解密"：
 *
 * 能。TypeHandler 在读写数据库字段时同步调用本适配器，本适配器通过 HTTP
 * 调用加密机。密钥留在加密机内，应用只持有 appId/appKey，满足密评"密钥不出卡"。
 *
 * 代价（必须在设计时就处理，见 docs/encryption-design.md）：
 * 1. 每字段每次读写都是一次 HTTP —— 批量查询会产生 N×M 次调用，必须做缓存/批量接口
 * 2. 加密机抖动会拖垮业务 —— 必须设超时 + 降级策略（明文透传 or 本地 SM4 兜底）
 * 3. 返回密文要能携带算法版本，便于密钥轮换
 *
 * 当前是完整可运行的调用骨架；对接具体厂商时改 doCall() 的请求/响应字段即可。
 */
public class RemoteHsmCipher implements DataCipher {

    private final Remote cfg;
    private final RestTemplate rest;
    private final String name;

    public RemoteHsmCipher(Remote cfg) {
        this.cfg = cfg;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(cfg.getConnectTimeoutMs());
        factory.setReadTimeout(cfg.getReadTimeoutMs());
        this.rest = new RestTemplate(factory);
        this.name = "HSM";
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("appId", cfg.getAppId());
        req.put("appKey", cfg.getAppKey());
        req.put("alg", "SM4");
        req.put("data", toBase64(plain));
        Map<?, ?> resp = doCall(cfg.getEncryptPath(), req);
        return asString(resp, "cipher");
    }

    @Override
    public String decrypt(String cipher) {
        if (cipher == null) {
            return null;
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("appId", cfg.getAppId());
        req.put("appKey", cfg.getAppKey());
        req.put("alg", "SM4");
        req.put("cipher", cipher);
        Map<?, ?> resp = doCall(cfg.getDecryptPath(), req);
        return fromBase64(asString(resp, "data"));
    }

    /** 厂商协议适配点：按加密机 API 改这里的路径、参数与响应解析 */
    @SuppressWarnings("unchecked")
    private Map<?, ?> doCall(String path, Map<String, Object> req) {
        try {
            Map<?, ?> resp = rest.postForObject(cfg.getUrl() + path, req, Map.class);
            if (resp == null || !Boolean.TRUE.equals(resp.get("success"))) {
                throw new CryptoException("加密机返回失败: " + (resp == null ? "空响应" : resp.get("message")));
            }
            return resp;
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("加密机调用失败: " + e.getMessage(), e);
        }
    }

    private String asString(Map<?, ?> resp, String key) {
        Object v = resp.get(key);
        if (v == null) {
            throw new CryptoException("加密机响应缺少字段: " + key);
        }
        return String.valueOf(v);
    }

    private String toBase64(String plain) {
        return java.util.Base64.getEncoder().encodeToString(
                plain.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private String fromBase64(String b64) {
        return new String(java.util.Base64.getDecoder().decode(b64),
                java.nio.charset.StandardCharsets.UTF_8);
    }
}
