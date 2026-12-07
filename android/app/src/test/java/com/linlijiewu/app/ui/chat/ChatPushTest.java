package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.linlijiewu.app.data.remote.ChatData;

import org.junit.Test;

/**
 * 回归用例：线上真机曾在进入聊天页时崩溃，
 * 原因是把 ws scheme 直接塞给 OkHttp 的 HttpUrl（只接受 http/https）。
 */
public class ChatPushTest {
    @Test
    public void buildsWebSocketUrlFromHttpBase() {
        assertEquals("ws://10.0.2.2:8080/ws?token=abc",
                ChatPush.webSocketUrl("http://10.0.2.2:8080/api/", "abc"));
    }

    @Test
    public void upgradesToWssForHttpsBase() {
        assertEquals("wss://linli.example.com/ws?token=t1",
                ChatPush.webSocketUrl("https://linli.example.com/api/", "t1"));
    }

    @Test
    public void keepsTokenEncoded() {
        assertEquals("ws://127.0.0.1:18080/ws?token=a.b-c_d",
                ChatPush.webSocketUrl("http://127.0.0.1:18080/api/", "a.b-c_d"));
    }

    @Test
    public void nullWhenNoTokenOrBadBase() {
        assertNull(ChatPush.webSocketUrl("http://127.0.0.1:8080/api/", null));
        assertNull(ChatPush.webSocketUrl("not a url", "abc"));
        assertNull(ChatPush.webSocketUrl(null, "abc"));
    }

    @Test
    public void parsesMessageFrame() {
        ChatPush.Frame frame = ChatPush.parse("{\"type\":\"MESSAGE\",\"data\":{\"id\":101,\"conversationId\":8,"
                + "\"senderId\":2,\"content\":\"明天下午可以吗\",\"clientMsgId\":\"k1\",\"createdAt\":\"2026-12-07T10:00:00+08:00\"}}");
        assertNotNull(frame);
        assertNull(frame.borrow);
        assertEquals(101, frame.message.id);
        assertEquals(8, frame.message.conversationId);
        assertEquals("明天下午可以吗", frame.message.content);
    }

    @Test
    public void parsesBorrowUpdatedFrame() {
        ChatPush.Frame frame = ChatPush.parse("{\"type\":\"BORROW_UPDATED\",\"data\":{\"borrowId\":5,\"status\":\"ACCEPTED\"}}");
        assertNotNull(frame);
        assertNull(frame.message);
        assertEquals(5, frame.borrow.borrowId);
        assertEquals("ACCEPTED", frame.borrow.status);
    }

    @Test
    public void ignoresUnknownOrBrokenFrames() {
        assertNull(ChatPush.parse("pong"));
        assertNull(ChatPush.parse("{\"type\":\"TYPING\",\"data\":{}}"));
        assertNull(ChatPush.parse("{\"type\":\"MESSAGE\"}"));
        assertNull(ChatPush.parse("{\"type\":\"BORROW_UPDATED\",\"data\":{\"status\":\"ACCEPTED\"}}"));
        assertNull(ChatPush.parse("{not json"));
        assertNull(ChatPush.parse(null));
    }

    @Test
    public void filtersMessagesByConversation() {
        ChatData.Message message = new ChatData.Message();
        message.id = 3;
        message.conversationId = 8;
        assertTrue(ChatPush.accepts(8, message));
        assertFalse(ChatPush.accepts(9, message));
        assertTrue("0 表示接收全部会话", ChatPush.accepts(0, message));
        assertFalse("负数只要订单推送", ChatPush.accepts(-1, message));
        message.id = 0;
        assertFalse(ChatPush.accepts(8, message));
        assertFalse(ChatPush.accepts(0, null));
    }
}
