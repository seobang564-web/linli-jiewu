package com.linlijiewu.app.data.remote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import java.util.concurrent.TimeUnit;
import com.google.gson.JsonParser;
import com.linlijiewu.app.data.model.ChatMessage;
import com.linlijiewu.app.util.TimeText;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** 第 4 周聊天接口契约：路径、参数、请求体与回包字段。 */
public class Week4NetworkTest {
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

    @Test public void conversationListUsesPaginationAndDecodesPeerAndUnread() throws Exception {
        respond("{\"total\":2,\"page\":1,\"size\":20,\"list\":[{\"id\":8,\"item\":{\"id\":12,"
                + "\"title\":\"双人帐篷\",\"coverUrl\":\"/files/a.png\"},\"peer\":{\"id\":2,\"nickname\":\"骐泽\"},"
                + "\"lastMessage\":\"明天下午可以吗\",\"lastMessageAt\":\"2026-11-23T16:48:00+08:00\",\"unread\":2}]}");
        ChatData.Page page = api.conversations(1, 20).execute().body().getData();
        var request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("/api/conversations?page=1&size=20", request.getPath());
        assertEquals("Bearer test-token", request.getHeader("Authorization"));
        assertEquals(8, page.list.get(0).id);
        assertEquals("骐泽", page.list.get(0).peer.nickname);
        assertEquals(2, page.list.get(0).unread);
        assertEquals("2026-11-23T16:48:00+08:00", page.list.get(0).lastMessageAt);
    }

    @Test public void openConversationPostsItemIdOnly() throws Exception {
        respond("{\"id\":8,\"item\":{\"id\":12,\"title\":\"双人帐篷\"},\"peer\":{\"id\":1,\"nickname\":\"舒煜\"},\"unread\":0}");
        assertEquals(8, api.openConversation(new ChatData.Open(12)).execute().body().getData().id);
        var request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("POST", request.getMethod());
        assertEquals("/api/conversations", request.getPath());
        var body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
        assertEquals(12, body.get("itemId").getAsInt());
        assertFalse(body.has("userId"));
    }

    @Test public void pollingUsesAfterIdWhileHistoryInitiallyHasNoCursor() throws Exception {
        respond("[{\"id\":101,\"conversationId\":8,\"senderId\":2,\"content\":\"明天下午可以吗\","
                + "\"clientMsgId\":\"uuid-1\",\"createdAt\":\"2026-11-23T16:48:00+08:00\"}]");
        var history = api.messages(8, null, null, 30).execute().body().getData();
        var request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("/api/conversations/8/messages?limit=30", request.getPath());
        assertEquals(101, history.get(0).id);

        respond("[]");
        api.messages(8, null, 101L, 100).execute();
        assertEquals("/api/conversations/8/messages?afterId=101&limit=100",
                server.takeRequest(2, TimeUnit.SECONDS).getPath());
    }

    @Test public void sendingKeepsClientMessageIdForServerSideIdempotency() throws Exception {
        respond("{\"id\":102,\"conversationId\":8,\"senderId\":2,\"content\":\"在的\",\"clientMsgId\":\"uuid-2\"}");
        ChatData.Message sent = api.sendMessage(8, new ChatData.Send("在的", "uuid-2")).execute().body().getData();
        var request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("/api/conversations/8/messages", request.getPath());
        var body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
        assertEquals("在的", body.get("content").getAsString());
        assertEquals("uuid-2", body.get("clientMsgId").getAsString());
        assertEquals(102, sent.id);
    }

    @Test public void readMarksConversationOnEnter() throws Exception {
        respond("{\"unread\":0}");
        api.readConversation(8).execute();
        var request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("POST", request.getMethod());
        assertEquals("/api/conversations/8/read", request.getPath());
    }

    @Test public void ownBubblesAlignWithServerEchoByClientMessageId() {
        ChatData.Message echo = new ChatData.Message();
        echo.id = 102; echo.conversationId = 8; echo.senderId = 2; echo.content = "在的"; echo.clientMsgId = "uuid-2";
        ChatMessage mine = ChatMessage.of(echo, 2);
        assertEquals(ChatMessage.Type.MINE, mine.type);
        assertEquals("uuid-2", mine.clientMsgId);
        ChatMessage peer = ChatMessage.of(echo, 1);
        assertEquals(ChatMessage.Type.PEER, peer.type);
        assertEquals(ChatMessage.State.SENDING, ChatMessage.pending("在的", "uuid-2").state);
        assertEquals("uuid-2", ChatMessage.failed("在的", "uuid-2").clientMsgId);
    }

    @Test public void timeDividerOnlyAppearsWhenGapIsLongEnough() {
        assertTrue(TimeText.needsDivider(null, "2026-11-23T16:48:00+08:00"));
        assertFalse(TimeText.needsDivider("2026-11-23T16:48:00+08:00", "2026-11-23T16:50:00+08:00"));
        assertTrue(TimeText.needsDivider("2026-11-23T16:48:00+08:00", "2026-11-23T16:54:00+08:00"));
    }
}
