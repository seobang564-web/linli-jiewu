package com.linlijiewu.app.ui.profile;

import com.linlijiewu.app.data.remote.ItemData;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 邻居主页物品列表的两个纯计算：翻页时去重、回到页面时判断列表有没有变。 */
final class UserItems {
    private UserItems() { }

    /**
     * 把新一页接到已有列表后面，返回新列表。翻页间隙对方又发布了物品时，后面的页会整体后移，
     * 上一页的最后几件会再出现一次，这里按物品编号去掉。
     */
    static List<ItemData> append(List<ItemData> shown, List<ItemData> more) {
        List<ItemData> merged = new ArrayList<>(shown);
        Set<Long> ids = new HashSet<>();
        for (ItemData item : shown) {
            ids.add(item.id);
        }
        for (ItemData item : more) {
            if (item != null && ids.add(item.id)) {
                merged.add(item);
            }
        }
        return merged;
    }

    /** 两份列表在页面上看起来是否一样：顺序、编号以及每一行显示的标题、交接点、状态、封面、分类。 */
    static boolean same(List<ItemData> a, List<ItemData> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            ItemData x = a.get(i), y = b.get(i);
            if (x.id != y.id || !Objects.equals(x.title, y.title) || !Objects.equals(x.pickupLabel, y.pickupLabel)
                    || !Objects.equals(x.status, y.status) || !Objects.equals(x.coverUrl, y.coverUrl)
                    || !Objects.equals(x.category, y.category)) {
                return false;
            }
        }
        return true;
    }
}
