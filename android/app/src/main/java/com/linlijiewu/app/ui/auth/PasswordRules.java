package com.linlijiewu.app.ui.auth;

import com.linlijiewu.app.R;
import java.nio.charset.StandardCharsets;

/** 用户名与密码的本地校验，与服务端一致。返回错误文案资源，0 表示通过。 */
public final class PasswordRules {
    private PasswordRules() {
    }

    static int username(String value) {
        return value.matches("[A-Za-z0-9_]{4,20}") ? 0 : R.string.auth_err_username;
    }

    public static int password(String value) {
        if (value.length() < 6 || value.length() > 32) {
            return R.string.auth_err_password;
        }
        return value.getBytes(StandardCharsets.UTF_8).length > 72 ? R.string.auth_password_bytes : 0;
    }
}
