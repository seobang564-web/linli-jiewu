package com.linlijiewu.server.borrow;

import java.time.LocalDateTime;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.linlijiewu.server.common.BusinessException;
import com.linlijiewu.server.item.ItemMapper;
import com.linlijiewu.server.item.ItemRow;
import org.springframework.context.ApplicationEventPublisher;

@Service
public class BorrowExpiryTransactions {
    private final BorrowMapper borrows;
    private final ItemMapper items;
    private final ApplicationEventPublisher events;

    public BorrowExpiryTransactions(BorrowMapper borrows, ItemMapper items, ApplicationEventPublisher events) {
        this.borrows = borrows; this.items = items; this.events = events;
    }

    @Transactional
    public boolean expire(long id, LocalDateTime cutoff) {
        BorrowRow reference = borrows.find(id);
        if (reference == null) { return false; }
        ItemRow item = items.lock(reference.itemId);
        BorrowRow row = borrows.lock(id);
        if (row == null || !"PENDING".equals(row.status) || row.expiresAt.isAfter(cutoff)) { return false; }
        if (item == null || !"RESERVED".equals(item.status) || !Objects.equals(item.activeBorrowId, row.id)) {
            throw BusinessException.conflict("超时订单与物品占用不一致");
        }
        row.status = "CANCELLED"; row.cancelType = "EXPIRED";
        row.cancelReason = "待确认申请超过12小时，系统自动取消"; row.updatedAt = cutoff;
        borrows.update(row);
        if (borrows.changeItem(row.itemId, row.id, "AVAILABLE", null) != 1) {
            throw BusinessException.conflict("超时订单的活动指针已变化");
        }
        BorrowLogRow log = new BorrowLogRow();
        log.borrowId = row.id; log.actorId = null; log.fromStatus = "PENDING"; log.toStatus = "CANCELLED";
        log.reason = row.cancelReason; log.createdAt = cutoff;
        borrows.insertLog(log);
        events.publishEvent(new BorrowUpdated(row.id, row.status, row.ownerId, row.borrowerId));
        return true;
    }
}
