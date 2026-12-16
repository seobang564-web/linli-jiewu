package com.linlijiewu.app.data.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import com.linlijiewu.app.data.remote.ItemData;
import java.util.ArrayList;
import java.util.List;

/** 物品收藏：按账户保存在本机，记下标题和封面，离线或物品下架后列表仍能显示。 */
public final class FavoriteStore {
    private final LocalDatabase database;

    public FavoriteStore(Context context) {
        this.database = LocalDatabase.of(context);
    }

    public boolean contains(long userId, long itemId) {
        try (Cursor cursor = database.getReadableDatabase().query("favorites", new String[]{"item_id"},
                "user_id = ? AND item_id = ?", key(userId, itemId), null, null, null)) {
            return cursor.moveToFirst();
        }
    }

    public void add(long userId, ItemData item) {
        ContentValues values = values(item);
        values.put("user_id", userId);
        values.put("item_id", item.id);
        values.put("saved_at", System.currentTimeMillis());
        database.getWritableDatabase().insertWithOnConflict("favorites", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** 用最新详情更新已收藏物品的标题和封面，不改变收藏时间；未收藏时不写入。 */
    public void refresh(long userId, ItemData item) {
        database.getWritableDatabase().update("favorites", values(item), "user_id = ? AND item_id = ?", key(userId, item.id));
    }

    public void remove(long userId, long itemId) {
        database.getWritableDatabase().delete("favorites", "user_id = ? AND item_id = ?", key(userId, itemId));
    }

    /** 按收藏时间倒序；只有 id、标题、分类、封面、交接点有值。 */
    public List<ItemData> list(long userId) {
        List<ItemData> items = new ArrayList<>();
        try (Cursor cursor = database.getReadableDatabase().query("favorites",
                new String[]{"item_id", "title", "category", "cover_url", "pickup_label"}, "user_id = ?",
                new String[]{Long.toString(userId)}, null, null, "saved_at DESC")) {
            while (cursor.moveToNext()) {
                ItemData item = new ItemData();
                item.id = cursor.getLong(0);
                item.title = cursor.getString(1);
                item.category = cursor.getString(2);
                item.coverUrl = cursor.getString(3);
                item.pickupLabel = cursor.getString(4);
                items.add(item);
            }
        }
        return items;
    }

    private static ContentValues values(ItemData item) {
        ContentValues values = new ContentValues();
        values.put("title", item.title == null ? "" : item.title);
        values.put("category", item.category);
        values.put("cover_url", item.coverUrl);
        values.put("pickup_label", item.pickupLabel);
        return values;
    }

    private static String[] key(long userId, long itemId) {
        return new String[]{Long.toString(userId), Long.toString(itemId)};
    }
}
