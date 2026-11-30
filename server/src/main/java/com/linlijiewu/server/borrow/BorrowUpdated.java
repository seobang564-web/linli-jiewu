package com.linlijiewu.server.borrow;

public record BorrowUpdated(long borrowId, String status, long ownerId, long borrowerId) {
    public record Data(long borrowId, String status) { }
}
