package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;

class ChatIntegrationTest extends BorrowTestSupport {
    private long open(long item, Account borrower) throws Exception {
        return data(send("/api/conversations", Map.of("itemId", item), borrower)).path("id").asLong();
    }
    private long message(long id, Account sender, String text, String key) throws Exception {
        return data(send("/api/conversations/" + id + "/messages", Map.of("content", text, "clientMsgId", key), sender)).path("id").asLong();
    }
    private int unread(long id, boolean owner) {
        return jdbc.queryForObject("SELECT " + (owner ? "owner_unread" : "borrower_unread") + " FROM conversations WHERE id=?", Integer.class, id);
    }

    @Test
    void concurrentOpenAndBorrowingUseOneConversationAndBackfillLegacyOrders() throws Exception {
        Account owner = account(), borrower = account(); long item = item(owner);
        List<Callable<Long>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) { calls.add(() -> open(item, borrower)); }
        var ids = BorrowConcurrencyIntegrationTest.race(calls);
        assertThat(ids.stream().distinct().count()).isEqualTo(1);
        long order = borrow(item, borrower), conversation = ids.get(0);
        assertThat(data(read("/api/borrows/" + order, owner)).path("conversationId").asLong()).isEqualTo(conversation);
        jdbc.update("UPDATE borrows SET conversation_id=NULL WHERE id=?", order);
        assertThat(open(item, borrower)).isEqualTo(conversation);
        assertThat(jdbc.queryForObject("SELECT conversation_id FROM borrows WHERE id=?", Long.class, order)).isEqualTo(conversation);
        long second = borrow(item(owner), borrower);
        assertThat(data(read("/api/borrows/" + second, owner)).path("conversationId").asLong()).isPositive();
    }

    @Test
    void conversationsArePrivateAndExistingOfflineConversationsRemainUsable() throws Exception {
        Account owner = account(), borrower = account(), stranger = account(); long item = item(owner), id = open(item, borrower);
        send("/api/conversations", Map.of("itemId", item), owner).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(40903));
        read("/api/conversations", null).andExpect(status().isUnauthorized());
        read("/api/conversations", stranger).andExpect(jsonPath("$.data.total").value(0));
        for (String endpoint : List.of("/messages", "/read")) {
            if (endpoint.equals("/messages")) {
                read("/api/conversations/" + id + endpoint, stranger).andExpect(status().isForbidden());
                send("/api/conversations/" + id + endpoint, Map.of("content", "越权", "clientMsgId", key()), stranger).andExpect(status().isForbidden());
            } else { send("/api/conversations/" + id + endpoint, null, stranger).andExpect(status().isForbidden()); }
        }
        read("/api/conversations/9223372036854775807/messages", owner).andExpect(status().isNotFound());
        send("/api/items/" + item + "/offline", Map.of(), owner).andExpect(status().isOk());
        assertThat(open(item, borrower)).isEqualTo(id);
        message(id, borrower, "下架后仍可联系", key());
        send("/api/conversations", Map.of("itemId", item), stranger).andExpect(status().isNotFound());
        read("/api/conversations", owner).andExpect(jsonPath("$.data.list[0].peer.id").value(borrower.id()))
                .andExpect(jsonPath("$.data.list[0].peer.contact").doesNotExist());
    }

    @Test
    void messagesAreIdempotentAndOnlyTheRecipientsUnreadCountChanges() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower);
        String key = key().toUpperCase(java.util.Locale.ROOT), content = "消息".repeat(60);
        long message = message(id, borrower, "  " + content + "  ", key);
        assertThat(message(id, borrower, "重试改变内容", key.toLowerCase(java.util.Locale.ROOT))).isEqualTo(message);
        assertThat(count(id, "messages", "conversation_id")).isEqualTo(1);
        assertThat(unread(id, true)).isEqualTo(1); assertThat(unread(id, false)).isZero();
        assertThat(jdbc.queryForObject("SELECT last_message FROM conversations WHERE id=?", String.class, id)).isEqualTo(content.substring(0, 100));
        read("/api/conversations/" + id + "/messages", owner).andExpect(jsonPath("$.data[0].content").value(content));
        assertThat(unread(id, true)).isEqualTo(1);
        message(id, owner, "收到", key());
        send("/api/conversations/" + id + "/read", null, owner).andExpect(jsonPath("$.data.unread").value(0));
        assertThat(unread(id, true)).isZero(); assertThat(unread(id, false)).isEqualTo(1);
    }

    @Test
    void cursorPagingReturnsChronologicalNonOverlappingPages() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) { ids.add(message(id, borrower, "消息" + i, key())); }
        var latest = data(read("/api/conversations/" + id + "/messages?limit=2", owner));
        assertThat(latest.get(0).path("id").asLong()).isEqualTo(ids.get(3));
        assertThat(latest.get(1).path("id").asLong()).isEqualTo(ids.get(4));
        var history = data(read("/api/conversations/" + id + "/messages?limit=2&beforeId=" + ids.get(3), borrower));
        assertThat(history.get(0).path("id").asLong()).isEqualTo(ids.get(1));
        assertThat(history.get(1).path("id").asLong()).isEqualTo(ids.get(2));
        var after = data(read("/api/conversations/" + id + "/messages?limit=2&afterId=" + ids.get(0), owner));
        assertThat(after.get(0).path("id").asLong()).isEqualTo(ids.get(1));
        assertThat(after.get(1).path("id").asLong()).isEqualTo(ids.get(2));
        read("/api/conversations/" + id + "/messages?afterId=" + ids.get(4), owner).andExpect(jsonPath("$.data").isEmpty());
        open(item(owner), borrower);
        read("/api/conversations?page=2&size=1", borrower).andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.list.length()").value(1));
    }

    @Test
    void invalidMessagesCursorsAndPagingAreRejected() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower);
        for (var body : List.of(Map.of("content", " ", "clientMsgId", key()), Map.of("content", "x".repeat(1001), "clientMsgId", key()),
                Map.of("content", "内容", "clientMsgId", "bad key"), Map.of("content", "内容", "clientMsgId", "x".repeat(65)), Map.of())) {
            send("/api/conversations/" + id + "/messages", body, borrower).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40001));
        }
        for (String query : List.of("?beforeId=1&afterId=0", "?beforeId=0", "?afterId=-1", "?limit=0", "?limit=101", "?afterId=abc")) {
            read("/api/conversations/" + id + "/messages" + query, owner).andExpect(status().isBadRequest());
        }
        for (String query : List.of("?page=0", "?size=0", "?size=51")) {
            read("/api/conversations" + query, borrower).andExpect(status().isBadRequest());
        }
        assertThat(count(id, "messages", "conversation_id")).isZero();
    }

    @Test
    void concurrentRetriesDoNotDuplicateMessagesOrUnreadCounts() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower); String key = key();
        List<Callable<Long>> calls = new ArrayList<>();
        for (int i = 0; i < 8; i++) { calls.add(() -> message(id, borrower, "重试", key)); }
        assertThat(BorrowConcurrencyIntegrationTest.race(calls).stream().distinct().count()).isEqualTo(1);
        assertThat(count(id, "messages", "conversation_id")).isEqualTo(1); assertThat(unread(id, true)).isEqualTo(1);
        long other = open(item(owner), borrower);
        send("/api/conversations/" + other + "/messages", Map.of("content", "冲突", "clientMsgId", key), borrower).andExpect(status().isConflict());
        assertThat(count(other, "messages", "conversation_id")).isZero(); assertThat(unread(other, true)).isZero();
    }

    @Test
    void sameKeyRacingAcrossConversationsRollsBackTheLoser() throws Exception {
        Account owner = account(), borrower = account(); long a = open(item(owner), borrower), b = open(item(owner), borrower); String key = key();
        var results = BorrowConcurrencyIntegrationTest.race(List.of(
                () -> send("/api/conversations/" + a + "/messages", Map.of("content", "A", "clientMsgId", key), borrower).andReturn().getResponse().getStatus(),
                () -> send("/api/conversations/" + b + "/messages", Map.of("content", "B", "clientMsgId", key), borrower).andReturn().getResponse().getStatus()));
        assertThat(results).containsExactlyInAnyOrder(200, 409);
        assertThat(count(borrower.id(), "messages", "sender_id")).isEqualTo(1);
        assertThat(unread(a, true) + unread(b, true)).isEqualTo(1);
    }

    @Test
    void previewFailureRollsBackMessageAndUnreadAndReadSendRaceIsConsistent() throws Exception {
        Account owner = account(), borrower = account(); long id = open(item(owner), borrower);
        jdbc.execute("ALTER TABLE conversations ADD CONSTRAINT ck_chat_preview CHECK(id <> " + id + " OR last_message IS NULL)");
        try {
            send("/api/conversations/" + id + "/messages", Map.of("content", "失败回滚", "clientMsgId", key()), borrower).andExpect(status().isInternalServerError());
            assertThat(count(id, "messages", "conversation_id")).isZero(); assertThat(unread(id, true)).isZero();
            assertThat(jdbc.queryForObject("SELECT last_message FROM conversations WHERE id=?", String.class, id)).isNull();
        } finally { jdbc.execute("ALTER TABLE conversations DROP CONSTRAINT ck_chat_preview"); }
        BorrowConcurrencyIntegrationTest.race(List.of(
                () -> message(id, borrower, "并发已读", key()),
                () -> { send("/api/conversations/" + id + "/read", null, owner).andExpect(status().isOk()); return 0L; }));
        assertThat(count(id, "messages", "conversation_id")).isEqualTo(1); assertThat(unread(id, true)).isIn(0, 1);
    }
}
