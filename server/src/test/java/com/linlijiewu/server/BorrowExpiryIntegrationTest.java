package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.linlijiewu.server.borrow.BorrowExpiryJob;
import com.linlijiewu.server.borrow.BorrowExpiryTransactions;
import com.linlijiewu.server.borrow.BorrowMapper;

class BorrowExpiryIntegrationTest extends BorrowTestSupport {
    @Autowired BorrowExpiryTransactions expiry;
    @Autowired BorrowMapper borrows;

    private LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0); }
    private void due(long id, LocalDateTime time) { jdbc.update("UPDATE borrows SET expires_at=? WHERE id=?", time, id); }

    @Test
    void exactDeadlineExpiresOnceAndWritesASystemLog() throws Exception {
        Account owner = account(), borrower = account();
        long item = item(owner), id = borrow(item, borrower);
        LocalDateTime cutoff = now(); due(id, cutoff);
        assertThat(expiry.expire(id, cutoff)).isTrue();
        assertThat(expiry.expire(id, cutoff.plusMinutes(1))).isFalse();
        var order = data(read("/api/borrows/" + id, borrower));
        assertThat(order.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(order.path("cancelType").asText()).isEqualTo("EXPIRED");
        assertThat(itemStatus(item)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT active_borrow_id FROM items WHERE id=?", Long.class, item)).isNull();
        var logs = data(read("/api/borrows/" + id + "/logs", owner));
        assertThat(logs.size()).isEqualTo(2);
        assertThat(logs.get(1).path("actor").isNull()).isTrue();
        assertThat(logs.get(1).path("toStatus").asText()).isEqualTo("CANCELLED");
        assertThat(data(send("/api/borrows", application(item, key()), borrower)).path("status").asText()).isEqualTo("PENDING");
        assertThat(expiry.expire(id, cutoff.plusHours(1))).isFalse();
        assertThat(itemStatus(item)).isEqualTo("RESERVED");
    }

    @Test
    void futureAcceptedAndOverdueBorrowingOrdersAreNotExpired() throws Exception {
        Account owner = account(), borrower = account();
        long future = borrow(item(owner), borrower);
        assertThat(expiry.expire(future, now())).isFalse();
        for (String state : List.of("ACCEPTED", "BORROWING", "RETURNING", "COMPLETED", "CANCELLED")) {
            long id = borrow(item(owner), borrower);
            advance(id, state, owner, borrower);
            due(id, now().minusDays(1));
            jdbc.update("UPDATE borrows SET due_at=? WHERE id=?", now().minusDays(1), id);
            assertThat(expiry.expire(id, now())).isFalse();
            assertThat(jdbc.queryForObject("SELECT status FROM borrows WHERE id=?", String.class, id)).isEqualTo(state);
        }
    }

    @Test
    void stalePointerDoesNotReleaseAnotherReservation() throws Exception {
        Account owner = account(), borrower = account();
        long item = item(owner), id = borrow(item, borrower);
        due(id, now().minusMinutes(1));
        jdbc.update("UPDATE items SET active_borrow_id=? WHERE id=?", id + 1000000, item);
        assertThatThrownBy(() -> expiry.expire(id, now())).isInstanceOf(RuntimeException.class);
        assertThat(itemStatus(item)).isEqualTo("RESERVED");
        assertThat(count(id, "borrow_logs", "borrow_id")).isEqualTo(1);
        jdbc.update("UPDATE items SET active_borrow_id=? WHERE id=?", id, item);
    }

    @Test
    void logFailureRollsBackAndPagedSweepStillProcessesLaterOrders() throws Exception {
        Account owner = account(), borrower = account();
        long item = item(owner), bad = borrow(item, borrower), good = borrow(item(owner), borrower);
        due(bad, now().minusMinutes(1)); due(good, now().minusMinutes(1));
        jdbc.execute("ALTER TABLE borrow_logs ADD CONSTRAINT ck_expiry_log CHECK(borrow_id <> " + bad + " OR actor_id IS NOT NULL)");
        try {
            new BorrowExpiryJob(borrows, expiry, 1).sweep();
            assertThat(jdbc.queryForObject("SELECT status FROM borrows WHERE id=?", String.class, bad)).isEqualTo("PENDING");
            assertThat(itemStatus(item)).isEqualTo("RESERVED");
            assertThat(jdbc.queryForObject("SELECT active_borrow_id FROM items WHERE id=?", Long.class, item)).isEqualTo(bad);
            assertThat(count(bad, "borrow_logs", "borrow_id")).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT status FROM borrows WHERE id=?", String.class, good)).isEqualTo("CANCELLED");
        } finally { jdbc.execute("ALTER TABLE borrow_logs DROP CONSTRAINT ck_expiry_log"); }
    }

    @Test
    void competingScansAndAcceptanceProduceOneExpiry() throws Exception {
        Account owner = account(), borrower = account();
        long item = item(owner), id = borrow(item, borrower);
        LocalDateTime cutoff = now(); due(id, cutoff.minusSeconds(1));
        var results = BorrowConcurrencyIntegrationTest.race(List.of(
                () -> expiry.expire(id, cutoff), () -> expiry.expire(id, cutoff)));
        assertThat(results).containsExactlyInAnyOrder(true, false);
        action(id, "accept", owner).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());
        assertThat(count(id, "borrow_logs", "borrow_id")).isEqualTo(2);
        assertThat(itemStatus(item)).isEqualTo("AVAILABLE");
    }
}
