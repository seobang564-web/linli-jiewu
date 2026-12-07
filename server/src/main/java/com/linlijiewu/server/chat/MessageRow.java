package com.linlijiewu.server.chat;

import java.time.LocalDateTime;

public class MessageRow {
    public Long id;
    public Long conversationId;
    public Long senderId;
    public String content;
    public String clientMsgId;
    public LocalDateTime createdAt;
    public String type;
    public String attachmentId;
    public String payload;
}
