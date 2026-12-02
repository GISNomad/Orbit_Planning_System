package com.gisnomad.vgs.crypto;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** SM4 本地实现的往返与边界测试 */
public class CryptoTest {

    @Test
    public void testSm4RoundTrip() {
        LocalSm4Cipher cipher = new LocalSm4Cipher(
                "MDEyMzQ1Njc4OWFiY2RlZg==",
                "ZmVkY2JhOTg3NjU0MzIxMA==");
        String plain = "13800138000";
        String enc = cipher.encrypt(plain);
        assertNotEquals(plain, enc, "密文不应等于明文");
        assertEquals(plain, cipher.decrypt(enc), "解密应还原明文");
    }

    @Test
    public void testSm4Chinese() {
        LocalSm4Cipher cipher = new LocalSm4Cipher(
                "MDEyMzQ1Njc4OWFiY2RlZg==",
                "ZmVkY2JhOTg3NjU0MzIxMA==");
        String plain = "张三的电话号码13800138000";
        assertEquals(plain, cipher.decrypt(cipher.encrypt(plain)));
    }

    @Test
    public void testNullAndEmpty() {
        LocalSm4Cipher cipher = new LocalSm4Cipher(
                "MDEyMzQ1Njc4OWFiY2RlZg==",
                "ZmVkY2JhOTg3NjU0MzIxMA==");
        assertNull(cipher.encrypt(null));
        assertNull(cipher.decrypt(null));
    }
}
