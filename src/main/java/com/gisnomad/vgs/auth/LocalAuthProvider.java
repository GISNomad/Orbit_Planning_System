package com.gisnomad.vgs.auth;

import com.gisnomad.vgs.auth.domain.AuthUser;
import com.gisnomad.vgs.auth.domain.LoginRequest;
import com.gisnomad.vgs.entity.SysUser;
import com.gisnomad.vgs.mapper.SysUserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 本地认证策略：读 vgs_dz.sys_user，复用老系统的双重 MD5 密码算法。
 * 当 auth.mode=local（默认）时生效。
 */
@Component
@ConditionalOnProperty(name = "auth.mode", havingValue = "local", matchIfMissing = true)
public class LocalAuthProvider implements AuthProvider {

    @Autowired
    private SysUserMapper userMapper;

    @Override
    public String mode() {
        return "local";
    }

    @Override
    public AuthUser authenticate(LoginRequest request) {
        String plainPwd = request.getPassword();
        // 兼容老前端：明文后拼固定尾串再 Base64 的传输格式
        if (request.isEncoded() && plainPwd != null) {
            plainPwd = decodeLegacy(plainPwd);
        }

        SysUser user = userMapper.findByUsername(request.getUsername());
        if (user == null) {
            throw new AuthException("账号不存在或已停用");
        }
        if (!LegacyPasswordEncoder.matches(plainPwd, user.getPassword())) {
            throw new AuthException("密码错误");
        }

        AuthUser authUser = new AuthUser();
        authUser.setId(user.getId());
        authUser.setUsername(user.getUsername());
        authUser.setRealname(user.getRealname());
        authUser.setSource("local");
        List<String> roles = userMapper.findRolesByUserId(user.getId());
        authUser.setRoles(roles);
        // 所有角色（含 admin）一律按 sys_role_permission 实际配置签发权限，
        // 不再给 admin 写死 "*"，否则系统管理里改权限永远不生效。
        List<String> perms = userMapper.findPermsByUserId(user.getId());
        authUser.setPermissions(perms == null ? List.of() : perms);
        return authUser;
    }

    /** 老传输层解码：去掉尾串 1E65E6... 后 Base64 解码 */
    private String decodeLegacy(String input) {
        final String tail = "1E65E6163E2D38BAD19299679F6387EC";
        try {
            String decoded = new String(java.util.Base64.getDecoder().decode(input), "UTF-8");
            int idx = decoded.lastIndexOf(tail);
            return idx >= 0 ? decoded.substring(0, idx) : decoded;
        } catch (Exception e) {
            throw new AuthException("密码解码失败", e);
        }
    }
}
