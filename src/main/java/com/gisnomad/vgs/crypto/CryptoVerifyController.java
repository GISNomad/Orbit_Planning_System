package com.gisnomad.vgs.crypto;

import com.gisnomad.vgs.entity.CryptoTestRecord;
import com.gisnomad.vgs.mapper.CryptoTestMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * TypeHandler 端到端验证：写入 -> 直接查库看密文 -> 经 MyBatis 读回看明文。
 * 证明"配置指定字段加密、未标注字段明文"确实生效。
 */
@RestController
@RequestMapping("/api/crypto/verify")
public class CryptoVerifyController {

    @Autowired
    private CryptoTestMapper mapper;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @PostMapping("/write")
    public Map<String, Object> write(@RequestBody Map<String, String> body) {
        String id = UUID.randomUUID().toString();
        CryptoTestRecord rec = new CryptoTestRecord();
        rec.setId(id);
        rec.setPhone(body.getOrDefault("phone", "13800138000"));
        rec.setNote(body.getOrDefault("note", "测试备注"));
        rec.setPlainCol(body.getOrDefault("plain", "这是明文对照列"));
        mapper.insert(rec);

        // 绕过 MyBatis，直接读数据库原始值
        Map<String, Object> raw = jdbcTemplate.queryForMap(
                "SELECT phone, note, plain_col FROM crypto_test WHERE id = ?", id);

        // 经 MyBatis 读回（TypeHandler 会解密）
        CryptoTestRecord back = mapper.selectById(id);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("dbRaw_phone", raw.get("phone"));
        result.put("dbRaw_note", raw.get("note"));
        result.put("dbRaw_plainCol", raw.get("plain_col"));
        result.put("readBack_phone", back.getPhone());
        result.put("readBack_note", back.getNote());
        result.put("readBack_plainCol", back.getPlainCol());
        result.put("phoneEncrypted", String.valueOf(raw.get("phone")).startsWith("ENC["));
        result.put("plainColStillPlain", "这是明文对照列".equals(raw.get("plain_col"))
                || body.getOrDefault("plain", "这是明文对照列").equals(raw.get("plain_col")));
        return result;
    }
}
