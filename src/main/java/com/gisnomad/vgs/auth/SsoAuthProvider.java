package com.gisnomad.vgs.auth;

import com.gisnomad.vgs.auth.domain.AuthUser;
import com.gisnomad.vgs.auth.domain.LoginRequest;
import com.gisnomad.vgs.config.AuthProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.util.Map;

/**
 * 统一认证策略（预留扩展点）。
 *
 * 当 auth.mode=sso 时生效。作为大系统的一部分，本系统不保存密码，
 * 把前端传来的 ticket 交给上级认证中心校验，映射成统一的 AuthUser。
 *
 * 落地时必须按大系统的实际协议改造 verify()：
 *   - CAS：GET /serviceValidate?ticket=xxx
 *   - OAuth2/OIDC：POST /oauth2/token 换 token，再 GET /userinfo
 *   - 自研：按约定调用
 * 这里给出完整调用骨架和字段映射，改一处即可。
 */
@Component
@ConditionalOnProperty(name = "auth.mode", havingValue = "sso")
public class SsoAuthProvider implements AuthProvider {

    @Autowired
    private AuthProperties props;

    @Override
    public String mode() {
        return "sso";
    }

    @Override
    @SuppressWarnings("unchecked")
    public AuthUser authenticate(LoginRequest request) {
        String ticket = request.getPassword() != null ? request.getPassword() : request.getUsername();
        if (ticket == null || ticket.trim().isEmpty()) {
            throw new AuthException("SSO 票据为空");
        }

        AuthProperties.Sso sso = props.getSso();
        RestTemplate rt = buildRestTemplate(sso);

        // 按上级认证协议改造此处 URL 与参数（当前按自研 verify 接口示例）
        String url = sso.getVerifyUrl() + "?ticket=" + ticket + "&clientId=" + sso.getClientId();
        Map<String, Object> result;
        try {
            result = rt.getForObject(url, Map.class);
        } catch (Exception e) {
            throw new AuthException("统一认证校验失败", e);
        }
        if (result == null || !Boolean.TRUE.equals(result.get("success"))) {
            throw new AuthException("票据无效或已过期");
        }

        AuthUser user = new AuthUser();
        user.setId(String.valueOf(result.getOrDefault("userId", ticket)));
        user.setUsername(String.valueOf(result.getOrDefault("username", ticket)));
        user.setRealname(String.valueOf(result.getOrDefault("realname", "")));
        Object rolesObj = result.get("roles");
        if (rolesObj instanceof java.util.List) {
            user.setRoles((java.util.List<String>) rolesObj);
        } else {
            user.setRoles(Collections.emptyList());
        }
        user.setSource("sso");
        return user;
    }

    private RestTemplate buildRestTemplate(AuthProperties.Sso sso) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(sso.getConnectTimeoutMs());
        factory.setReadTimeout(sso.getReadTimeoutMs());
        return new RestTemplate(factory);
    }
}
