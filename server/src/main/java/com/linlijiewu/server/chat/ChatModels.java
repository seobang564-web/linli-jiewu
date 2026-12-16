package com.linlijiewu.server.chat;

import java.time.OffsetDateTime;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public final class ChatModels {
    private ChatModels() { }
    public record Open(@NotNull @Positive Long itemId) { }
    /** 位置消息：经纬度为 GCJ-02（高德坐标），label 为地点名称。 */
    public record Location(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                           @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng,
                           @NotBlank @Size(max = 100) String label) { }
    /** type 缺省为 TEXT；TEXT 需 content，IMAGE 需 imageId，FILE 需 fileId，LOCATION 需 location。 */
    public record Send(@Size(max = 1000) String content,
                       @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String clientMsgId,
                       @Pattern(regexp = "TEXT|IMAGE|FILE|LOCATION") String type,
                       @Size(max = 64) String imageId, @Size(max = 64) String fileId, @Valid Location location) {
        public Send(String content, String clientMsgId) { this(content, clientMsgId, null, null, null, null); }
    }
    /** 附件：IMAGE 只有 url；FILE 有 url/fileId/name/size/mime；LOCATION 有 lat/lng/label。空字段不输出。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Attachment(String url, String fileId, String name, Long size, String mime,
                             Double lat, Double lng, String label) { }
    public record Item(long id, String title, String coverUrl, String status) { }
    public record BorrowRef(long id, String status) { }
    public record Peer(long id, String nickname, String avatarUrl) { }
    public record Conversation(long id, Item item, Peer peer, String lastMessage, OffsetDateTime lastMessageAt, int unread,
                               BorrowRef latestBorrow) { }
    public record Message(long id, long conversationId, long senderId, String content, String clientMsgId,
                          OffsetDateTime createdAt, String type, Attachment attachment) { }
    public record Page<T>(long total, int page, int size, List<T> list) { }
    public record MessageCreated(Message message, long recipientId) { }
}
