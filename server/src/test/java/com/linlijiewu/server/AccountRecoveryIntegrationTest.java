package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

class AccountRecoveryIntegrationTest extends BorrowTestSupport {
    private static final String QUESTION = "【测试】小学班主任姓什么";
    private static final java.util.concurrent.atomic.AtomicInteger NETWORK = new java.util.concurrent.atomic.AtomicInteger();
    /** 限流按来源 IP 计数并跨用例保留，每个用例用自己的地址。 */
    private String ip = "192.0.2." + NETWORK.incrementAndGet();

    @Test void answerResetsPasswordAndIgnoresCaseAndSpaces() throws Exception {
        String name = register(QUESTION, "Wang  Laoshi");
        data(question(name));
        question(name)
                .andExpect(jsonPath("$.data.question").value(QUESTION))
                .andExpect(jsonPath("$.data.answer").doesNotExist());
        reset(name, "  wang laoshi ", "newpass456").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.user.username").value(name));
        login(name, "password123").andExpect(status().isUnauthorized());
        login(name, "newpass456").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT security_answer_hash FROM users WHERE username = ?", String.class, name))
                .startsWith("$2").doesNotContainIgnoringCase("wang");
    }

    @Test void unknownUserAndUserWithoutQuestionLookTheSame() throws Exception {
        String plain = register(null, null);
        String unknown = question("nobody_here")
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(question(plain)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString()).isEqualTo(unknown);
        reset(plain, "任意", "newpass456").andExpect(status().isNotFound());
    }

