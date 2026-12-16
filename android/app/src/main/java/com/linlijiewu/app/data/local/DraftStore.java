package com.linlijiewu.app.data.local;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import com.linlijiewu.app.data.model.Category;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 发布草稿：每个账户可存多份，互不覆盖；只在用户点“存草稿”时写入，发布成功或用户删除后移除。 */
public final class DraftStore {
    private static final String PHOTO_PREFIX = "draft-photo-";
    private static final String LEGACY_PHOTO_PREFIX = "publish-photo-";
    private static final long ORPHAN_AGE_MS = 24L * 60 * 60 * 1000;

    /** 草稿内容，字段与发布页表单一一对应。id 为 0 表示尚未保存过。 */
    public static final class Draft {
        public long id;
        public String title = "";
        public String description = "";
        public String category = Category.CAMPING.name();
        public String pickupLabel;
        public Double pickupLat;
        public Double pickupLng;
        public String imageId;
        /** 应用私有目录下的封面文件名，每份草稿各用各的文件。 */
        public String photoFile;
        public long updatedAt;
    }

    private final Context context;
    private final LocalDatabase database;

    public DraftStore(Context context) {
        this(context.getApplicationContext(), LocalDatabase.of(context));
    }

    /** 供测试使用独立的库和目录。 */
    DraftStore(Context context, LocalDatabase database) {
        this.context = context;
        this.database = database;
    }

    /** 按最近保存时间倒序。 */
    public List<Draft> list(long userId) {
        importLegacy(userId);
        List<Draft> drafts = new ArrayList<>();
        try (Cursor cursor = database.getReadableDatabase().query("drafts", null,
                "user_id = ?", new String[]{Long.toString(userId)}, null, null, "updated_at DESC, id DESC")) {
            while (cursor.moveToNext()) {
                drafts.add(read(cursor));
            }
        }
        return drafts;
    }

    public Draft get(long userId, long id) {
        try (Cursor cursor = database.getReadableDatabase().query("drafts", null,
                "user_id = ? AND id = ?", key(userId, id), null, null, null)) {
            return cursor.moveToFirst() ? read(cursor) : null;
        }
    }

    /** 新草稿插入、已有草稿原地更新；返回草稿 id。替换封面时删除旧文件。 */
    public long save(long userId, Draft draft) {
        ContentValues values = new ContentValues();
        values.put("user_id", userId);
        values.put("title", draft.title == null ? "" : draft.title);
        values.put("description", draft.description == null ? "" : draft.description);
        values.put("category", draft.category == null ? Category.CAMPING.name() : draft.category);
        values.put("pickup_label", draft.pickupLabel);
        values.put("pickup_lat", draft.pickupLat);
        values.put("pickup_lng", draft.pickupLng);
        values.put("image_id", draft.imageId);
        values.put("photo_file", draft.photoFile);
        values.put("updated_at", draft.updatedAt <= 0 ? System.currentTimeMillis() : draft.updatedAt);
        SQLiteDatabase db = database.getWritableDatabase();
        Draft old = draft.id == 0 ? null : get(userId, draft.id);
        if (old != null) {
            db.update("drafts", values, "user_id = ? AND id = ?", key(userId, draft.id));
            if (old.photoFile != null && !old.photoFile.equals(draft.photoFile)) {
                deletePhoto(old.photoFile);
            }
        } else {
            draft.id = db.insertOrThrow("drafts", null, values);
        }
        return draft.id;
    }

    public void delete(long userId, long id) {
        Draft draft = get(userId, id);
        if (draft == null) {
            return;
        }
        database.getWritableDatabase().delete("drafts", "user_id = ? AND id = ?", key(userId, id));
        deletePhoto(draft.photoFile);
    }

    public File photo(String name) {
        return new File(context.getFilesDir(), name);
    }

    public static String newPhotoName(long userId) {
        return PHOTO_PREFIX + userId + "-" + UUID.randomUUID() + ".jpg";
    }

    public void deletePhoto(String name) {
        if (name != null) {
            photo(name).delete();
        }
    }

    /** 清理本账户没有草稿引用的封面（发布页被系统杀掉时可能遗留）；一天内的不动，可能正在别的页面使用。 */
    public void cleanOrphanPhotos(long userId) {
        Set<String> used = new HashSet<>();
        for (Draft draft : list(userId)) {
            used.add(draft.photoFile);
        }
        long before = System.currentTimeMillis() - ORPHAN_AGE_MS;
        File[] files = context.getFilesDir().listFiles((dir, name) -> name.startsWith(PHOTO_PREFIX + userId + "-")
                || name.startsWith(LEGACY_PHOTO_PREFIX + userId + "-"));
        for (File file : files == null ? new File[0] : files) {
            if (!used.contains(file.getName()) && file.lastModified() < before) {
                file.delete();
            }
        }
    }

    /** 最早的版本把草稿存在 SharedPreferences，第一次读取时搬进草稿箱。 */
    private void importLegacy(long userId) {
        SharedPreferences legacy = context.getSharedPreferences("publish_draft_" + userId, Context.MODE_PRIVATE);
        if (!legacy.contains("title")) {
            return;
        }
        Draft draft = new Draft();
        draft.title = legacy.getString("title", "");
        draft.description = legacy.getString("desc", "");
        draft.category = legacy.getString("category", Category.CAMPING.name());
        draft.pickupLabel = legacy.getString("pickup", null);
        draft.imageId = legacy.getString("image_id", null);
        String cover = LEGACY_PHOTO_PREFIX + userId + "-0.jpg";
        draft.photoFile = photo(cover).isFile() ? cover : null;
        try {
            if (legacy.contains("lat") && legacy.contains("lng")) {
                draft.pickupLat = Double.valueOf(legacy.getString("lat", ""));
                draft.pickupLng = Double.valueOf(legacy.getString("lng", ""));
            }
        } catch (NumberFormatException ignored) {
            draft.pickupLat = null;
            draft.pickupLng = null;
        }
        if (!draft.title.trim().isEmpty() || !draft.description.trim().isEmpty()
                || draft.pickupLabel != null || draft.imageId != null || draft.photoFile != null) {
            save(userId, draft);
        }
        legacy.edit().clear().apply();
    }

    private static Draft read(Cursor cursor) {
        Draft draft = new Draft();
        draft.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
        draft.title = cursor.getString(cursor.getColumnIndexOrThrow("title"));
        draft.description = cursor.getString(cursor.getColumnIndexOrThrow("description"));
        draft.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
        draft.pickupLabel = cursor.getString(cursor.getColumnIndexOrThrow("pickup_label"));
        draft.pickupLat = number(cursor, "pickup_lat");
        draft.pickupLng = number(cursor, "pickup_lng");
        draft.imageId = cursor.getString(cursor.getColumnIndexOrThrow("image_id"));
        draft.photoFile = cursor.getString(cursor.getColumnIndexOrThrow("photo_file"));
        draft.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        return draft;
    }

    private static Double number(Cursor cursor, String column) {
        int index = cursor.getColumnIndexOrThrow(column);
        return cursor.isNull(index) ? null : cursor.getDouble(index);
    }

    private static String[] key(long userId, long id) {
        return new String[]{Long.toString(userId), Long.toString(id)};
    }
}
