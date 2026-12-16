package com.linlijiewu.server.auth;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.*;

@Mapper
public interface UserMapper {
    String COLUMNS = """
            SELECT id, username, password_hash, nickname, contact, avatar_url, bio, security_question,
                   security_answer_hash, recovery_fails, recovery_locked_until FROM users
            """;

    @Select(COLUMNS + " WHERE username = #{username}")
    UserRow findByUsername(String username);
    @Select(COLUMNS + " WHERE username = #{username} FOR UPDATE")
    UserRow lockByUsername(String username);
    @Select(COLUMNS + " WHERE id = #{id}")
    UserRow findById(long id);
    @Insert("""
            INSERT INTO users(username, password_hash, nickname, contact, security_question, security_answer_hash)
            VALUES(#{username}, #{passwordHash}, #{nickname}, #{contact}, #{securityQuestion}, #{securityAnswerHash})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(UserRow user);
    @Update("UPDATE users SET nickname = #{nickname}, contact = #{contact}, avatar_url = #{avatarUrl}, bio = #{bio} WHERE id = #{id}")
    int update(UserRow user);
    @Update("""
            UPDATE users SET security_question = #{question}, security_answer_hash = #{answerHash},
                             recovery_fails = 0, recovery_locked_until = NULL WHERE id = #{id}
            """)
    int updateSecurity(@Param("id") long id, @Param("question") String question, @Param("answerHash") String answerHash);
    @Update("UPDATE users SET recovery_fails = #{fails}, recovery_locked_until = #{lockedUntil} WHERE id = #{id}")
    int recoveryFailed(@Param("id") long id, @Param("fails") int fails, @Param("lockedUntil") LocalDateTime lockedUntil);
    @Update("UPDATE users SET password_hash = #{hash}, recovery_fails = 0, recovery_locked_until = NULL WHERE id = #{id}")
    int resetPassword(@Param("id") long id, @Param("hash") String hash);
}
