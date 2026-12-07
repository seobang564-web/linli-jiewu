package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 发送队列：一次只有一条在途，按输入顺序发送，失败保留原文可重试。 */
public class ChatOutboxTest {
    @Test
    public void sendsOneAtATimeInOrder() {
        ChatOutbox<String> outbox = new ChatOutbox<String>();
        assertTrue(outbox.add("a", "第一条"));
        assertEquals("a", outbox.next());
        assertFalse("在途时不再立即发送", outbox.add("b", "第二条"));
        assertFalse(outbox.add("c", "第三条"));
        assertNull("上一条未结束不出队", outbox.next());
        outbox.sent("a");
        assertEquals("b", outbox.next());
        outbox.sent("b");
        assertEquals("c", outbox.next());
        assertEquals("第三条", outbox.item("c"));
        outbox.sent("c");
        assertNull(outbox.next());
        assertFalse(outbox.isPending("a"));
    }

    @Test
    public void failedMessageKeepsTextAndCanBeRetriedOnce() {
        ChatOutbox<String> outbox = new ChatOutbox<String>();
        outbox.add("a", "会失败");
        outbox.add("b", "后面一条");
        assertEquals("a", outbox.next());
        outbox.failed("a");
        assertTrue(outbox.isPending("a"));
        assertEquals("失败不阻塞后面的消息", "b", outbox.next());
        assertFalse("在途时重试只排队", outbox.retry("a"));
        assertFalse("重复点击不会重复排队", outbox.retry("a"));
        outbox.sent("b");
        assertEquals("a", outbox.next());
        assertEquals("会失败", outbox.item("a"));
        assertFalse("在途中的消息不能再重试", outbox.retry("a"));
        outbox.sent("a");
        assertFalse("已送达的消息不能重试", outbox.retry("a"));
    }

    @Test
    public void retryWhenIdleStartsImmediately() {
        ChatOutbox<String> outbox = new ChatOutbox<String>();
        outbox.add("a", "x");
        outbox.next();
        outbox.failed("a");
        assertTrue(outbox.retry("a"));
        assertEquals("a", outbox.next());
    }

    @Test
    public void clearDropsEverything() {
        ChatOutbox<String> outbox = new ChatOutbox<String>();
        outbox.add("a", "x");
        outbox.next();
        outbox.add("b", "y");
        outbox.clear();
        assertNull(outbox.next());
        assertFalse(outbox.isPending("b"));
        assertTrue(outbox.add("c", "z"));
    }
}
