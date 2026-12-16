package com.linlijiewu.app.ui.orders;

import com.linlijiewu.app.data.remote.BorrowData;
import java.util.Locale;

/**
 * 订单关键词匹配，规则与服务端 GET /borrows?keyword= 一致：物品标题、交接点、对方昵称包含即可，订单号须完整。
 * 服务端已经筛过一遍；这里再筛一次是为了兼容忽略 keyword 的旧服务端。纯 Java，便于单元测试。
 */
final class OrderSearch {
    private OrderSearch() {
    }

    static boolean matches(BorrowData order, boolean ownerView, String keyword) {
        String word = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (word.isEmpty()) {
            return true;
        }
        BorrowData.Person peer = ownerView ? order.borrower : order.owner;
        return order.item != null && (contains(order.item.title, word) || contains(order.item.pickupLabel, word))
                || peer != null && contains(peer.nickname, word)
                || Long.toString(order.id).equals(word.startsWith("#") ? word.substring(1) : word);
    }

    private static boolean contains(String value, String word) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(word);
    }
}
