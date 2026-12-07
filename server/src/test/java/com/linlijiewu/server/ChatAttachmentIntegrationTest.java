package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** v0.6 聊天附件：图片、文件、位置消息与 /chat-files 的上传下载权限。 */
class ChatAttachmentIntegrationTest extends BorrowTestSupport {
    private long open(long item, Account borrower) throws Exception {
        return data(send("/api/conversations", Map.of("itemId", item), borrower)).path("id").asLong();
    }
    private ResultActions post(long conversation, Map<String, Object> body, Account sender) throws Exception {
        return send("/api/conversations/" + conversation + "/messages", body, sender);
    }
    private Map<String, Object> body(String type, String field, Object value) {
        var body = new HashMap<String, Object>();
        body.put("type", type); body.put("clientMsgId", key());
        if (field != null) { body.put(field, value); }
        return body;
    }
    private String uploadImage(Account owner) throws Exception {
        BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        return data(mvc.perform(multipart("/api/images").file(new MockMultipartFile("file", "a.png", "image/png", png.toByteArray()))
                .header("Authorization", "Bearer " + owner.token()))).path("imageId").asText();
    }
    private JsonNode uploadFile(Account owner, String name, String mime, byte[] bytes) throws Exception {
        return data(mvc.perform(multipart("/api/chat-files").file(new MockMultipartFile("file", name, mime, bytes))
                .header("Authorization", "Bearer " + owner.token())));
    }
    private ResultActions download(String fileId, Account actor) throws Exception {
        var request = get("/api/chat-files/" + fileId);
        if (actor != null) { request.header("Authorization", "Bearer " + actor.token()); }
        return mvc.perform(request);
    }

    @Test
    void imageFileAndLocationMessagesCarryAttachmentsAndReadablePreviews() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower);

        JsonNode image = data(post(id, body("IMAGE", "imageId", uploadImage(borrower)), borrower));
        assertThat(image.path("type").asText()).isEqualTo("IMAGE");
        assertThat(image.path("content").asText()).isEqualTo("[图片]");
        assertThat(image.path("attachment").path("url").asText()).startsWith("/files/").endsWith(".png");
        assertThat(image.path("attachment").has("lat")).isFalse();

        JsonNode uploaded = uploadFile(borrower, "../../借用清单.pdf", "application/pdf", "清单".getBytes(StandardCharsets.UTF_8));
        assertThat(uploaded.path("name").asText()).isEqualTo("借用清单.pdf");
        JsonNode file = data(post(id, body("FILE", "fileId", uploaded.path("fileId").asText()), borrower));
        assertThat(file.path("content").asText()).isEqualTo("[文件] 借用清单.pdf");
        assertThat(file.path("attachment").path("name").asText()).isEqualTo("借用清单.pdf");
        assertThat(file.path("attachment").path("size").asLong()).isEqualTo(6);
        assertThat(file.path("attachment").path("mime").asText()).isEqualTo("application/pdf");
        assertThat(file.path("attachment").path("url").asText()).isEqualTo("/api/chat-files/" + uploaded.path("fileId").asText());

        JsonNode location = data(post(id, body("LOCATION", "location",
                Map.of("lat", 30.51234567, "lng", 114.4123456, "label", "  东门交接点 ")), owner));
        assertThat(location.path("content").asText()).isEqualTo("[位置] 东门交接点");
        assertThat(location.path("attachment").path("lat").asDouble()).isEqualTo(30.5123457);
        assertThat(location.path("attachment").path("label").asText()).isEqualTo("东门交接点");

        JsonNode text = data(post(id, Map.of("content", "旧客户端不带 type", "clientMsgId", key()), borrower));
        assertThat(text.path("type").asText()).isEqualTo("TEXT");
        assertThat(text.has("attachment") && !text.path("attachment").isNull()).isFalse();

        JsonNode history = data(read("/api/conversations/" + id + "/messages", owner));
        assertThat(history.get(0).path("attachment").path("url").asText()).isEqualTo(image.path("attachment").path("url").asText());
        assertThat(history.get(1).path("attachment").path("fileId").asText()).isEqualTo(uploaded.path("fileId").asText());
        assertThat(history.get(2).path("attachment").path("lng").asDouble()).isEqualTo(114.4123456);
        read("/api/conversations", owner).andExpect(jsonPath("$.data.list[0].lastMessage").value("旧客户端不带 type"));
        assertThat(jdbc.queryForObject("SELECT owner_unread FROM conversations WHERE id=?", Integer.class, id)).isEqualTo(3);
    }

    @Test
    void attachmentsMustBeValidAndOwnedBySender() throws Exception {
        Account owner = account(), borrower = account(), stranger = account(); long id = open(item(owner), borrower);
        String strangersImage = uploadImage(stranger);
        String strangersFile = uploadFile(stranger, "x.txt", "text/plain", new byte[]{1}).path("fileId").asText();
        post(id, body("IMAGE", null, null), borrower).andExpect(status().isBadRequest());
        post(id, body("IMAGE", "imageId", strangersImage), borrower).andExpect(status().isForbidden());
        post(id, body("FILE", "fileId", strangersFile), borrower).andExpect(status().isForbidden());
        post(id, body("FILE", "fileId", "0".repeat(32)), borrower).andExpect(status().isBadRequest());
        post(id, body("FILE", "fileId", "../etc/passwd"), borrower).andExpect(status().isBadRequest());
        post(id, body("LOCATION", null, null), borrower).andExpect(status().isBadRequest());
        post(id, body("LOCATION", "location", Map.of("lat", 91, "lng", 114, "label", "越界")), borrower).andExpect(status().isBadRequest());
        post(id, body("LOCATION", "location", Map.of("lat", 30, "lng", 114, "label", " ")), borrower).andExpect(status().isBadRequest());
        post(id, body("VIDEO", "content", "不支持"), borrower).andExpect(status().isBadRequest());
        post(id, body("TEXT", "content", " "), borrower).andExpect(status().isBadRequest());
        assertThat(count(id, "messages", "conversation_id")).isZero();

        String mine = uploadImage(borrower);
        send("/api/conversations/" + id + "/messages", body("IMAGE", "imageId", mine), stranger).andExpect(status().isForbidden());
    }

    @Test
    void chatFilesDownloadOnlyForUploaderAndConversationParties() throws Exception {
        Account owner = account(), borrower = account(), stranger = account(); long id = open(item(owner), borrower);
        byte[] bytes = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
        String fileId = uploadFile(borrower, "页面.html", "text/html", bytes).path("fileId").asText();

        download(fileId, borrower).andExpect(status().isOk()).andExpect(content().bytes(bytes));
        download(fileId, owner).andExpect(status().isNotFound());
        post(id, body("FILE", "fileId", fileId), borrower).andExpect(status().isOk());

        download(fileId, owner).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/octet-stream"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment;")))
                .andExpect(content().bytes(bytes));
        download(fileId, stranger).andExpect(status().isNotFound());
        download(fileId, null).andExpect(status().isUnauthorized());
        download("not-a-file-id", owner).andExpect(status().isNotFound());

        mvc.perform(multipart("/api/chat-files").file(new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0]))
                .header("Authorization", "Bearer " + borrower.token())).andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/chat-files").file(new MockMultipartFile("file", "big.bin", "application/octet-stream",
                        new byte[(int) (10L * 1024 * 1024) + 1]))
                .header("Authorization", "Bearer " + borrower.token())).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value(41301));
        mvc.perform(multipart("/api/chat-files").file(new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1})))
                .andExpect(status().isUnauthorized());
    }
}
