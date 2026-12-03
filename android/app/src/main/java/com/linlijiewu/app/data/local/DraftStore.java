package com.linlijiewu.app.data.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import com.linlijiewu.app.data.model.Category;

/** 发布草稿：按账户一条，退出登录不丢，发布成功或用户清空后删除。 */
public final class DraftStore {
    /** 草稿内容，字段与发布页表单一一对应。 */
    public static final class Draft {
        public String title = "";
        public String description = "";
        public String category = Category.CAMPING.name();
        public String pickupLabel;
        public Double pickupLat;
        public Double pickupLng;
        public String imageId;
        public long updatedAt;
    }

    private final LocalDatabase database;

    public DraftStore(Context context) {
        this.database = LocalDatabase.of(context);
    }

    public Draft load(long userId) {
        try (Cursor cursor = database.getReadableDatabase().query("drafts", null,
                "user_id = ?", new String[]{Long.toString(userId)}, null, null, null)) {
            if (!cursor.moveToFirst()) {
                return null;
            }
            Draft draft = new Draft();
            draft.title = cursor.getString(cursor.getColumnIndexOrThrow("title"));
            draft.description = cursor.getString(cursor.getColumnIndexOrThrow("description"));
            draft.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
            draft.pickupLabel = cursor.isNull(cursor.getColumnIndexOrThrow("pickup_label"))
                    ? null : cursor.getString(cursor.getColumnIndexOrThrow("pickup_label"));
            draft.pickupLat = cursor.isNull(cursor.getColumnIndexOrThrow("pickup_lat"))
                    ? null : cursor.getDouble(cursor.getColumnIndexOrThrow("pickup_lat"));
            draft.pickupLng = cursor.isNull(cursor.getColumnIndexOrThrow("pickup_lng"))
                    ? null : cursor.getDouble(cursor.getColumnIndexOrThrow("pickup_lng"));
            draft.imageId = cursor.isNull(cursor.getColumnIndexOrThrow("image_id"))
                    ? null : cursor.getString(cursor.getColumnIndexOrThrow("image_id"));
            draft.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
            return draft;
        }
    }

    public void save(long userId, Draft draft) {
        ContentValues values = new ContentValues();
        values.put("user_id", userId);
        values.put("title", draft.title == null ? "" : draft.title);
        values.put("description", draft.description == null ? "" : draft.description);
        values.put("category", draft.category == null ? Category.CAMPING.name() : draft.category);
        values.put("pickup_label", draft.pickupLabel);
        values.put("pickup_lat", draft.pickupLat);
        values.put("pickup_lng", draft.pickupLng);
        values.put("image_id", draft.imageId);
        values.put("updated_at", draft.updatedAt <= 0 ? System.currentTimeMillis() : draft.updatedAt);
        database.getWritableDatabase().insertWithOnConflict("drafts", null, values,
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void clear(long userId) {
        database.getWritableDatabase().delete("drafts", "user_id = ?", new String[]{Long.toString(userId)});
    }
}