    @Test void fiveWrongAnswersLockOnlyThatNetwork() throws Exception {
        String name = register(QUESTION, "王");
        for (int i = 0; i < 4; i++) { reset(name, "错", "newpass456").andExpect(status().isBadRequest()); }
        reset(name, "错", "newpass456").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value(42901));
        reset(name, "王", "newpass456").andExpect(status().isTooManyRequests());
        login(name, "password123").andExpect(status().isOk());
        // 别人在其他网络答错，不影响本人找回
        ip = "203.0.113.9";
        reset(name, "王", "newpass456").andExpect(status().isOk());
    }

    @Test void changingIpDoesNotBypassTheAccountLimit() throws Exception {
        String name = register(QUESTION, "王");
        for (int i = 0; i < 14; i++) {
            ip = "198.51.100." + i;
            reset(name, "错", "newpass456").andExpect(status().isBadRequest());
        }
        ip = "198.51.100.14";
        reset(name, "错", "newpass456").andExpect(status().isTooManyRequests());
        ip = "198.51.100.15";
        reset(name, "王", "newpass456").andExpect(status().isTooManyRequests());

        jdbc.update("UPDATE users SET recovery_window_until = '2020-01-01 00:00:00' WHERE username = ?", name);
        reset(name, "错", "newpass456").andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT recovery_fails FROM users WHERE username = ?", Integer.class, name)).isEqualTo(1);
        reset(name, "王", "newpass456").andExpect(status().isOk());
    }

    @Test void concurrentWrongAnswersCannotExceedTheLimit() throws Exception {
        String name = register(QUESTION, "王");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(5);
        try {
            var tasks = java.util.Collections.nCopies(12, (java.util.concurrent.Callable<Integer>) () ->
                    reset(name, "错", "newpass456").andReturn().getResponse().getStatus());
            int wrong = 0;
            for (var result : pool.invokeAll(tasks)) { if (result.get() == 400) { wrong++; } }
            assertThat(wrong).isEqualTo(4);
        } finally { pool.shutdownNow(); }
        assertThat(jdbc.queryForObject("SELECT recovery_fails FROM users WHERE username = ?", Integer.class, name)).isEqualTo(5);
    }

    @Test void recoveryRequestsAreLimitedPerIp() throws Exception {
        for (int i = 0; i < 30; i++) { question("nobody_" + i).andExpect(status().isNotFound()); }
        question("nobody_x").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value(42901));
        reset("nobody_x", "王", "newpass456").andExpect(status().isTooManyRequests());
        ip = "203.0.113.200";
        question("nobody_x").andExpect(status().isNotFound());
    }

    @Test void resetInvalidatesTokensIssuedBefore() throws Exception {
        String name = register(QUESTION, "王");
        Account old = token(login(name, "password123")), other = account();
        read("/api/users/me", old).andExpect(status().isOk());
        Account renewed = token(reset(name, "王", "newpass456"));
        read("/api/users/me", old).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(40101));
        read("/api/borrows?role=owner", old).andExpect(status().isUnauthorized());
        read("/api/users/me", renewed).andExpect(status().isOk());
        read("/api/users/me", token(login(name, "newpass456"))).andExpect(status().isOk());
        read("/api/users/me", other).andExpect(status().isOk());
    }

    @Test void overlongPasswordsAreRejectedTheSameWayEverywhere() throws Exception {
        Account account = account();
        String overlong = "密".repeat(25);
        putJson("/api/users/me/security", Map.of("password", overlong, "question", QUESTION, "answer", "王"), account)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("密码 UTF-8 长度不能超过 72 字节"));
        reset(register(QUESTION, "王"), "王", overlong).andExpect(status().isBadRequest());
    }

    @Test void questionAndAnswerMustComeTogether() throws Exception {
        var body = registration("【测试】问题", null);
        send("/api/auth/register", body, null).andExpect(status().isBadRequest());
        body = registration(null, "答案");
        send("/api/auth/register", body, null).andExpect(status().isBadRequest());
    }

    @Test void changingQuestionNeedsCurrentPassword() throws Exception {
        Account account = account();
        putJson("/api/users/me/security", Map.of("password", "wrong", "question", QUESTION, "answer", "王"), account)
                .andExpect(status().isBadRequest());
        putJson("/api/users/me/security", Map.of("password", "password123", "question", QUESTION, "answer", "王"), null)
                .andExpect(status().isUnauthorized());
        putJson("/api/users/me/security", Map.of("password", "password123", "question", QUESTION, "answer", "王"), account)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.securityQuestion").value(QUESTION));
        read("/api/users/me", account).andExpect(jsonPath("$.data.securityQuestion").value(QUESTION));
    }

    @Test void avatarAndBioArePublicAndOldClientsDoNotClearThem() throws Exception {
        Account owner = account(), other = account();
        String imageId = data(mvc.perform(multipart("/api/images").file(new MockMultipartFile("file", "a.png", "image/png", png()))
                .header("Authorization", "Bearer " + owner.token()))).path("imageId").asText();
        putJson("/api/users/me", Map.of("nickname", "别人", "avatarImageId", imageId), other).andExpect(status().is4xxClientError());
        putJson("/api/users/me", Map.of("nickname", "新昵称", "contact", "c", "bio", "  爱露营  ", "avatarImageId", imageId), owner)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.bio").value("爱露营"))
                .andExpect(jsonPath("$.data.avatarUrl").isNotEmpty());
        // 旧客户端只带昵称和联系方式
        putJson("/api/users/me", Map.of("nickname", "新昵称", "contact", "c"), owner)
                .andExpect(jsonPath("$.data.bio").value("爱露营")).andExpect(jsonPath("$.data.avatarUrl").isNotEmpty());

        long item = item(owner);
        read("/api/items/" + item, null).andExpect(jsonPath("$.data.owner.bio").value("爱露营"))
                .andExpect(jsonPath("$.data.owner.avatarUrl").isNotEmpty())
                .andExpect(jsonPath("$.data.owner.contact").doesNotExist());
        send("/api/conversations", Map.of("itemId", item), other).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.peer.avatarUrl").isNotEmpty());

        putJson("/api/users/me", Map.of("nickname", "新昵称", "bio", "", "avatarImageId", ""), owner)
                .andExpect(jsonPath("$.data.bio").value("")).andExpect(jsonPath("$.data.avatarUrl").isEmpty());
    }

    private String register(String question, String answer) throws Exception {
        var body = registration(question, answer);
        send("/api/auth/register", body, null).andExpect(status().isOk());
        return (String) body.get("username");
    }

    private static Map<String, Object> registration(String question, String answer) {
        var body = new HashMap<String, Object>();
        body.put("username", "r" + key().replace("-", "").substring(0, 12));
        body.put("password", "password123"); body.put("nickname", "【测试】找回");
        if (question != null) { body.put("securityQuestion", question); }
        if (answer != null) { body.put("securityAnswer", answer); }
        return body;
    }

    private ResultActions reset(String name, String answer, String password) throws Exception {
        return recovery("reset", Map.of("username", name, "answer", answer, "newPassword", password));
    }

    private ResultActions question(String name) throws Exception { return recovery("question", Map.of("username", name)); }

    private ResultActions recovery(String path, Object body) throws Exception {
        String from = ip;
        return mvc.perform(post("/api/auth/recovery/" + path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body)).with(request -> { request.setRemoteAddr(from); return request; }));
    }

    private Account token(ResultActions result) throws Exception {
        var data = data(result);
        return new Account(data.path("user").path("id").asLong(), data.path("token").asText());
    }

    private ResultActions login(String name, String password) throws Exception {
        return send("/api/auth/login", Map.of("username", name, "password", password), null);
    }

    private ResultActions putJson(String uri, Object body, Account actor) throws Exception {
        var request = put(uri).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        if (actor != null) { request.header("Authorization", "Bearer " + actor.token()); }
        return mvc.perform(request);
    }

    private static byte[] png() throws Exception {
        var output = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }
}
