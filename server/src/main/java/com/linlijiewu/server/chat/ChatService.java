package com.linlijiewu.server.chat;

import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import com.linlijiewu.server.common.BusinessException;

@Service
public class ChatService {
    private final ChatTransactions transactions;
    private final ChatQueries queries;
    public ChatService(ChatTransactions transactions, ChatQueries queries) { this.transactions = transactions; this.queries = queries; }

    public ChatModels.Message send(long id, long actor, ChatModels.Send request) {
        String content = request.content().strip(), key = request.clientMsgId().toLowerCase(Locale.ROOT);
        if (content.isEmpty()) { throw BusinessException.badRequest("content 不可为空白"); }
        try { return transactions.send(id, actor, content, key); }
        catch (DuplicateKeyException exception) { return queries.repeated(id, actor, key); }
    }
}
