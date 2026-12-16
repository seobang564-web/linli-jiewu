package com.linlijiewu.server.auth;

import org.springframework.stereotype.Service;
import com.linlijiewu.server.common.BusinessException;

/** 校验登录凭据：除签名和有效期外，还要与账号当前的登录版本一致，重置密码后旧 Token 立即失效。 */
@Service
public class SessionService {
    private final JwtService jwt;
    private final UserMapper users;
    public SessionService(JwtService jwt, UserMapper users) { this.jwt = jwt; this.users = users; }

    public JwtService.Identity authenticate(String token) {
        JwtService.Identity identity = jwt.authenticate(token);
        Integer current = users.tokenVersion(identity.userId());
        if (current == null || current != identity.version()) { throw BusinessException.unauthorized(); }
        return identity;
    }
}
