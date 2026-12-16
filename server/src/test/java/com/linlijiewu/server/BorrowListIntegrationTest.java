package com.linlijiewu.server;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

class BorrowListIntegrationTest extends BorrowTestSupport {
    @ParameterizedTest @ValueSource(strings = {"COMPLETED", "CANCELLED"})
    void deletingHidesOnlyForTheCaller(String state) throws Exception {
        Account owner = account(), borrower = account();
        long id = borrow(item(owner), borrower);
        advance(id, state, owner, borrower);
        String updated = data(read("/api/borrows/" + id, owner)).path("updatedAt").asText();

        remove(id, borrower).andExpect(status().isOk());
        remove(id, borrower).andExpect(status().isOk());
        total("/api/borrows?role=borrower", borrower, 0);
        total("/api/borrows?role=borrower&keyword=帐篷", borrower, 0);
        total("/api/borrows?role=owner", owner, 1);
        read("/api/borrows/" + id, borrower).andExpect(status().isOk());
        read("/api/borrows/" + id, owner).andExpect(jsonPath("$.data.updatedAt").value(updated));

        remove(id, owner).andExpect(status().isOk());
        total("/api/borrows?role=owner", owner, 0);
    }

    @ParameterizedTest @ValueSource(strings = {"PENDING", "ACCEPTED", "BORROWING", "RETURNING"})
    void activeOrdersCannotBeDeleted(String state) throws Exception {
        Account owner = account(), borrower = account();
        long id = borrow(item(owner), borrower);
        advance(id, state, owner, borrower);
        remove(id, owner).andExpect(status().isConflict());
        remove(id, borrower).andExpect(status().isConflict());
        total("/api/borrows?role=owner", owner, 1);
    }

    @Test void strangersCannotDelete() throws Exception {
        Account owner = account(), borrower = account(), stranger = account();
        long id = borrow(item(owner), borrower);
        advance(id, "CANCELLED", owner, borrower);
        remove(id, stranger).andExpect(status().is4xxClientError());
        remove(id, null).andExpect(status().isUnauthorized());
        total("/api/borrows?role=owner", owner, 1);
    }

    @Test void keywordMatchesTitlePlacePeerAndNumber() throws Exception {
        Account owner = account(), borrower = account();
        long first = borrow(item(owner), borrower);
        long second = borrow(item(owner), borrower);
        advance(second, "CANCELLED", owner, borrower);
        String list = "/api/borrows?role=borrower&keyword=";
        total(list + "帐篷", borrower, 2);
        total(list + " 东门 ", borrower, 2);
        total(list + "借还用户", borrower, 2);
        total(list + first, borrower, 1);
        total(list + "投影仪", borrower, 0);
        total(list + "%", borrower, 0);
        total(list + "帐篷&status=CANCELLED", borrower, 1);
        read(list + "帐篷&page=2&size=1", borrower).andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.list.length()").value(1)).andExpect(jsonPath("$.data.list[0].id").value(first));
        read(list + "长".repeat(51), borrower).andExpect(status().isBadRequest());
    }

    private ResultActions remove(long id, Account actor) throws Exception {
        var request = delete("/api/borrows/" + id);
        if (actor != null) { request.header("Authorization", "Bearer " + actor.token()); }
        return mvc.perform(request);
    }

    private void total(String uri, Account actor, int expected) throws Exception {
        read(uri, actor).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(expected));
    }
}
