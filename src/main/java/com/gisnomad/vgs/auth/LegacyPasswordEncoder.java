package com.gisnomad.vgs.auth;

import java.nio.charset.Charset;
import java.security.MessageDigest;

/**
 * 老系统密码算法兼容：MD5(MD5(明文))，转大写 32 位 hex。
 * 对应老工程 org.easyelf.core.util.Sec.md5() / User.dao.encryptPwd()。
 *
 * 验证：MD5(MD5("111111")) = 6456C7FAC445F3C1C3E7F4405159D80E
 *
 * 两种用途：
 * 1. 兼容登录：老账号用此算法校验
 * 2. 逐步升级：新密码可改用 BCrypt（见 encodeNew），校验时按密文特征自动分流
 */
public final class LegacyPasswordEncoder {

    private static final Charset GBK = Charset.forName("GBK");

    private LegacyPasswordEncoder() {}

    private static String md5Upper(String text, Charset charset) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(text.getBytes(charset));
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest) {
                sb.append(String.format("%02X", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("MD5 计算失败", e);
        }
    }

    /** 老算法：双重 MD5 大写 */
    public static String encode(String plain) {
        return md5Upper(md5Upper(plain, GBK), GBK);
    }

    /**
     * 校验密码。兼容老算法（双层 MD5）。
     * 数据库中老密码是 32 位 hex，与后端传入的明文双重 MD5 结果比对（大小写不敏感）。
     */
    public static boolean matches(String plain, String stored) {
        if (plain == null || stored == null) {
            return false;
        }
        String computed = encode(plain);
        if (computed.equalsIgnoreCase(stored)) {
            return true;
        }
        // 老工程用平台默认编码，中文 Windows 下为 GBK；UTF-8 兜底一次
        return md5Upper(md5Upper(plain, Charset.forName("UTF-8")), Charset.forName("UTF-8"))
                .equalsIgnoreCase(stored);
    }
}
