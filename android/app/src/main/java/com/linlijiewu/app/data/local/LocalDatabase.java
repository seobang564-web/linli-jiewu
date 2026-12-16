package com.linlijiewu.app.data.local;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * 客户端本地库：发布草稿与搜索历史，按账户隔离，不参与服务端数据。
 * 只有本地个人数据，因此升级时直接重建表，不做迁移。
 */
public final class LocalDatabase extends SQLiteOpenHelper {
    private static final String NAME = "linli_local.db";
    private static final int VERSION = 1;
    private static LocalDatabase instance;

    public static synchronized LocalDatabase of(Context context) {
        if (instance == null) {
            instance = new LocalDatabase(context.getApplicationContext());
        }
        return instance;
    }

    private LocalDatabase(Context context) {
        super(context, NAME, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE drafts ("
                + "user_id INTEGER PRIMARY KEY,"
                + "title TEXT NOT NULL DEFAULT '',"
                + "description TEXT NOT NULL DEFAULT '',"
                + "category TEXT NOT NULL DEFAULT 'CAMPING',"
                + "pickup_label TEXT,"
                + "pickup_lat REAL,"
                + "pickup_lng REAL,"
                + "image_id TEXT,"
                + "updated_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE search_history ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "user_id INTEGER NOT NULL,"
                + "keyword TEXT NOT NULL,"
                + "searched_at INTEGER NOT NULL)");
        db.execSQL("CREATE UNIQUE INDEX idx_search_user_keyword ON search_history(user_id, keyword)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS drafts");
        db.execSQL("DROP TABLE IF EXISTS search_history");
        onCreate(db);
    }
}
