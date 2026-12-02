package com.gisnomad.vgs.crypto;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 加密自检接口（需登录）。
 * 用于验证当前 provider 是否可用、密文格式是否正确，以及迁移前的一致性检查。
 */
@RestController
@RequestMapping("/api/crypto")
public class CryptoController {

    @Autowired
    private CryptoService cryptoService;

    /** 查看当前加密配置状态（不回显密钥） */
    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", cryptoService.isEnabled());
        m.put("provider", cryptoService.providerName());
        return m;
    }

    /** 往返自检：明文 -> 加密 -> 解密，验证链路通畅 */
    @PostMapping("/roundtrip")
    public Map<String, Object> roundtrip(@RequestBody Map<String, String> body) {
        String plain = body.get("text");
        String cipher = cryptoService.encrypt(plain);
        String back = cryptoService.decrypt(cipher);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plain", plain);
        m.put("cipher", cipher);
        m.put("decrypted", back);
        m.put("match", java.util.Objects.equals(plain, back));
        return m;
    }
}
