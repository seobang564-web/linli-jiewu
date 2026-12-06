package com.linlijiewu.app.data.remote;

import java.util.List;

/** 即时聊天接口的数据结构，字段以 docs/接口文档.md 第 7 节为准。 */
public final class ChatData {
    private ChatData() {
    }

    /** 会话中的物品摘要，只包含列表需要的字段。 */
    public static final class ItemRef {
        public long id;
        public String title;
        public String coverUrl;
    }

    /** 会话对方：物主看到借用者，借用者看到物主。 */
    public static final class Peer {
        public long id;
        public String nickname;
    }

    public static final class Conversation {
        public long id;
        public ItemRef item;
        public Peer peer;
        public String lastMessage;
        public String lastMessageAt;
        public int unread;
    }

    public static final class Message {
        public long id;
        public long conversationId;
        public long senderId;
        public String content;
        public String clientMsgId;
        public String createdAt;
    }

    public static final class Page {
        public long total;
        public int page;
        public int size;
        public List<Conversation> list;
    }

    public static final class Open {
        public long itemId;

        public Open(long itemId) {
            this.itemId = itemId;
        }
    }

    public static final class Send {
        public String content;
        public String clientMsgId;

        public Send(String content, String clientMsgId) {
            this.content = content;
            this.clientMsgId = clientMsgId;
        }
    }

    public static final class Unread {
        public int unread;
    }
}
