package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 角标文案只做纯函数校验，避免为了一次显示去 mock 网络层。 */
public class UnreadCounterTest {
    @Test
    public void emptyWhenNothingUnread() {
        assertEquals("", UnreadCounter.text(0));
        assertEquals("", UnreadCounter.text(-1));
    }

    @Test
    public void countsBelowHundredAsIs() {
        assertEquals("1", UnreadCounter.text(1));
        assertEquals("99", UnreadCounter.text(99));
    }

    @Test
    public void capsAt99Plus() {
        assertEquals("99+", UnreadCounter.text(100));
        assertEquals("99+", UnreadCounter.text(1234));
    }
}
