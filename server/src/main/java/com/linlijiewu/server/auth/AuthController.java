package com.linlijiewu.server.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import com.linlijiewu.server.common.ApiResponse;

@RestController
@RequestMapping("/api")
public class AuthController {
    private final AuthService auth;
    public AuthController(AuthService auth) { this.auth = auth; }
    @PostMapping("/auth/register")
    public ApiResponse<AuthModels.Token> register(@Valid @RequestBody AuthModels.Register body) {
        return ApiResponse.success(auth.register(body));
    }
    @PostMapping("/auth/login")
    public ApiResponse<AuthModels.Token> login(@Valid @RequestBody AuthModels.Login body) {
        return ApiResponse.success(auth.login(body));
    }
    /** 用 POST 查询，用户名不进入 URL 和访问日志。 */
    @PostMapping("/auth/recovery/question")
    public ApiResponse<AuthModels.RecoveryQuestion> recoveryQuestion(@Valid @RequestBody AuthModels.RecoveryLookup body,
                                                                    HttpServletRequest request) {
        return ApiResponse.success(auth.recoveryQuestion(body.username(), request.getRemoteAddr()));
    }
    @PostMapping("/auth/recovery/reset")
    public ApiResponse<AuthModels.Token> resetPassword(@Valid @RequestBody AuthModels.RecoveryReset body,
                                                       HttpServletRequest request) {
        return ApiResponse.success(auth.resetPassword(body, request.getRemoteAddr()));
    }
    @RequireLogin
    @GetMapping("/users/me")
    public ApiResponse<AuthModels.Me> me(HttpServletRequest request) {
        return ApiResponse.success(auth.me(AuthContext.require(request)));
    }
    /** 公开资料，游客可看；"/users/me" 是字面路径，优先于这里的 {id}。 */
    @GetMapping("/users/{id}")
    public ApiResponse<AuthModels.PublicProfile> profile(@PathVariable long id) {
        return ApiResponse.success(auth.profile(id));
    }
    @RequireLogin
    @PutMapping("/users/me")
    public ApiResponse<AuthModels.Me> update(@Valid @RequestBody AuthModels.Profile body, HttpServletRequest request) {
        return ApiResponse.success(auth.update(AuthContext.require(request), body));
    }
    @RequireLogin
    @PutMapping("/users/me/security")
    public ApiResponse<AuthModels.Me> updateSecurity(@Valid @RequestBody AuthModels.Security body, HttpServletRequest request) {
        return ApiResponse.success(auth.updateSecurity(AuthContext.require(request), body));
    }
}
