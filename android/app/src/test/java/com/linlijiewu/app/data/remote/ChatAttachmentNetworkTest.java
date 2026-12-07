package com.linlijiewu.app.data.remote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import java.util.concurrent.TimeUnit;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** v0.6 聊天附件契约：发送体只带对应字段、回包解析附件、文件上传走 /chat-files。 */
public class ChatAttachmentNetworkTest {
    private MockWebServer server;
    private LinliApi api;

    @Before public void start() throws Exception {
        server = new MockWebServer();
        server.start();
        api = ApiClient.create(server.url("/api/").toString(), () -> "test-token");
    }

    @After public void stop() throws Exception {
        server.shutdown();
    }

    private void respond(String data) {
        server.enqueue(new MockResponse().setHeader("Content-Type", "application/json")
                .setBody("{\"code\":0,\"data\":" + data + "}"));
    }

    private JsonObject sentBody(ChatData.Send send) throws Exception {
        respond("{\"id\":1,\"conversationId\":8,\"senderId\":1,\"content\":\"x\",\"clientMsgId\":\"k\"}");
        api.sendMessage(8, send).execute();
        return JsonParser.parseString(server.takeRequest(2, TimeUnit.SECONDS).getBody().readUtf8()).getAsJsonObject();
    }

    @Test public void textBodyStaysCompatibleWithV05() throws Exception {
        JsonObject body = sentBody(new ChatData.Send("你好", "k1"));
        assertEquals("你好", body.get("content").getAsString());
        assertFalse(body.has("type"));
        assertFalse(body.has("imageId"));
        assertFalse(body.has("location"));
    }

    @Test public void attachmentBodiesCarryOnlyTheirFields() throws Exception {
        JsonObject image = sentBody(ChatData.Send.image("a".repeat(32), "k2"));
        assertEquals("IMAGE", image.get("type").getAsString());
        assertEquals("a".repeat(32), image.get("imageId").getAsString());
        assertFalse(image.has("content"));
        JsonObject file = sentBody(ChatData.Send.file("b".repeat(32), "k3"));
        assertEquals("FILE", file.get("type").getAsString());
        assertEquals("b".repeat(32), file.get("fileId").getAsString());
        JsonObject location = sentBody(ChatData.Send.location(30.5123456, 114.4123456, "东门交接点", "k4"));
        assertEquals("LOCATION", location.get("type").getAsString());
        assertEquals(30.5123456, location.getAsJsonObject("location").get("lat").getAsDouble(), 1e-9);
        assertEquals("东门交接点", location.getAsJsonObject("location").get("label").getAsString());
    }

    @Test public void decodesAttachmentsAndDefaultsOldMessagesToText() throws Exception {
        respond("[{\"id\":1,\"conversationId\":8,\"senderId\":2,\"content\":\"旧消息\",\"clientMsgId\":\"a\"},"
                + "{\"id\":2,\"conversationId\":8,\"senderId\":2,\"content\":\"[图片]\",\"clientMsgId\":\"b\",\"type\":\"IMAGE\",\"attachment\":{\"url\":\"/files/x.png\"}},"
                + "{\"id\":3,\"conversationId\":8,\"senderId\":2,\"content\":\"[文件] a.pdf\",\"clientMsgId\":\"c\",\"type\":\"FILE\","
                + "\"attachment\":{\"url\":\"/api/chat-files/f\",\"fileId\":\"f\",\"name\":\"a.pdf\",\"size\":2048,\"mime\":\"application/pdf\"}},"
                + "{\"id\":4,\"conversationId\":8,\"senderId\":2,\"content\":\"[位置] 东门\",\"clientMsgId\":\"d\",\"type\":\"LOCATION\","
                + "\"attachment\":{\"lat\":30.5,\"lng\":114.4,\"label\":\"东门\"}}]");
        var list = api.messages(8, null, null, 30).execute().body().getData();
        assertEquals(ChatData.TEXT, list.get(0).kind());
        assertNull(list.get(0).attachment);
        assertEquals("/files/x.png", list.get(1).attachment.url);
        assertEquals(Long.valueOf(2048), list.get(2).attachment.size);
        assertEquals("a.pdf", list.get(2).attachment.name);
        assertEquals(ChatData.LOCATION, list.get(3).kind());
        assertEquals(114.4, list.get(3).attachment.lng, 1e-9);
    }

    @Test public void chatFileUploadIsMultipartToChatFiles() throws Exception {
        respond("{\"fileId\":\"f\",\"url\":\"/api/chat-files/f\",\"name\":\"清单.pdf\",\"size\":3,\"mime\":\"application/pdf\"}");
        var part = MultipartBody.Part.createFormData("file", "清单.pdf",
                RequestBody.create(new byte[]{1, 2, 3}, MediaType.parse("application/pdf")));
        assertEquals("f", api.uploadChatFile(part).execute().body().getData().fileId);
        var request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("POST", request.getMethod());
        assertEquals("/api/chat-files", request.getPath());
        assertTrue(request.getHeader("Content-Type").startsWith("multipart/form-data"));
        assertEquals("Bearer test-token", request.getHeader("Authorization"));
    }
}
