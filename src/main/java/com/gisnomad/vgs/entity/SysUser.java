package com.gisnomad.vgs.entity;

import com.gisnomad.vgs.crypto.EncryptTypeHandler;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.util.Date;

/**
 * 用户实体，映射老库 vgs_dz.sys_user。
 * 注意 phone 字段挂了加密 TypeHandler —— 这是"配置指定字段加密"的示范位：
 * 加解密由 TypeHandler 完成，业务代码读写 getPhone()/setPhone() 无感知。
 */
@TableName(value = "sys_user", autoResultMap = true)
public class SysUser {

    @TableId(value = "id")
    private String id;

    private String username;
    private String realname;
    private String email;

    /** 敏感字段：存库加密，读出解密（平滑兼容存量明文） */
    @TableField(typeHandler = EncryptTypeHandler.class)
    private String phone;

    private String password;
    private String hasher;
    private String salt;
    private String avatarurl;
    private String status;
    private Date addtime;
    private Date updatetime;
    private Date deletetime;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getRealname() { return realname; }
    public void setRealname(String realname) { this.realname = realname; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getHasher() { return hasher; }
    public void setHasher(String hasher) { this.hasher = hasher; }
    public String getSalt() { return salt; }
    public void setSalt(String salt) { this.salt = salt; }
    public String getAvatarurl() { return avatarurl; }
    public void setAvatarurl(String avatarurl) { this.avatarurl = avatarurl; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Date getAddtime() { return addtime; }
    public void setAddtime(Date addtime) { this.addtime = addtime; }
    public Date getUpdatetime() { return updatetime; }
    public void setUpdatetime(Date updatetime) { this.updatetime = updatetime; }
    public Date getDeletetime() { return deletetime; }
    public void setDeletetime(Date deletetime) { this.deletetime = deletetime; }
}
