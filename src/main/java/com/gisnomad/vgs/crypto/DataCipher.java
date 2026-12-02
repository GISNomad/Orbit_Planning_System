package com.gisnomad.vgs.crypto;

/**
 * 加解密实现接口 —— 密评扩展的核心抽象。
 *
 * 两种实现：
 *   LocalSm4Cipher  本地国密 SM4（密钥在本地配置）
 *   RemoteHsmCipher 第三方加密机（密钥不出加密机，密评合规形态）
 *
 * 上层 TypeHandler 只依赖本接口，切换实现只改 crypto.provider 配置。
 */
public interface DataCipher {

    String name();

    /** 明文 -> 密文（Base64 串，不含前缀） */
    String encrypt(String plain);

    /** 密文（Base64 串）-> 明文 */
    String decrypt(String cipher);
}
