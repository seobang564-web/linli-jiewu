package com.linlijiewu.server.push;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.linlijiewu.server.auth.SessionsRevoked;
import com.linlijiewu.server.borrow.BorrowUpdated;
import com.linlijiewu.server.chat.ChatModels;

@Component
public class PushEvents {
    private final PushHub hub;
    public PushEvents(PushHub hub) { this.hub = hub; }
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void message(ChatModels.MessageCreated event) { hub.publish(event.recipientId(), "MESSAGE", event.message()); }
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void revoked(SessionsRevoked event) { hub.disconnect(event.userId()); }
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void borrow(BorrowUpdated event) {
        var data = new BorrowUpdated.Data(event.borrowId(), event.status());
        hub.publish(event.ownerId(), "BORROW_UPDATED", data);
        hub.publish(event.borrowerId(), "BORROW_UPDATED", data);
    }
}
