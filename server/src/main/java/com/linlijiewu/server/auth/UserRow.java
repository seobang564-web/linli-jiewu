package com.linlijiewu.server.auth;

import java.time.LocalDateTime;

public class UserRow {
    public Long id;
    public String username;
    public String passwordHash;
    public String nickname;
    public String contact;
    public String avatarUrl;
    public String bio;
    public String securityQuestion;
    public String securityAnswerHash;
    public int recoveryFails;
    public LocalDateTime recoveryWindowUntil;
    public int tokenVersion;
    public LocalDateTime createdAt;
}
