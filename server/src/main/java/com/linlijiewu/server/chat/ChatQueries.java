package com.linlijiewu.server.chat;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.linlijiewu.server.common.BusinessException;

@Service
public class ChatQueries {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ChatMapper chat;
    public ChatQueries(ChatMapper chat) { this.chat = chat; }

    @Transactional(readOnly = true)
    public ChatModels.Page<ChatModels.Conversation> list(long actor, int page, int size) {
        if (page < 1 || size < 1 || size > 50) { throw BusinessException.badRequest("page 从 1 开始，size 为 1–50"); }
        return new ChatModels.Page<>(chat.count(actor), page, size,
                chat.list(actor, size, (long) (page - 1) * size).stream().map(row -> view(row, actor)).toList());
    }

    @Transactional(readOnly = true)
    public long unreadTotal(long actor) { return chat.unreadTotal(actor); }

    @Transactional(readOnly = true)
    public List<ChatModels.Message> messages(long id, long actor, Long beforeId, Long afterId, int limit) {
        requireParty(chat.find(id), actor);
        if ((beforeId != null && afterId != null) || (beforeId != null && beforeId < 1)
                || (afterId != null && afterId < 0) || limit < 1 || limit > 100) {
            throw BusinessException.badRequest("消息游标不可同时提供，beforeId>0、afterId>=0、limit 为 1–100");
        }
        List<MessageRow> rows;
        if (afterId != null) { rows = chat.after(id, afterId, limit); }
        else { rows = new ArrayList<>(chat.history(id, beforeId, limit)); Collections.reverse(rows); }
        return rows.stream().map(ChatQueries::message).toList();
    }

    public ChatModels.Message repeated(long id, long actor, String key) {
        requireParty(chat.find(id), actor);
        MessageRow row = chat.messageByKey(actor, key);
        if (row == null) { throw new IllegalStateException("幂等消息不存在"); }
        if (row.conversationId != id) { throw BusinessException.conflict("clientMsgId 已用于其他会话"); }
        return message(row);
    }

    static ConversationRow requireParty(ConversationRow row, long actor) {
        if (row == null) { throw BusinessException.notFound(); }
        if (row.ownerId != actor && row.borrowerId != actor) { throw BusinessException.forbidden(); }
        return row;
    }

    static ChatModels.Conversation view(ConversationRow row, long actor) {
        boolean owner = row.ownerId == actor;
        return new ChatModels.Conversation(row.id, new ChatModels.Item(row.itemId, row.itemTitle, row.imageUrl, row.itemStatus),
                new ChatModels.Peer(owner ? row.borrowerId : row.ownerId, owner ? row.borrowerNickname : row.ownerNickname,
                        owner ? row.borrowerAvatarUrl : row.ownerAvatarUrl),
                row.lastMessage, offset(row.lastMessageAt), owner ? row.ownerUnread : row.borrowerUnread,
                row.latestBorrowId == null ? null : new ChatModels.BorrowRef(row.latestBorrowId, row.latestBorrowStatus));
    }
    static ChatModels.Message message(MessageRow row) {
        return new ChatModels.Message(row.id, row.conversationId, row.senderId, row.content, row.clientMsgId,
                offset(row.createdAt), row.type == null ? "TEXT" : row.type, attachment(row.payload));
    }
    static ChatModels.Attachment attachment(String payload) {
        if (payload == null || payload.isEmpty()) { return null; }
        try { return JSON.readValue(payload, ChatModels.Attachment.class); }
        catch (JsonProcessingException exception) { return null; }
    }
    static String payload(ChatModels.Attachment attachment) {
        if (attachment == null) { return null; }
        try { return JSON.writeValueAsString(attachment); }
        catch (JsonProcessingException exception) { throw new IllegalStateException("附件序列化失败", exception); }
    }
    static OffsetDateTime offset(LocalDateTime value) { return value == null ? null : value.atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime(); }
}
