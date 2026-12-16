package com.linlijiewu.server.push;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.adapter.NativeWebSocketSession;

@Component
public class PushHub {
    private static final Logger LOG = LoggerFactory.getLogger(PushHub.class);
    private record Envelope(String type, Object data) { }
    private record Client(long userId, Instant expiresAt, WebSocketSession socket, AtomicLong lastPing) { }
    private final ConcurrentMap<String, Client> clients = new ConcurrentHashMap<>();
    private final ObjectMapper json;
    public PushHub(ObjectMapper json) { this.json = json; }

    public void register(WebSocketSession socket) {
        Object user = socket.getAttributes().get(PushHandshake.USER), expiry = socket.getAttributes().get(PushHandshake.EXPIRY);
        if (!(user instanceof Long id) || !(expiry instanceof Instant expiresAt) || !expiresAt.isAfter(Instant.now())) {
            close(socket, CloseStatus.POLICY_VIOLATION); return;
        }
        socket.setTextMessageSizeLimit(64);
        if (socket instanceof NativeWebSocketSession nativeSocket) {
            jakarta.websocket.Session transport = nativeSocket.getNativeSession(jakarta.websocket.Session.class);
            if (transport != null) { transport.getUserProperties().put("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT", 5000L); }
        }
        clients.put(socket.getId(), new Client(id, expiresAt, new ConcurrentWebSocketSessionDecorator(socket, 5000, 64 * 1024),
                new AtomicLong(System.currentTimeMillis())));
    }

    public void ping(WebSocketSession socket, String text) {
        Client client = clients.get(socket.getId());
        if (client == null) { close(socket, CloseStatus.POLICY_VIOLATION); return; }
        if (!"ping".equals(text)) { remove(socket.getId(), CloseStatus.POLICY_VIOLATION); return; }
        if (!valid(socket.getId(), client, Instant.now())) { return; }
        client.lastPing.set(System.currentTimeMillis());
        send(socket.getId(), client, "pong");
    }

    public void publish(long userId, String type, Object data) {
        String payload;
        try { payload = json.writeValueAsString(new Envelope(type, data)); }
        catch (JsonProcessingException exception) { LOG.warn("推送序列化失败，事件类型 {}", type); return; }
        clients.forEach((id, client) -> {
            if (client.userId == userId && valid(id, client, Instant.now())) { send(id, client, payload); }
        });
    }

    /** 断开某个账号的全部连接；客户端重连时会因凭据失效收到 401。 */
    public void disconnect(long userId) {
        clients.forEach((id, client) -> {
            if (client.userId == userId) { remove(id, CloseStatus.POLICY_VIOLATION); }
        });
    }

    private void send(String id, Client client, String payload) {
        try { client.socket.sendMessage(new TextMessage(payload)); }
        catch (IOException | RuntimeException exception) { remove(id, CloseStatus.SERVER_ERROR); }
    }

    private boolean valid(String id, Client client, Instant now) {
        if (!client.expiresAt.isAfter(now) || !client.socket.isOpen()) {
            remove(id, CloseStatus.POLICY_VIOLATION); return false;
        }
        return true;
    }

    @Scheduled(fixedDelay = 30000)
    public void sweep() { reap(Instant.now()); }

    public void reap(Instant now) {
        clients.forEach((id, client) -> {
            if (valid(id, client, now) && now.toEpochMilli() - client.lastPing.get() > 90000) { remove(id, CloseStatus.POLICY_VIOLATION); }
        });
    }

    public void remove(String id, CloseStatus status) {
        Client client = clients.remove(id);
        if (client != null) { close(client.socket, status); }
    }
    private static void close(WebSocketSession socket, CloseStatus status) {
        try { socket.close(status); } catch (IOException | RuntimeException ignored) { }
    }
}
