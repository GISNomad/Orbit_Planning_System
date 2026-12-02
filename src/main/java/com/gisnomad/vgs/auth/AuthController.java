package com.gisnomad.vgs.auth;

import com.gisnomad.vgs.auth.domain.AuthUser;
import com.gisnomad.vgs.auth.domain.LoginRequest;
import com.gisnomad.vgs.auth.domain.LoginResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录接口。
 * 独立部署：POST /api/auth/login 用账号密码换 JWT
 * 并入大系统：同一地址，mode=sso 后传票据即可，前端无需改调用路径
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Autowired
    private AuthService authService;

    @Autowired
    private PermissionService permissionService;

    /** 登录：换取 token */
    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        try {
            return ResponseEntity.ok(authService.login(request));
        } catch (AuthException e) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("error", e.getMessage());
            return ResponseEntity.status(401).body(err);
        }
    }

    /** 当前用户信息（前端刷新页面时恢复身份）；权限实时回库，改完立即生效 */
    @GetMapping("/me")
    public AuthUser me(@AuthenticationPrincipal AuthUser user) {
        if (user != null) user.setPermissions(permissionService.resolve(user));
        return user;
    }

    /** 认证模式探针，便于自检当前跑的是 local 还是 sso */
    @GetMapping("/mode")
    public Map<String, String> mode() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("mode", authService.currentMode());
        return m;
    }
}
