package com.linlijiewu.app.ui.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.linlijiewu.app.data.remote.ItemData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** 邻居主页：翻页去重，以及回到页面时“有没有变”的判断。 */
public class UserItemsTest {
    private static ItemData item(long id, String title, String status) {
        ItemData item = new ItemData();
        item.id = id;
        item.title = title;
        item.status = status;
        item.pickupLabel = "东门";
        item.category = "TOOL";
        return item;
    }

    private static List<Long> ids(List<ItemData> items) {
        List<Long> ids = new ArrayList<>();
        for (ItemData item : items) {
            ids.add(item.id);
        }
        return ids;
    }

    @Test
    public void appendKeepsOrderAndDropsItemsAlreadyShown() {
        List<ItemData> first = Arrays.asList(item(9, "a", "AVAILABLE"), item(8, "b", "AVAILABLE"));
        // 翻页间隙对方新发布了一件，第二页从 8 开始
        List<ItemData> second = Arrays.asList(item(8, "b", "AVAILABLE"), item(7, "c", "LENT"), null);
        List<ItemData> merged = UserItems.append(first, second);
        assertEquals(Arrays.asList(9L, 8L, 7L), ids(merged));
        assertEquals("原列表不被改动", 2, first.size());
    }

    @Test
    public void sameOnlyWhenEveryVisibleFieldMatches() {
        List<ItemData> shown = Arrays.asList(item(9, "a", "AVAILABLE"), item(8, "b", "AVAILABLE"));
        assertTrue(UserItems.same(shown, Arrays.asList(item(9, "a", "AVAILABLE"), item(8, "b", "AVAILABLE"))));
        assertFalse("下架后少一件", UserItems.same(shown, Arrays.asList(item(9, "a", "AVAILABLE"))));
        assertFalse("状态变了", UserItems.same(shown, Arrays.asList(item(9, "a", "LENT"), item(8, "b", "AVAILABLE"))));
        assertFalse("改了标题", UserItems.same(shown, Arrays.asList(item(9, "a", "AVAILABLE"), item(8, "新标题", "AVAILABLE"))));
        assertFalse("顺序变了", UserItems.same(shown, Arrays.asList(item(8, "b", "AVAILABLE"), item(9, "a", "AVAILABLE"))));
        ItemData cover = item(8, "b", "AVAILABLE");
        cover.coverUrl = "/files/x.png";
        assertFalse("换了封面", UserItems.same(shown, Arrays.asList(item(9, "a", "AVAILABLE"), cover)));
        assertTrue(UserItems.same(new ArrayList<>(), new ArrayList<>()));
    }
}
