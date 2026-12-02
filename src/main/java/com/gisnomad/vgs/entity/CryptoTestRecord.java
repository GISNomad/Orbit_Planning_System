package com.gisnomad.vgs.entity;

import com.gisnomad.vgs.crypto.EncryptTypeHandler;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/** 加密字段验证实体：phone/note 标注加密，plain_col 不标注 */
@TableName(value = "crypto_test", autoResultMap = true)
public class CryptoTestRecord {

    @TableId
    private String id;

    @TableField(typeHandler = EncryptTypeHandler.class)
    private String phone;

    @TableField(typeHandler = EncryptTypeHandler.class)
    private String note;

    /** 对照字段：不标注 TypeHandler，应存明文 */
    private String plainCol;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public String getPlainCol() { return plainCol; }
    public void setPlainCol(String plainCol) { this.plainCol = plainCol; }
}
