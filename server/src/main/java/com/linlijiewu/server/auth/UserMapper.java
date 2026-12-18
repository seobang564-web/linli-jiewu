package com.linlijiewu.server.auth;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.*;

@Mapper
public interface UserMapper {
    String COLUMNS = """
            SELECT id, username, password_hash, nickname, contact, avatar_url, bio, security_question,
                   security_answer_hash, recovery_fails, recovery_window_until, token_version, created_at FROM users
            """;

    @Select(COLUMNS + " WHERE username = #{username}")
    UserRow findByUsername(String username);
    @Select(COLUMNS + " WHERE username = #{username} FOR UPDATE")
    UserRow lockByUsername(String username);
    @Select(COLUMNS + " WHERE id = #{id}")
    UserRow findById(long id);
    @Select("SELECT token_version FROM users WHERE id = #{id}")
    Integer tokenVersion(long id);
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
                             recovery_fails = 0, recovery_window_until = NULL WHERE id = #{id}
            """)
    int updateSecurity(@Param("id") long id, @Param("question") String question, @Param("answerHash") String answerHash);
    @Update("UPDATE users SET recovery_fails = #{fails}, recovery_window_until = #{windowUntil} WHERE id = #{id}")
    int recoveryFailed(@Param("id") long id, @Param("fails") int fails, @Param("windowUntil") LocalDateTime windowUntil);
    /** 登录版本加一，此前签发的 Token 全部失效。 */
    @Update("""
            UPDATE users SET password_hash = #{hash}, recovery_fails = 0, recovery_window_until = NULL,
                             token_version = token_version + 1 WHERE id = #{id}
            """)
    int resetPassword(@Param("id") long id, @Param("hash") String hash);
}
