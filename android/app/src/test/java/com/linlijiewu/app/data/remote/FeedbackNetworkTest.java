package com.linlijiewu.app.data.remote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** 接口 v0.7：账号找回、密保、资料、订单搜索与删除的请求格式。 */
public class FeedbackNetworkTest {
    private final MockWebServer server = new MockWebServer();
    private LinliApi api;

    @Before public void start() throws Exception {
        server.start();
        api = ApiClient.create(server.url("/api/").toString(), () -> "t");
    }

    @After public void stop() throws Exception { server.shutdown(); }

    private void reply(String data) {
        server.enqueue(new MockResponse().setHeader("Content-Type", "application/json")
                .setBody("{\"code\":0,\"message\":\"ok\",\"data\":" + data + "}"));
    }

    @Test public void profileOmitsUntouchedFieldsAndSendsEmptyToClear() throws Exception {
        reply("{\"id\":1,\"nickname\":\"n\",\"bio\":\"\"}");
        AuthData.User user = api.updateMe(new AuthData.Profile("n", "c")).execute().body().getData();
        String body = server.takeRequest().getBody().readUtf8();
        assertFalse(body.contains("bio"));
        assertFalse(body.contains("avatarImageId"));
        assertEquals("", user.bio);
        assertNull(user.securityQuestion);

        reply("{\"id\":1}");
        AuthData.Profile clear = new AuthData.Profile("n", "c");
        clear.bio = "";
        clear.avatarImageId = "";
        assertNull(api.updateMe(clear).execute().body().getData().bio);
        body = server.takeRequest().getBody().readUtf8();
        assertTrue(body.contains("\"bio\":\"\"") && body.contains("\"avatarImageId\":\"\""));
    }

    @Test public void recoveryKeepsUsernameOutOfTheUrl() throws Exception {
        reply("{\"username\":\"fsy01\",\"question\":\"q\"}");
        assertEquals("q", api.recoveryQuestion(new AuthData.RecoveryLookup("fsy01")).execute().body().getData().question);
        RecordedRequest request = server.takeRequest();
        assertEquals("POST /api/auth/recovery/question HTTP/1.1", request.getRequestLine());

        reply("{\"token\":\"x\",\"expiresIn\":1,\"user\":{\"id\":1}}");
        assertEquals("x", api.resetPassword(new AuthData.RecoveryReset("fsy01", "a", "newpass")).execute().body().getData().token);
        request = server.takeRequest();
        assertEquals("/api/auth/recovery/reset", request.getPath());
        assertTrue(request.getBody().readUtf8().contains("\"newPassword\":\"newpass\""));
    }

    @Test public void ordersSearchAndDelete() throws Exception {
        reply("{\"total\":0,\"page\":1,\"size\":20,\"list\":[]}");
        api.searchBorrows("owner", null, "a&b 帐", 1, 20).execute();
        RecordedRequest request = server.takeRequest();
        assertEquals("a&b 帐", request.getRequestUrl().queryParameter("keyword"));
        assertNull(request.getRequestUrl().queryParameter("status"));

        reply("{\"id\":5}");
        assertEquals(5, api.deleteBorrow(5).execute().body().getData().id);
        assertEquals("DELETE /api/borrows/5 HTTP/1.1", server.takeRequest().getRequestLine());
    }
}
