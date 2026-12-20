package com.linlijiewu.app.ui.orders;

import androidx.annotation.StringRes;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.BorrowStatus;

/**
 * 订单页里随“我是物主还是借用者”变化的文案。
 * 同一份订单两边都会打开，提示要说的是当前这个人下一步该做什么。纯映射，便于单元测试。
 */
final class OrderTexts {
    private OrderTexts() {
    }

    /** 状态标题下面那行提示。 */
    @StringRes
    static int hint(BorrowStatus status, boolean owner) {
        switch (status) {
            case PENDING: return owner ? R.string.order_hint_pending_owner : R.string.order_hint_pending;
            case ACCEPTED: return R.string.order_hint_accepted;
            case BORROWING: return owner ? R.string.order_hint_borrowing_owner : R.string.order_hint_borrowing;
            case RETURNING: return owner ? R.string.order_hint_returning_owner : R.string.order_hint_returning;
            case COMPLETED: return R.string.order_hint_completed;
            default: return R.string.order_hint_cancelled;
        }
    }

    /** “联系对方”按钮的文字，也用作列表里聊天图标的无障碍描述。 */
    @StringRes
    static int contact(boolean owner) {
        return owner ? R.string.order_contact_to_borrower : R.string.order_contact;
    }
}
