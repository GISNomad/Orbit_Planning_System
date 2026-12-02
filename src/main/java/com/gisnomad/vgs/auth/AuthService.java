package com.gisnomad.vgs.auth;

import com.gisnomad.vgs.auth.domain.AuthUser;
import com.gisnomad.vgs.auth.domain.LoginRequest;
import com.gisnomad.vgs.auth.domain.LoginResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 认证门面：注入当前激活的 AuthProvider（local 或 sso），上层不感知差异。
 * 切模式只改 auth.mode 配置。
 */
@Service
public class AuthService {

    @Autowired
    private AuthProvider authProvider;

    @Autowired
    private JwtTokenService jwtTokenService;

    public LoginResponse login(LoginRequest request) {
        AuthUser user = authProvider.authenticate(request);
        String token = jwtTokenService.issue(user);
        LoginResponse resp = new LoginResponse();
        resp.setToken(token);
        resp.setExpiresIn(jwtTokenService.getExpireMinutes() * 60);
        resp.setUser(user);
        return resp;
    }

    /** 当前模式，供健康检查/前端显示 */
    public String currentMode() {
        return authProvider.mode();
    }
}
