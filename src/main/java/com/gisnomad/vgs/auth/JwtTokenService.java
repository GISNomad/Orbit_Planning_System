package com.gisnomad.vgs.auth;

import com.gisnomad.vgs.auth.domain.AuthUser;
import com.gisnomad.vgs.config.AuthProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 本系统自签 JWT。
 * 独立部署时用于自身鉴权；并入大系统后，可由上级统一签发 token，
 * 这里改成"验证上级公钥"即可（配置切换，不动 Controller）。
 *
 * jjwt 0.12 API：builder().claims()/subject()/issuer()/issuedAt()/expiration()/signWith(key, Jwts.SIG.HS256)
 *                parser().verifyWith(key).requireIssuer().build().parseSignedClaims(token).getPayload()
 */
@Component
public class JwtTokenService {

    @Autowired
    private AuthProperties props;

    /** 签发 token */
    public String issue(AuthUser user) {
        AuthProperties.Jwt cfg = props.getJwt();
        long now = System.currentTimeMillis();
        long expire = now + cfg.getExpireMinutes() * 60_000L;

        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", user.getId());
        claims.put("username", user.getUsername());
        claims.put("realname", user.getRealname());
        claims.put("roles", user.getRoles());
        claims.put("permissions", user.getPermissions());
        claims.put("source", user.getSource());

        SecretKey key = io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                cfg.getSecret().getBytes(StandardCharsets.UTF_8));

        return Jwts.builder()
                .claims(claims)
                .subject(user.getUsername())
                .issuer(cfg.getIssuer())
                .issuedAt(new Date(now))
                .expiration(new Date(expire))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /** 解析并校验 token，失败抛 AuthException */
    public Claims parse(String token) {
        try {
            AuthProperties.Jwt cfg = props.getJwt();
            SecretKey key = io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                    cfg.getSecret().getBytes(StandardCharsets.UTF_8));
            return Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(cfg.getIssuer())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (Exception e) {
            throw new AuthException("token 无效或已过期", e);
        }
    }

    /** 从 claims 还原 AuthUser，供 SecurityContext 使用 */
    @SuppressWarnings("unchecked")
    public AuthUser toUser(Claims claims) {
        AuthUser user = new AuthUser();
        user.setId(claims.get("userId", String.class));
        user.setUsername(claims.getSubject());
        user.setRealname(claims.get("realname", String.class));
        user.setSource(claims.get("source", String.class));
        List<String> roles = claims.get("roles", List.class);
        user.setRoles(roles);
        List<String> perms = claims.get("permissions", List.class);
        user.setPermissions(perms);
        return user;
    }

    public long getExpireMinutes() {
        return props.getJwt().getExpireMinutes();
    }
}
