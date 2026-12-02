package com.gisnomad.vgs.crypto;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;

/**
 * 加解密门面。TypeHandler 只调这里，不关心底层是本地 SM4 还是加密机。
 *
 * 密文格式：ENC[SM4:v1]:<base64 密文>
 *   - 带算法+版本：将来换算法/换密钥时，可按前缀识别旧数据并批量重加密
 *   - 无前缀的存量明文：原样返回，实现"开着开关也能读老数据"
 */
@Service
public class CryptoService {

    /** 密文前缀标记，用于区分明文 */
    public static final String PREFIX_START = "ENC[";
    public static final String PREFIX_END = "]:";
    private static final String LEGACY = "PLAIN:";

    @Autowired
    private CryptoProperties props;

    private DataCipher cipher;
    private String fullPrefix;

    @PostConstruct
    public void init() {
        // 注入到 TypeHandler 的静态引用（不能让 TypeHandler 自己 @Component，
        // 否则 MyBatis-Plus 会把 <String> 泛型注册成全局默认处理器，误伤所有字符串）
        EncryptTypeHandler.setCryptoService(this);

        String provider = props.getProvider() == null ? "local" : props.getProvider().toLowerCase();
        if ("remote".equals(provider)) {
            this.cipher = new RemoteHsmCipher(props.getRemote());
        } else {
            this.cipher = new LocalSm4Cipher(props.getLocal().getKey(), props.getLocal().getIv());
        }
        this.fullPrefix = PREFIX_START + props.getAlgorithm() + ":" + props.getVersion() + PREFIX_END;
    }

    /** 是否开启加密（关闭时明文透传，用于存量库平滑迁移） */
    public boolean isEnabled() {
        return props.isEnabled();
    }

    /** 加密：明文 -> 带版本前缀的密文 */
    public String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) {
            return plain;
        }
        if (!props.isEnabled() || isCipherText(plain)) {
            return plain;
        }
        return fullPrefix + cipher.encrypt(plain);
    }

    /**
     * 解密：带本系统前缀的密文 -> 明文；存量明文原样返回。
     * 无前缀直接返回（兼容历史明文数据），不需要停机迁移。
     */
    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty() || !props.isEnabled()) {
            return stored;
        }
        if (!stored.startsWith(PREFIX_START)) {
            return stored;   // 存量明文
        }
        String inner = stripPrefix(stored);
        if (inner == null) {
            return stored;   // 不认识的前缀，原样返回，避免误伤
        }
        try {
            return cipher.decrypt(inner);
        } catch (CryptoException e) {
            // 解密失败不抛给业务层：记录明文标记，避免一条脏数据导致整页查询失败
            return LEGACY + stored;
        }
    }

    /** 判断是否为带前缀的密文 */
    public boolean isCipherText(String value) {
        return value != null && value.startsWith(PREFIX_START);
    }

    /** 去掉前缀，取出内层密文；版本不匹配返回 null */
    private String stripPrefix(String stored) {
        int end = stored.indexOf(PREFIX_END);
        if (end < 0) {
            return null;
        }
        String header = stored.substring(PREFIX_START.length(), end);
        String expected = props.getAlgorithm() + ":" + props.getVersion();
        if (!expected.equals(header)) {
            return null;   // 算法/版本不匹配：交给上层原样返回，待迁移
        }
        return stored.substring(end + PREFIX_END.length());
    }

    /** 当前实现名，便于运维自检 */
    public String providerName() {
        return cipher == null ? "not-initialized" : cipher.name();
    }
}
