package com.gisnomad.vgs.auth;

import com.gisnomad.vgs.auth.domain.AuthUser;
import com.gisnomad.vgs.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 实时权限解析。
 * JWT 里的 permissions 只是登录那一刻的快照；系统管理里改了角色权限后必须立即生效，
 * 所以 /api/auth/me 和接口鉴权都回库查最新权限。
 *
 * local 用户严格以库为准：库里没配权限就是没权限（不再给 admin 开后门）。
 * sso 用户的权限由上级系统签发，本地库查不到时回退 token 自带权限。
 */
@Service
public class PermissionService {

    private static final Logger log = LoggerFactory.getLogger(PermissionService.class);

    @Autowired private SysUserMapper userMapper;

    /** 取当前有效权限；查库失败时 local 用户按无权限处理，避免配置失效导致越权 */
    public List<String> resolve(AuthUser user) {
        if (user == null) return List.of();
        List<String> dbPerms = null;
        if (user.getId() != null && !user.getId().isBlank()) {
            try {
                dbPerms = userMapper.findPermsByUserId(user.getId());
            } catch (Exception e) {
                log.warn("查询用户权限失败 userId={}: {}", user.getId(), e.getMessage());
            }
        }
        if ("local".equals(user.getSource())) {
            return dbPerms == null ? List.of() : dbPerms;
        }
        if (dbPerms != null && !dbPerms.isEmpty()) return dbPerms;
        return user.getPermissions() == null ? List.of() : user.getPermissions();
    }
}
