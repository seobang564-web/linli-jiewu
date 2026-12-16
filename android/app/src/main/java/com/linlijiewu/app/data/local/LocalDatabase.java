package com.linlijiewu.app.data.local;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.io.File;

/**
 * 客户端本地库：发布草稿、搜索历史、收藏、聊天文件位置，按账户隔离，不参与服务端数据。
 * 这些数据只存在本机，升级时必须逐版本迁移，不能删表重建。
 */
public final class LocalDatabase extends SQLiteOpenHelper {
    private static final String NAME = "linli_local.db";
    private static final int VERSION = 2;
    private static LocalDatabase instance;

    private final File filesDir;

    public static synchronized LocalDatabase of(Context context) {
        if (instance == null) {
            instance = new LocalDatabase(context.getApplicationContext());
        }
        return instance;
    }

    private LocalDatabase(Context context) {
        super(context, NAME, null, VERSION);
        this.filesDir = context.getFilesDir();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        createDrafts(db);
        db.execSQL("CREATE TABLE search_history ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "user_id INTEGER NOT NULL,"
                + "keyword TEXT NOT NULL,"
                + "searched_at INTEGER NOT NULL)");
        db.execSQL("CREATE UNIQUE INDEX idx_search_user_keyword ON search_history(user_id, keyword)");
        createFavoritesAndFiles(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE drafts RENAME TO drafts_v1");
            createDrafts(db);
            db.execSQL("INSERT INTO drafts(user_id, title, description, category, pickup_label, pickup_lat, pickup_lng,"
                    + " image_id, photo_file, updated_at)"
                    + " SELECT user_id, title, description, category, pickup_label, pickup_lat, pickup_lng,"
                    + " image_id, 'publish-photo-' || user_id || '-0.jpg', updated_at FROM drafts_v1");
            db.execSQL("DROP TABLE drafts_v1");
            dropMissingPhotos(db);
            // 旧版离开发布页就会自动写草稿，没填过内容的空行不带进草稿箱
            db.execSQL("DELETE FROM drafts WHERE TRIM(title) = '' AND TRIM(description) = ''"
                    + " AND pickup_label IS NULL AND image_id IS NULL AND photo_file IS NULL");
            createFavoritesAndFiles(db);
        }
    }

    private void dropMissingPhotos(SQLiteDatabase db) {
        try (Cursor cursor = db.query("drafts", new String[]{"id", "photo_file"}, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                if (!new File(filesDir, cursor.getString(1)).isFile()) {
                    db.execSQL("UPDATE drafts SET photo_file = NULL WHERE id = ?", new Object[]{cursor.getLong(0)});
                }
            }
        }
    }

    private static void createDrafts(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE drafts ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "user_id INTEGER NOT NULL,"
                + "title TEXT NOT NULL DEFAULT '',"
                + "description TEXT NOT NULL DEFAULT '',"
                + "category TEXT NOT NULL DEFAULT 'CAMPING',"
                + "pickup_label TEXT,"
                + "pickup_lat REAL,"
                + "pickup_lng REAL,"
                + "image_id TEXT,"
                + "photo_file TEXT,"
                + "updated_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX idx_drafts_user ON drafts(user_id, updated_at)");
    }

    private static void createFavoritesAndFiles(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE favorites ("
                + "user_id INTEGER NOT NULL,"
                + "item_id INTEGER NOT NULL,"
                + "title TEXT NOT NULL DEFAULT '',"
                + "category TEXT,"
                + "cover_url TEXT,"
                + "pickup_label TEXT,"
                + "saved_at INTEGER NOT NULL,"
                + "PRIMARY KEY(user_id, item_id))");
        db.execSQL("CREATE TABLE chat_files ("
                + "user_id INTEGER NOT NULL,"
                + "file_id TEXT NOT NULL,"
                + "uri TEXT NOT NULL,"
                + "saved_at INTEGER NOT NULL,"
                + "PRIMARY KEY(user_id, file_id))");
    }
}
