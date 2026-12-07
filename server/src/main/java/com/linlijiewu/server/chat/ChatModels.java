package com.linlijiewu.server.chat;

import java.time.OffsetDateTime;
import java.util.List;
import jakarta.validation.constraints.*;

public final class ChatModels {
    private ChatModels() { }
    public record Open(@NotNull @Positive Long itemId) { }
    public record Send(@NotBlank @Size(max = 1000) String content,
                       @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String clientMsgId) { }
    public record Item(long id, String title, String coverUrl, String status) { }
    public record BorrowRef(long id, String status) { }
    public record Peer(long id, String nickname) { }
    public record Conversation(long id, Item item, Peer peer, String lastMessage, OffsetDateTime lastMessageAt, int unread,
                               BorrowRef latestBorrow) { }
    public record Message(long id, long conversationId, long senderId, String content, String clientMsgId, OffsetDateTime createdAt) { }
    public record Page<T>(long total, int page, int size, List<T> list) { }
    public record MessageCreated(Message message, long recipientId) { }
}
