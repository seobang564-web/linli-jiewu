package com.linlijiewu.app.data.remote;

public final class AuthData {
    public String token;
    public long expiresIn;
    public User user;

    public static final class User {
        public long id;
        public String username;
        public String nickname;
        public String contact;
        /** v0.7：头像，未设置为 null。 */
        public String avatarUrl;
        /** v0.7：简介，未设置为空串；为 null 说明服务端还是旧版本，不支持头像、简介和密保。 */
        public String bio;
        /** v0.7：本人的密保问题，未设置为 null。 */
        public String securityQuestion;
    }

    /** v0.8：他人可见的资料，不含用户名和联系方式。 */
    public static final class PublicProfile {
        public long id;
        public String nickname;
        public String avatarUrl;
        public String bio;
        public String joinedAt;
    }

    public static final class Register {
        public final String username;
        public final String password;
        public final String nickname;
        public final String contact;
        public String securityQuestion;
        public String securityAnswer;
        public Register(String username, String password, String nickname) {
            this(username, password, nickname, null);
        }
        public Register(String username, String password, String nickname, String contact) {
            this.username = username; this.password = password; this.nickname = nickname; this.contact = contact;
        }
    }

    /** PUT /users/me：nickname 必填；contact 为 null 时清空；bio、avatarImageId 为 null 时不修改，空串为清除。 */
    public static final class Profile {
        public final String nickname;
        public final String contact;
        public String bio;
        public String avatarImageId;
        public Profile(String nickname, String contact) { this.nickname = nickname; this.contact = contact; }
    }

    public static final class Security {
        public final String password;
        public final String question;
        public final String answer;
        public Security(String password, String question, String answer) {
            this.password = password; this.question = question; this.answer = answer;
        }
    }

    public static final class RecoveryLookup {
        public final String username;
        public RecoveryLookup(String username) { this.username = username; }
    }

    public static final class RecoveryQuestion { public String username; public String question; }

    public static final class RecoveryReset {
        public final String username;
        public final String answer;
        public final String newPassword;
        public RecoveryReset(String username, String answer, String newPassword) {
            this.username = username; this.answer = answer; this.newPassword = newPassword;
        }
    }

    public static final class Login {
        public final String username;
        public final String password;
        public Login(String username, String password) { this.username = username; this.password = password; }
    }
}
