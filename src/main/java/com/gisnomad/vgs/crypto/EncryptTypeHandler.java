package com.gisnomad.vgs.crypto;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 字段级加解密 TypeHandler —— MyBatis-Plus 原生能力。
 *
 * 用法（在实体字段上标注即可，业务代码零改动）：
 *   @TableField(typeHandler = EncryptTypeHandler.class)
 *   private String phone;
 *
 * 存：setParameter 里加密；取：getResult 里解密。
 * 换加密实现只改 crypto.provider 配置，所有标注字段自动生效。
 *
 * 【重要】此类故意不加 @Component：
 * 若注册为 Spring Bean，MyBatis-Plus 会按泛型 <String> 把它注册成全局默认
 * TypeHandler，导致所有 String 参数/结果都被误加密。由 CryptoService 在
 * 初始化时注入静态引用，确保只在显式标注的字段上生效。
 */
public class EncryptTypeHandler extends BaseTypeHandler<String> {

    private static CryptoService cryptoService;

    /** 由 CryptoService 在 @PostConstruct 中调用 */
    public static void setCryptoService(CryptoService service) {
        EncryptTypeHandler.cryptoService = service;
    }

    private CryptoService service() {
        if (cryptoService == null) {
            throw new CryptoException("CryptoService 未初始化");
        }
        return cryptoService;
    }

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setString(i, service().encrypt(parameter));
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return service().decrypt(rs.getString(columnName));
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return service().decrypt(rs.getString(columnIndex));
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return service().decrypt(cs.getString(columnIndex));
    }
}
