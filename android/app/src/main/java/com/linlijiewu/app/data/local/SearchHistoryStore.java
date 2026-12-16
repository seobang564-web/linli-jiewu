package com.linlijiewu.app.data.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import java.util.ArrayList;
import java.util.List;

/** 浏览页搜索历史：同一账户同一关键词只留一条，最多保留 20 条。 */
public final class SearchHistoryStore {
    private static final int MAX_ITEMS = 20;

    private final LocalDatabase database;

    public SearchHistoryStore(Context context) {
        this.database = LocalDatabase.of(context);
    }

    /** 记录一次有效搜索；空白关键词直接忽略。 */
    public void record(long userId, String keyword) {
        if (keyword == null) {
            return;
        }
        String value = keyword.trim();
        if (value.isEmpty()) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put("user_id", userId);
        values.put("keyword", value);
        values.put("searched_at", System.currentTimeMillis());
        var db = database.getWritableDatabase();
        db.insertWithOnConflict("search_history", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);
        db.execSQL("DELETE FROM search_history WHERE user_id = ? AND id NOT IN "
                        + "(SELECT id FROM search_history WHERE user_id = ? ORDER BY searched_at DESC LIMIT ?)",
                new Object[]{userId, userId, MAX_ITEMS});
    }

    /** 按最近搜索倒序返回，最多 limit 条。 */
    public List<String> recent(long userId, int limit) {
        List<String> values = new ArrayList<>();
        try (Cursor cursor = database.getReadableDatabase().query("search_history",
                new String[]{"keyword"}, "user_id = ?", new String[]{Long.toString(userId)},
                null, null, "searched_at DESC", Integer.toString(Math.max(1, limit)))) {
            while (cursor.moveToNext()) {
                values.add(cursor.getString(0));
            }
        }
        return values;
    }

    /** 删除单个关键词。 */
    public void remove(long userId, String keyword) {
        database.getWritableDatabase().delete("search_history", "user_id = ? AND keyword = ?",
                new String[]{Long.toString(userId), keyword});
    }

    public void clear(long userId) {
        database.getWritableDatabase().delete("search_history", "user_id = ?", new String[]{Long.toString(userId)});
    }
}
