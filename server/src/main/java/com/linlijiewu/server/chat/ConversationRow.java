package com.linlijiewu.server.chat;

import java.time.LocalDateTime;

public class ConversationRow {
    public Long id;
    public Long itemId;
    public Long ownerId;
    public Long borrowerId;
    public String lastMessage;
    public LocalDateTime lastMessageAt;
    public Integer ownerUnread;
    public Integer borrowerUnread;
    public LocalDateTime createdAt;
    public String itemTitle;
    public String imageUrl;
    public String itemStatus;
    public Long latestBorrowId;
    public String latestBorrowStatus;
    public String ownerNickname;
    public String borrowerNickname;
    public String ownerAvatarUrl;
    public String borrowerAvatarUrl;
}
