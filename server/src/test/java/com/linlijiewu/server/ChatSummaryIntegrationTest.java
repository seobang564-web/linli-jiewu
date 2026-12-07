package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.Map;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

/** v0.5 会话摘要：item.status、latestBorrow 与 GET /conversations/unread。 */
class ChatSummaryIntegrationTest extends BorrowTestSupport {
    private JsonNode open(long item, Account borrower) throws Exception {
        return data(send("/api/conversations", Map.of("itemId", item), borrower));
    }
    private void message(long id, Account sender) throws Exception {
        send("/api/conversations/" + id + "/messages", Map.of("content", "【测试】摘要", "clientMsgId", key()), sender)
                .andExpect(status().isOk());
    }
    private JsonNode first(Account actor) throws Exception {
        return data(read("/api/conversations", actor)).path("list").get(0);
    }
    private long unread(Account actor) throws Exception {
        return data(read("/api/conversations/unread", actor)).path("unread").asLong();
    }

    @Test
    void conversationCarriesItemStatusAndLatestBorrowOfThisPairOnly() throws Exception {
        Account owner = account(), borrower = account(), stranger = account(); long item = item(owner);
        JsonNode opened = open(item, borrower);
        assertThat(opened.path("item").path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(opened.path("latestBorrow").isNull()).isTrue();

        long order = borrow(item, borrower);
        assertThat(first(owner).path("latestBorrow").path("id").asLong()).isEqualTo(order);
        assertThat(first(borrower).path("latestBorrow").path("status").asText()).isEqualTo("PENDING");

        advance(order, "ACCEPTED", owner, borrower);
        assertThat(first(borrower).path("latestBorrow").path("status").asText()).isEqualTo("ACCEPTED");
        action(order, "handover", owner).andExpect(status().isOk());
        action(order, "return", borrower).andExpect(status().isOk());
        action(order, "confirm-return", owner).andExpect(status().isOk());
        assertThat(first(owner).path("latestBorrow").path("status").asText()).isEqualTo("COMPLETED");
        long again = borrow(item, borrower);
        JsonNode reopened = open(item, borrower);
        assertThat(reopened.path("latestBorrow").path("id").asLong()).isEqualTo(again);
        assertThat(reopened.path("latestBorrow").path("status").asText()).isEqualTo("PENDING");

        action(again, "cancel", borrower).andExpect(status().isOk());
        long strangers = borrow(item, stranger);
        assertThat(strangers).isNotEqualTo(again);
        assertThat(open(item, borrower).path("latestBorrow").path("id").asLong()).isEqualTo(again);
        assertThat(open(item, stranger).path("latestBorrow").path("id").asLong()).isEqualTo(strangers);

        action(strangers, "cancel", stranger).andExpect(status().isOk());
        send("/api/items/" + item + "/offline", Map.of(), owner).andExpect(status().isOk());
        assertThat(open(item, borrower).path("item").path("status").asText()).isEqualTo("OFFLINE");
    }

    @Test
    void unreadTotalSumsOnlyTheCallersSideAcrossConversations() throws Exception {
        Account owner = account(), borrower = account(), stranger = account();
        long a = open(item(owner), borrower).path("id").asLong(), b = open(item(owner), borrower).path("id").asLong();
        read("/api/conversations/unread", null).andExpect(status().isUnauthorized());
        assertThat(unread(owner)).isZero();
        message(a, borrower); message(a, borrower); message(b, borrower);
        assertThat(unread(owner)).isEqualTo(3);
        assertThat(unread(borrower)).isZero();
        assertThat(unread(stranger)).isZero();
        send("/api/conversations/" + a + "/read", null, owner).andExpect(status().isOk());
        assertThat(unread(owner)).isEqualTo(1);
        message(b, owner);
        assertThat(unread(borrower)).isEqualTo(1);
        assertThat(unread(owner)).isEqualTo(1);
    }
}
