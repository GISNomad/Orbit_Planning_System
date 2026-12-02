package com.gisnomad.vgs.config;

import com.gisnomad.vgs.auth.AuthException;
import com.gisnomad.vgs.auth.JwtTokenService;
import com.gisnomad.vgs.auth.PermissionService;
import com.gisnomad.vgs.auth.domain.AuthUser;
import io.jsonwebtoken.Claims;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;

/**
 * 无状态 JWT 鉴权。
 * 放行：/api/auth/login、/api/auth/mode、/health
 * 其余请求需带 Authorization: Bearer <token>
 */
@Configuration
public class SecurityConfig {

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private PermissionService permissionService;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .cors(cors -> {})
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/auth/login", "/api/auth/mode", "/health", "/error").permitAll()
                .anyRequest().authenticated()
            )
            .exceptionHandling(ex -> ex.authenticationEntryPoint((req, resp, e) -> {
                resp.setStatus(HttpStatus.UNAUTHORIZED.value());
                resp.setContentType("application/json;charset=UTF-8");
                resp.getWriter().write("{\"error\":\"未认证或 token 失效\"}");
            }))
            .addFilterBefore(jwtFilter(), UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /**
     * 接口 → 权限码映射（sys_permission.perms，沿用旧系统取值）。
     * 旧系统 value 与前端模块 id 交叉：planning=卫星跟踪、track=任务规划，
     * management=资源管理、ok-admin=系统管理、manage=任务管理、simulation=覆盖仿真。
     */
    private String requiredPerm(String path) {
        if (path.startsWith("/api/system/")) return "ok-admin";
        if (path.startsWith("/api/resource/")) return "management";
        if (path.startsWith("/api/tasks/simulation")) return "simulation";
        if (path.startsWith("/api/tasks/strip/generate")) return "track";
        if (path.startsWith("/api/tasks/")) return "manage";
        if (path.startsWith("/api/orbital/")) return "planning";
        if (path.startsWith("/api/planning/")) return "track";
        return null;
    }

    /** CORS：开发联调允许前端页面跨端口调用（仅本地开发使用，生产应收紧） */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Authorization"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /** 从 Authorization: Bearer xxx 解析身份，注入 SecurityContext */
    @Bean
    public OncePerRequestFilter jwtFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                String header = request.getHeader("Authorization");
                if (header != null && header.startsWith("Bearer ") &&
                        SecurityContextHolder.getContext().getAuthentication() == null) {
                    try {
                        Claims claims = jwtTokenService.parse(header.substring(7));
                        AuthUser user = jwtTokenService.toUser(claims);
                        // 权限码校验：每次回库取最新权限，改完配置立即生效（含 admin）
                        String required = requiredPerm(request.getRequestURI());
                        if (required != null) {
                            List<String> perms = permissionService.resolve(user);
                            boolean allowed = perms != null && (perms.contains("*") || perms.contains(required));
                            if (!allowed) {
                                response.setStatus(HttpStatus.FORBIDDEN.value());
                                response.setContentType("application/json;charset=UTF-8");
                                response.getWriter().write("{\"error\":\"无权限访问：需要 " + required + "\"}");
                                return;
                            }
                        }
                        UsernamePasswordAuthenticationToken auth =
                                new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList());
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    } catch (AuthException ignored) {
                        // token 无效：不注入身份，由后续鉴权返回 401
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }
}
