package com.linlijiewu.app.ui.orders;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.linlijiewu.app.data.remote.BorrowData;
import com.linlijiewu.app.data.remote.ItemData;
import org.junit.Test;

public class OrderSearchTest {
    private static BorrowData order() {
        BorrowData order = new BorrowData();
        order.id = 105;
        order.item = new ItemData();
        order.item.title = "双人帐篷 Pro";
        order.item.pickupLabel = "东门快递站";
        order.owner = new BorrowData.Person();
        order.owner.nickname = "舒煜";
        order.borrower = new BorrowData.Person();
        order.borrower.nickname = "骐泽";
        return order;
    }

    @Test
    public void matchesTitlePlaceAndPeerOfTheCurrentRole() {
        assertTrue(OrderSearch.matches(order(), false, ""));
        assertTrue(OrderSearch.matches(order(), false, " 帐篷 pro "));
        assertTrue(OrderSearch.matches(order(), false, "东门"));
        assertTrue(OrderSearch.matches(order(), false, "舒煜"));
        assertFalse(OrderSearch.matches(order(), false, "骐泽"));
        assertTrue(OrderSearch.matches(order(), true, "骐泽"));
        assertFalse(OrderSearch.matches(order(), true, "投影仪"));
    }

    @Test
    public void orderNumberMustBeComplete() {
        assertTrue(OrderSearch.matches(order(), false, "105"));
        assertTrue(OrderSearch.matches(order(), false, "#105"));
        assertFalse(OrderSearch.matches(order(), false, "10"));
        assertFalse(OrderSearch.matches(order(), false, "#"));
    }
}
