package com.gisnomad.vgs.auth.domain;

import java.util.List;

/** 统一的用户身份，屏蔽 local / sso 两种来源的差异 */
public class AuthUser {
    private String id;
    private String username;
    private String realname;
    private List<String> roles;
    private List<String> permissions; // 权限码（sys_permission.perms）；admin 角色用 ["*"] 表示全部
    private String source;   // local / sso，便于审计

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getRealname() { return realname; }
    public void setRealname(String realname) { this.realname = realname; }
    public List<String> getRoles() { return roles; }
    public void setRoles(List<String> roles) { this.roles = roles; }
    public List<String> getPermissions() { return permissions; }
    public void setPermissions(List<String> permissions) { this.permissions = permissions; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
