package com.linlijiewu.server.chat;

import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.linlijiewu.server.common.BusinessException;
import com.linlijiewu.server.item.ItemMapper;
import com.linlijiewu.server.item.ItemRow;

@Service
public class ChatTransactions {
    private final ChatMapper chat;
    private final ItemMapper items;
    private final ApplicationEventPublisher events;
    public ChatTransactions(ChatMapper chat, ItemMapper items, ApplicationEventPublisher events) {
        this.chat = chat; this.items = items; this.events = events;
    }

    @Transactional
    public ChatModels.Conversation open(long itemId, long actor) {
        ItemRow item = items.lock(itemId);
        if (item == null) { throw BusinessException.notFound(); }
        if (item.ownerId == actor) { throw new BusinessException(409, 40903, "不能联系自己的物品"); }
        ConversationRow existing = chat.forItem(itemId, actor);
        if (existing == null && "OFFLINE".equals(item.status)) { throw BusinessException.notFound(); }
        long id = ensureForLockedItem(item, actor);
        return ChatQueries.view(chat.find(id), actor);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long ensureForLockedItem(ItemRow item, long borrower) {
        ConversationRow row = chat.forItem(item.id, borrower);
        if (row == null) {
            row = new ConversationRow(); row.itemId = item.id; row.ownerId = item.ownerId; row.borrowerId = borrower;
            chat.insertConversation(row);
        }
        chat.attach(item.id, borrower, row.id);
        return row.id;
    }

    @Transactional
    public ChatModels.Message send(long id, long actor, ChatService.Draft draft, String key) {
        String content = draft.content();
        ConversationRow conversation = ChatQueries.requireParty(chat.lock(id), actor);
        MessageRow existing = chat.messageByKey(actor, key);
        if (existing != null) {
            if (existing.conversationId != id) { throw BusinessException.conflict("clientMsgId 已用于其他会话"); }
            return ChatQueries.message(existing);
        }
        MessageRow row = new MessageRow(); row.conversationId = id; row.senderId = actor;
        row.content = content; row.clientMsgId = key; row.type = draft.type(); row.attachmentId = draft.attachmentId();
        row.payload = ChatQueries.payload(draft.attachment()); row.createdAt = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0);
        chat.insertMessage(row);
        String preview = content.substring(0, content.offsetByCodePoints(0, Math.min(100, content.codePointCount(0, content.length()))));
        boolean owner = conversation.ownerId == actor;
        chat.sent(id, owner, preview, row.createdAt);
        ChatModels.Message message = ChatQueries.message(row);
        events.publishEvent(new ChatModels.MessageCreated(message, owner ? conversation.borrowerId : conversation.ownerId));
        return message;
    }

    @Transactional
    public void read(long id, long actor) {
        ConversationRow row = ChatQueries.requireParty(chat.lock(id), actor);
        chat.read(id, row.ownerId == actor);
    }
}
