package com.linlijiewu.server.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AuthModels {
    private AuthModels() { }
    public record Register(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_]{4,20}") String username,
            @NotBlank @Size(min = 6, max = 32) String password,
            @NotBlank @Size(max = 32) String nickname,
            @Size(max = 64) String contact,
            @Size(max = 50) String securityQuestion,
            @Size(max = 32) String securityAnswer) { }
    public record Login(@NotBlank @Size(max = 20) String username,
                        @NotBlank @Size(max = 32) String password) { }
    /** bio、avatarImageId 为 null 时保持原值（旧客户端不带这两项），空串表示清除。 */
    public record Profile(@NotBlank @Size(max = 32) String nickname, @Size(max = 64) String contact,
                          @Size(max = 100) String bio, @Size(max = 64) String avatarImageId) { }
    public record Security(@NotBlank @Size(max = 32) String password,
                           @NotBlank @Size(max = 50) String question,
                           @NotBlank @Size(max = 32) String answer) { }
    public record RecoveryLookup(@NotBlank @Size(max = 20) String username) { }
    public record RecoveryQuestion(String username, String question) { }
    public record RecoveryReset(@NotBlank @Size(max = 20) String username,
                                @NotBlank @Size(max = 32) String answer,
                                @NotBlank @Size(min = 6, max = 32) String newPassword) { }
    public record PublicUser(long id, String username, String nickname) { }
    /** 任何人可见的资料：不含用户名（登录名）、联系方式和密保。 */
    public record PublicProfile(long id, String nickname, String avatarUrl, String bio, java.time.OffsetDateTime joinedAt) { }
    /** securityQuestion 为 null 表示未设置密保，只返回给本人；答案从不返回。 */
    public record Me(long id, String username, String nickname, String contact, String avatarUrl, String bio,
                     String securityQuestion) { }
    public record Token(String token, long expiresIn, PublicUser user) { }
}
