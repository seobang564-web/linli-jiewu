package com.linlijiewu.app.data.remote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** 聊天补全的接口契约：未读汇总、会话的物品状态与最近订单、beforeId 向上翻页。 */
public class ChatCompleteNetworkTest {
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

    @Test public void unreadTotalUsesSummaryEndpoint() throws Exception {
        respond("{\"unread\":6}");
        assertEquals(6, api.unreadTotal().execute().body().getData().unread);
        var request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("GET", request.getMethod());
        assertEquals("/api/conversations/unread", request.getPath());
        assertEquals("Bearer test-token", request.getHeader("Authorization"));
    }

    @Test public void conversationDecodesItemStatusAndLatestBorrow() throws Exception {
        respond("{\"total\":2,\"page\":1,\"size\":20,\"list\":["
                + "{\"id\":8,\"item\":{\"id\":12,\"title\":\"双人帐篷\",\"status\":\"RESERVED\"},\"peer\":{\"id\":2,\"nickname\":\"骐泽\"},"
                + "\"unread\":0,\"latestBorrow\":{\"id\":5,\"status\":\"ACCEPTED\"}},"
                + "{\"id\":9,\"item\":{\"id\":13,\"title\":\"电钻\"},\"peer\":{\"id\":3,\"nickname\":\"召然\"},\"unread\":1,\"latestBorrow\":null}]}");
        ChatData.Page page = api.conversations(1, 20).execute().body().getData();
        assertEquals("RESERVED", page.list.get(0).item.status);
        assertEquals(5, page.list.get(0).latestBorrow.id);
        assertEquals("ACCEPTED", page.list.get(0).latestBorrow.status);
        assertNull("旧服务端或无订单时为空", page.list.get(1).latestBorrow);
        assertNull(page.list.get(1).item.status);
    }

    @Test public void olderHistoryUsesBeforeIdWithoutAfterId() throws Exception {
        respond("[{\"id\":40,\"conversationId\":8,\"senderId\":2,\"content\":\"更早\",\"clientMsgId\":\"k\",\"createdAt\":\"2026-12-01T09:00:00+08:00\"}]");
        var list = api.messages(8, 41L, null, 30).execute().body().getData();
        assertEquals(40, list.get(0).id);
        assertEquals("/api/conversations/8/messages?beforeId=41&limit=30", server.takeRequest(2, TimeUnit.SECONDS).getPath());
    }

    @Test public void catchUpPollAllowsAfterIdZero() throws Exception {
        respond("[]");
        api.messages(8, null, 0L, 100).execute();
        assertEquals("/api/conversations/8/messages?afterId=0&limit=100", server.takeRequest(2, TimeUnit.SECONDS).getPath());
    }
}
