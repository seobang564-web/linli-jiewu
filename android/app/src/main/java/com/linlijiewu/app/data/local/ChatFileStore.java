package com.linlijiewu.app.data.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;

/** 聊天文件在本机的位置：自己发出的记原文件，下载过的记保存位置，避免重复下载。 */
public final class ChatFileStore {
    private final LocalDatabase database;

    public ChatFileStore(Context context) {
        this.database = LocalDatabase.of(context);
    }

    public Uri find(long userId, String fileId) {
        if (fileId == null) {
            return null;
        }
        try (Cursor cursor = database.getReadableDatabase().query("chat_files", new String[]{"uri"},
                "user_id = ? AND file_id = ?", new String[]{Long.toString(userId), fileId}, null, null, null)) {
            return cursor.moveToFirst() ? Uri.parse(cursor.getString(0)) : null;
        }
    }

    public void save(long userId, String fileId, Uri uri) {
        if (fileId == null || uri == null) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put("user_id", userId);
        values.put("file_id", fileId);
        values.put("uri", uri.toString());
        values.put("saved_at", System.currentTimeMillis());
        database.getWritableDatabase().insertWithOnConflict("chat_files", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void remove(long userId, String fileId) {
        database.getWritableDatabase().delete("chat_files", "user_id = ? AND file_id = ?",
                new String[]{Long.toString(userId), fileId});
    }
}
