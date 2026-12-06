package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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
}
