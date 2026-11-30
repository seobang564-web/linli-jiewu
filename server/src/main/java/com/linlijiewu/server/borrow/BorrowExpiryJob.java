package com.linlijiewu.server.borrow;

import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class BorrowExpiryJob {
    private static final Logger LOG = LoggerFactory.getLogger(BorrowExpiryJob.class);
    private final BorrowMapper borrows;
    private final BorrowExpiryTransactions transactions;
    private final int batchSize;

    public BorrowExpiryJob(BorrowMapper borrows, BorrowExpiryTransactions transactions,
                           @Value("${linli.borrow.expiry-batch-size:100}") int batchSize) {
        if (batchSize < 1 || batchSize > 1000) { throw new IllegalArgumentException("超时扫描批量须为 1–1000"); }
        this.borrows = borrows; this.transactions = transactions; this.batchSize = batchSize;
    }

    @Scheduled(cron = "${linli.borrow.expiry-cron:0 * * * * *}")
    public void sweep() {
        LocalDateTime cutoff = BorrowQueries.now();
        long afterId = 0;
        List<Long> ids;
        do {
            ids = borrows.expired(cutoff, afterId, batchSize);
            for (long id : ids) {
                afterId = id;
                try { transactions.expire(id, cutoff); }
                catch (RuntimeException exception) {
                    LOG.warn("超时取消失败，订单 {}，类型 {}；继续其他订单", id, exception.getClass().getSimpleName());
                }
            }
        } while (ids.size() == batchSize);
    }
}
