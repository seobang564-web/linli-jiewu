package com.linlijiewu.app.ui.orders;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.BorrowStatus;
import org.junit.Test;

public class OrderTextsTest {
    @Test
    public void borrowerKeepsTheOriginalWording() {
        assertEquals(R.string.order_hint_pending, OrderTexts.hint(BorrowStatus.PENDING, false));
        assertEquals(R.string.order_hint_borrowing, OrderTexts.hint(BorrowStatus.BORROWING, false));
        assertEquals(R.string.order_hint_returning, OrderTexts.hint(BorrowStatus.RETURNING, false));
        assertEquals(R.string.order_contact, OrderTexts.contact(false));
    }

    @Test
    public void ownerIsNotToldToWaitForTheOwner() {
        // 这三个状态的原文案是“等待物主…”或“请申请归还”，物主自己看到是错的
        assertEquals(R.string.order_hint_pending_owner, OrderTexts.hint(BorrowStatus.PENDING, true));
        assertEquals(R.string.order_hint_borrowing_owner, OrderTexts.hint(BorrowStatus.BORROWING, true));
        assertEquals(R.string.order_hint_returning_owner, OrderTexts.hint(BorrowStatus.RETURNING, true));
        assertEquals(R.string.order_contact_to_borrower, OrderTexts.contact(true));
        assertNotEquals(OrderTexts.contact(false), OrderTexts.contact(true));
    }

    @Test
    public void statesThatReadTheSameForBothSidesAreShared() {
        for (BorrowStatus status : new BorrowStatus[] {BorrowStatus.ACCEPTED, BorrowStatus.COMPLETED, BorrowStatus.CANCELLED}) {
            assertEquals(OrderTexts.hint(status, false), OrderTexts.hint(status, true));
        }
    }
}
