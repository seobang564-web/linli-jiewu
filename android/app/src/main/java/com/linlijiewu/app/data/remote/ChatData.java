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
        /** v0.5：物品当前状态（ItemStatus），旧服务端为 null。 */
        public String status;
    }

    /** v0.5：会话对应的最近一笔订单，只含 id 与状态（BorrowStatus）。 */
    public static final class BorrowRef {
        public long id;
        public String status;
    }

    /** WebSocket BORROW_UPDATED 推送：订单双方都会收到。 */
    public static final class BorrowUpdate {
        public long borrowId;
        public String status;
    }

    /** 会话对方：物主看到借用者，借用者看到物主。 */
    public static final class Peer {
        public long id;
        public String nickname;
        /** v0.7：未设置头像或旧服务端时为 null。 */
        public String avatarUrl;
    }

    public static final class Conversation {
        public long id;
        public ItemRef item;
        public Peer peer;
        public String lastMessage;
        public String lastMessageAt;
        public int unread;
        /** v0.5：无关联订单或旧服务端时为 null。 */
        public BorrowRef latestBorrow;
    }

    public static final class Message {
        public long id;
        public long conversationId;
        public long senderId;
        public String content;
        public String clientMsgId;
        public String createdAt;
        /** v0.6：TEXT / IMAGE / FILE / LOCATION；旧服务端为 null，按 TEXT 处理。 */
        public String type;
        public Attachment attachment;

        public String kind() {
            return type == null ? TEXT : type;
        }
    }

    public static final String TEXT = "TEXT";
    public static final String IMAGE = "IMAGE";
    public static final String FILE = "FILE";
    public static final String LOCATION = "LOCATION";

    /** v0.6 附件：图片只有 url；文件有 url/fileId/name/size/mime；位置有 lat/lng/label。 */
    public static final class Attachment {
        public String url;
        public String fileId;
        public String name;
        public Long size;
        public String mime;
        public Double lat;
        public Double lng;
        public String label;
    }

    public static final class Location {
        public double lat;
        public double lng;
        public String label;

        public Location(double lat, double lng, String label) {
            this.lat = lat;
            this.lng = lng;
            this.label = label;
        }
    }

    /** POST /chat-files 回包。 */
    public static final class FileUploaded {
        public String fileId;
        public String url;
        public String name;
        public long size;
        public String mime;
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

    /** 发送请求：Gson 不输出 null 字段，文本消息的请求体与 v0.5 完全相同。 */
    public static final class Send {
        public String content;
        public String clientMsgId;
        public String type;
        public String imageId;
        public String fileId;
        public Location location;

        public Send(String content, String clientMsgId) {
            this.content = content;
            this.clientMsgId = clientMsgId;
        }

        public static Send image(String imageId, String clientMsgId) {
            Send send = new Send(null, clientMsgId);
            send.type = IMAGE;
            send.imageId = imageId;
            return send;
        }

        public static Send file(String fileId, String clientMsgId) {
            Send send = new Send(null, clientMsgId);
            send.type = FILE;
            send.fileId = fileId;
            return send;
        }

        public static Send location(double lat, double lng, String label, String clientMsgId) {
            Send send = new Send(null, clientMsgId);
            send.type = LOCATION;
            send.location = new Location(lat, lng, label);
            return send;
        }
    }

    public static final class Unread {
        public int unread;
    }
}
