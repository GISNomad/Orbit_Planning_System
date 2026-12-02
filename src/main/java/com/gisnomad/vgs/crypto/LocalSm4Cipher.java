package com.gisnomad.vgs.crypto;

import org.bouncycastle.jce.provider.BouncyCastleProvider;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.Security;
import java.util.Base64;

/**
 * 本地国密 SM4 实现：SM4/CBC/PKCS7Padding。
 * 密钥与 IV 从配置读取生产应由 KMS/环境变量注入，不落代码库。
 */
public class LocalSm4Cipher implements DataCipher {

    private static final String ALGORITHM = "SM4/CBC/PKCS7Padding";
    private final byte[] key;
    private final byte[] iv;

    static {
        if (Security.getProvider("BC") == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    public LocalSm4Cipher(String keyBase64, String ivBase64) {
        this.key = Base64.getDecoder().decode(keyBase64);
        this.iv = Base64.getDecoder().decode(ivBase64);
        if (key.length != 16) {
            throw new IllegalArgumentException("SM4 密钥必须为 16 字节（128 bit），当前 " + key.length);
        }
        if (iv.length != 16) {
            throw new IllegalArgumentException("SM4 IV 长度应为 16 字节，当前 " + iv.length);
        }
    }

    @Override
    public String name() {
        return "SM4";
    }

    @Override
    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }
        try {
            Cipher cipher = Cipher.getInstance(ALGORITHM, "BC");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "SM4"), new IvParameterSpec(iv));
            byte[] out = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new CryptoException("SM4 加密失败", e);
        }
    }

    @Override
    public String decrypt(String cipherText) {
        if (cipherText == null) {
            return null;
        }
        try {
            Cipher cipher = Cipher.getInstance(ALGORITHM, "BC");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "SM4"), new IvParameterSpec(iv));
            byte[] out = cipher.doFinal(Base64.getDecoder().decode(cipherText));
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new CryptoException("SM4 解密失败", e);
        }
    }
}
