package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.databind.JsonNode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.linlijiewu.server.borrow.BorrowExpiryTransactions;
import com.linlijiewu.server.borrow.BorrowTransactions;
import com.linlijiewu.server.chat.ChatModels;
import com.linlijiewu.server.chat.ChatService;
import com.linlijiewu.server.push.PushHub;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:week4ws;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
class WebSocketIntegrationTest extends BorrowTestSupport {
    @LocalServerPort int port;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ChatService chat;
    @Autowired BorrowTransactions borrowing;
    @Autowired BorrowExpiryTransactions expiry;
    @Autowired PushHub hub;
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Socket> sockets = new ArrayList<>();

    private static class Socket implements WebSocket.Listener {
        WebSocket ws;
        final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder text = new StringBuilder();
        @Override public void onOpen(WebSocket socket) { socket.request(1); }
        @Override public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            text.append(data);
            if (last) { messages.add(text.toString()); text.setLength(0); }
            socket.request(1); return CompletableFuture.completedFuture(null);
        }
        @Override public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
            closed.complete(status); return CompletableFuture.completedFuture(null);
        }
        @Override public void onError(WebSocket socket, Throwable error) { closed.completeExceptionally(error); }
        String take() throws Exception {
            String result = messages.poll(5, TimeUnit.SECONDS);
            assertThat(result).as("等待 WebSocket 消息").isNotNull(); return result;
        }
        void quiet() throws Exception { assertThat(messages.poll(200, TimeUnit.MILLISECONDS)).isNull(); }
    }

    private Socket connect(Account actor) throws Exception { return connect(actor.token(), false); }
    private Socket connect(String token, boolean header) throws Exception {
        Socket listener = new Socket();
        var builder = CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5));
        if (header) { builder.header("Authorization", "Bearer " + token); }
        listener.ws = builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws" + (header ? "" : "?token=" + token)), listener).get(6, TimeUnit.SECONDS);
        sockets.add(listener);
        listener.ws.sendText("ping", true).get(5, TimeUnit.SECONDS);
        assertThat(listener.take()).isEqualTo("pong");
        return listener;
    }
    @AfterEach void closeSockets() { sockets.forEach(socket -> socket.ws.abort()); }

    @Test void resettingPasswordDropsOldConnections() throws Exception {
        String name = "w" + key().replace("-", "").substring(0, 12);
        var created = data(send("/api/auth/register", Map.of("username", name, "password", "password123", "nickname", "【测试】找回",
                "securityQuestion", "【测试】问题", "securityAnswer", "王"), null));
        Account old = new Account(created.path("user").path("id").asLong(), created.path("token").asText());
        Socket mine = connect(old), other = connect(account());
        String renewed = data(send("/api/auth/recovery/reset",
                Map.of("username", name, "answer", "王", "newPassword", "newpass456"), null)).path("token").asText();
        assertThat(mine.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> connect(old)).cause().isInstanceOfSatisfying(
                WebSocketHandshakeException.class, refused -> assertThat(refused.getResponse().statusCode()).isEqualTo(401));
        connect(renewed, true);
        other.quiet();
        assertThat(other.closed).isNotDone();
    }

    private long open(long item, Account borrower) throws Exception {
        return data(send("/api/conversations", Map.of("itemId", item), borrower)).path("id").asLong();
    }
    private JsonNode message(long id, Account actor, String key) throws Exception {
        return data(send("/api/conversations/" + id + "/messages", Map.of("content", "【测试】实时消息", "clientMsgId", key), actor));
    }
    private void event(Socket socket, String type, String state) throws Exception {
        var event = json.readTree(socket.take());
        assertThat(event.path("type").asText()).isEqualTo(type);
        if (state != null) { assertThat(event.path("data").path("status").asText()).isEqualTo(state); }
    }

    @Test
    void handshakeRejectsMissingInvalidExpiredDuplicateAndAmbiguousCredentials() throws Exception {
        Account actor = account();
        String expired = Jwts.builder().issuer("linli-jiewu").subject(Long.toString(actor.id()))
                .expiration(Date.from(Instant.now().minusSeconds(30)))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode("dGVzdC1vbmx5LXNlY3JldC1mb3ItbG9jYWwtdGVzdHMtMzItYnl0ZXM="))).compact();
        for (String query : List.of("", "?token", "?token=", "?token=garbage", "?token=" + expired,
                "?token=" + actor.token() + "&token=" + actor.token())) {
            var future = CLIENT.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws" + query), new Socket());
            var failure = future.handle((value, error) -> error).get(6, TimeUnit.SECONDS);
            assertThat(failure).isNotNull();
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            assertThat(cause).isInstanceOf(WebSocketHandshakeException.class);
            assertThat(((WebSocketHandshakeException) cause).getResponse().statusCode()).isEqualTo(401);
        }
        var failure = CLIENT.newWebSocketBuilder().header("Authorization", "Bearer " + actor.token())
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws?token=" + actor.token()), new Socket())
                .handle((value, error) -> error).get(6, TimeUnit.SECONDS);
        assertThat(failure).isNotNull();
        connect(actor.token(), true);
    }

    @Test
    void onlyTheRecipientReceivesCommittedMessagesOnAllTheirConnections() throws Exception {
        Account owner = account(), borrower = account(), stranger = account(); long id = open(item(owner), borrower);
        Socket one = connect(owner), two = connect(owner), sender = connect(borrower), other = connect(stranger);
        String key = key(); var saved = message(id, borrower, key);
        for (Socket recipient : List.of(one, two)) {
            var event = json.readTree(recipient.take());
            assertThat(event.path("type").asText()).isEqualTo("MESSAGE");
            assertThat(event.path("data").path("id").asLong()).isEqualTo(saved.path("id").asLong());
            assertThat(event.path("data").path("conversationId").asLong()).isEqualTo(id);
        }
        message(id, borrower, key);
        one.quiet(); two.quiet(); sender.quiet(); other.quiet();
    }

    @Test
    void borrowStateEventsGoOnlyToBothPartiesAndInvalidActionsDoNotPush() throws Exception {
        Account owner = account(), borrower = account(), stranger = account(); long item = item(owner);
        Socket a = connect(owner), b = connect(borrower), c = connect(stranger);
        String key = key(); var request = application(item, key);
        long order = data(send("/api/borrows", request, borrower)).path("id").asLong();
        event(a, "BORROW_UPDATED", "PENDING"); event(b, "BORROW_UPDATED", "PENDING");
        send("/api/borrows", request, borrower).andExpect(status().isOk()); a.quiet(); b.quiet();
        for (var step : List.of(Map.entry("accept", "ACCEPTED"), Map.entry("handover", "BORROWING"),
                Map.entry("return", "RETURNING"), Map.entry("confirm-return", "COMPLETED"))) {
            action(order, step.getKey(), step.getKey().equals("return") ? borrower : owner).andExpect(status().isOk());
            event(a, "BORROW_UPDATED", step.getValue()); event(b, "BORROW_UPDATED", step.getValue());
        }
        action(order, "accept", owner).andExpect(status().isConflict()); a.quiet(); b.quiet(); c.quiet();
    }

    @Test
    void transactionRollbackSuppressesMessageAndBorrowEventsAndCommitDeliversAfterward() throws Exception {
        Account owner = account(), borrower = account(); long item = item(owner), id = open(item, borrower);
        long order = borrow(item, borrower);
        Socket a = connect(owner), b = connect(borrower);
        var transaction = new TransactionTemplate(transactionManager);
        transaction.execute(status -> {
            chat.send(id, borrower.id(), new ChatModels.Send("【测试】回滚消息", key()));
            borrowing.change(order, owner.id(), "accept", null);
            status.setRollbackOnly(); return null;
        });
        a.quiet(); b.quiet();
        assertThat(count(id, "messages", "conversation_id")).isZero();
        assertThat(data(read("/api/borrows/" + order, owner)).path("status").asText()).isEqualTo("PENDING");
        transaction.execute(status -> {
            chat.send(id, borrower.id(), new ChatModels.Send("【测试】提交消息", key()));
            assertThat(a.messages).isEmpty(); return null;
        });
        event(a, "MESSAGE", null); b.quiet();
        assertThat(count(id, "messages", "conversation_id")).isEqualTo(1);
    }

    @Test
    void systemExpiryPushesOnceToBothParties() throws Exception {
        Account owner = account(), borrower = account(); long order = borrow(item(owner), borrower);
        Socket a = connect(owner), b = connect(borrower);
        LocalDateTime cutoff = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0);
        jdbc.update("UPDATE borrows SET expires_at=? WHERE id=?", cutoff, order);
        assertThat(expiry.expire(order, cutoff)).isTrue();
        event(a, "BORROW_UPDATED", "CANCELLED"); event(b, "BORROW_UPDATED", "CANCELLED");
        assertThat(expiry.expire(order, cutoff)).isFalse(); a.quiet(); b.quiet();
    }

    @Test
    void websocketCannotSendChatAndBinaryInputIsRejected() throws Exception {
        Account actor = account(); Socket text = connect(actor);
        text.ws.sendText("{\"type\":\"MESSAGE\"}", true).get(5, TimeUnit.SECONDS);
        assertThat(text.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        Socket binary = connect(actor);
        binary.ws.sendBinary(ByteBuffer.wrap(new byte[]{1}), true).get(5, TimeUnit.SECONDS);
        assertThat(binary.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1003);
        assertThat(count(actor.id(), "messages", "sender_id")).isZero();
    }

    @Test
    void idleCleanupReconnectAndRestCursorRecoverMissedMessages() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower);
        Socket first = connect(owner); long before = message(id, borrower, key()).path("id").asLong();
        event(first, "MESSAGE", null);
        hub.reap(Instant.now().plusSeconds(91));
        assertThat(first.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        long missed = message(id, borrower, key()).path("id").asLong();
        Socket reconnected = connect(owner);
        var recovered = data(read("/api/conversations/" + id + "/messages?afterId=" + before, owner));
        assertThat(recovered.size()).isEqualTo(1); assertThat(recovered.get(0).path("id").asLong()).isEqualTo(missed);
        message(id, borrower, key()); event(reconnected, "MESSAGE", null);
        hub.reap(Instant.now().plus(Duration.ofDays(8)));
        assertThat(reconnected.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
    }

    @Test
    void foreignBrowserOriginsAreRejected() throws Exception {
        Account actor = account();
        var failure = CLIENT.newWebSocketBuilder().header("Origin", "https://unrelated.invalid")
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws?token=" + actor.token()), new Socket())
                .handle((value, error) -> error).get(6, TimeUnit.SECONDS);
        assertThat(failure).isNotNull();
        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
        assertThat(cause).isInstanceOf(WebSocketHandshakeException.class);
        assertThat(((WebSocketHandshakeException) cause).getResponse().statusCode()).isEqualTo(403);
    }

    @Test
    void concurrentCommittedMessagesShareASocketWithoutLosingOrDuplicatingEvents() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower);
        Socket receiver = connect(owner);
        List<Callable<Long>> calls = new ArrayList<>();
        for (int i = 0; i < 8; i++) { calls.add(() -> message(id, borrower, key()).path("id").asLong()); }
        Set<Long> saved = new HashSet<>(BorrowConcurrencyIntegrationTest.race(calls));
        Set<Long> received = new HashSet<>();
        for (int i = 0; i < 8; i++) {
            var event = json.readTree(receiver.take());
            assertThat(event.path("type").asText()).isEqualTo("MESSAGE");
            assertThat(received.add(event.path("data").path("id").asLong())).isTrue();
        }
        assertThat(received).isEqualTo(saved);
        receiver.ws.sendText("ping", true).get(5, TimeUnit.SECONDS);
        assertThat(receiver.take()).isEqualTo("pong");
    }
}
