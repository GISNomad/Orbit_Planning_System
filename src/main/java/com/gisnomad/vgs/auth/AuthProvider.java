package com.gisnomad.vgs.auth;

import com.gisnomad.vgs.auth.domain.AuthUser;
import com.gisnomad.vgs.auth.domain.LoginRequest;

/**
 * 认证策略接口 —— 登录集成的扩展点。
 *
 * 现在： LocalAuthProvider（读 sys_user + 双重 MD5）
 * 将来： 接入大系统统一认证时，新增 SsoAuthProvider 实现本接口，
 *        配置 auth.mode=sso 即切换，Controller / Service 一行不改。
 */
public interface AuthProvider {

    /** local / sso */
    String mode();

    /** 认证成功返回 AuthUser，失败抛异常 */
    AuthUser authenticate(LoginRequest request);
}
