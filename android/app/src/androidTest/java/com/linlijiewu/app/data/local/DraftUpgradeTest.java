package com.linlijiewu.app.data.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** 旧版本升级时草稿、封面和搜索历史不能丢。使用独立目录，不碰应用本身的数据。 */
@RunWith(AndroidJUnit4.class)
public class DraftUpgradeTest {
    private static final long USER = 7;
    private static final String PREFS = "upgrade-test-";

    private File root;
    private Context context;
    private LocalDatabase database;

    @Before
    public void isolate() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        root = new File(target.getCacheDir(), "upgrade-test-" + System.nanoTime());
        assertTrue(new File(root, "files").mkdirs());
        context = new ContextWrapper(target) {
            @Override public File getFilesDir() { return new File(root, "files"); }
            @Override public File getDatabasePath(String name) { return new File(root, name); }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return super.getSharedPreferences(PREFS + name, mode);
            }
        };
    }

    @After
    public void clean() {
        if (database != null) {
            database.close();
        }
        prefs(USER).edit().clear().commit();
        delete(root);
    }

    @Test
    public void versionOneKeepsDraftsCoversAndHistory() throws Exception {
        try (SQLiteDatabase old = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("linli_local.db"), null)) {
            // 2026-12-03 版本的表结构
            old.execSQL("CREATE TABLE drafts (user_id INTEGER PRIMARY KEY, title TEXT NOT NULL DEFAULT '',"
                    + "description TEXT NOT NULL DEFAULT '', category TEXT NOT NULL DEFAULT 'CAMPING', pickup_label TEXT,"
                    + "pickup_lat REAL, pickup_lng REAL, image_id TEXT, updated_at INTEGER NOT NULL DEFAULT 0)");
            old.execSQL("CREATE TABLE search_history (id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL,"
                    + "keyword TEXT NOT NULL, searched_at INTEGER NOT NULL)");
            old.execSQL("CREATE UNIQUE INDEX idx_search_user_keyword ON search_history(user_id, keyword)");
            old.execSQL("INSERT INTO drafts VALUES (7, '帐篷', '双人', 'TOOLS', '东门', 30.5, 114.4, 'img', 1000)");
            old.execSQL("INSERT INTO drafts(user_id, title, updated_at) VALUES (8, '没有封面', 2000)");
            old.execSQL("INSERT INTO drafts(user_id, updated_at) VALUES (9, 3000)");
            old.execSQL("INSERT INTO search_history(user_id, keyword, searched_at) VALUES (7, '梯子', 1)");
            old.setVersion(1);
        }
        cover(7);
        DraftStore store = open();

        DraftStore.Draft draft = only(store.list(7));
        assertEquals("帐篷", draft.title);
        assertEquals("双人", draft.description);
        assertEquals("TOOLS", draft.category);
        assertEquals("东门", draft.pickupLabel);
        assertEquals(30.5, draft.pickupLat, 0);
        assertEquals(114.4, draft.pickupLng, 0);
        assertEquals("img", draft.imageId);
        assertEquals("publish-photo-7-0.jpg", draft.photoFile);
        assertEquals(1000, draft.updatedAt);
        assertNull(only(store.list(8)).photoFile);
        assertTrue("从未填写的空草稿不保留", store.list(9).isEmpty());
        try (Cursor cursor = database.getReadableDatabase().rawQuery("SELECT keyword FROM search_history WHERE user_id = 7", null)) {
            assertTrue(cursor.moveToFirst());
            assertEquals("梯子", cursor.getString(0));
        }

        DraftStore.Draft second = new DraftStore.Draft();
        second.title = "第二份";
        store.save(7, second);
        assertEquals("升级后可以再存一份", 2, store.list(7).size());
    }

    /** 2026-11-20 至 12-03 之间的版本把草稿存在 SharedPreferences，封面是固定文件名。 */
    @Test
    public void preferencesDraftKeepsItsCover() throws Exception {
        prefs(USER).edit().putString("title", "相机").putString("desc", "").putString("category", "DIGITAL")
                .putString("lat", "30.5").putString("lng", "114.4").commit();
        File photo = cover(USER);
        assertTrue(photo.setLastModified(System.currentTimeMillis() - 3L * 24 * 60 * 60 * 1000));
        DraftStore store = open();

        store.cleanOrphanPhotos(USER);
        DraftStore.Draft draft = only(store.list(USER));
        assertEquals("相机", draft.title);
        assertEquals("publish-photo-7-0.jpg", draft.photoFile);
        assertTrue("封面不能被当成无主文件清理", photo.isFile());

        store.delete(USER, draft.id);
        assertFalse("删除草稿时一并删除封面", photo.exists());
        assertTrue("不会重复导入", store.list(USER).isEmpty());
    }

    private DraftStore open() {
        database = new LocalDatabase(context);
        return new DraftStore(context, database);
    }

    private SharedPreferences prefs(long user) {
        return context.getSharedPreferences("publish_draft_" + user, Context.MODE_PRIVATE);
    }

    private File cover(long user) throws Exception {
        File file = new File(context.getFilesDir(), "publish-photo-" + user + "-0.jpg");
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(1);
        }
        return file;
    }

    private static DraftStore.Draft only(List<DraftStore.Draft> drafts) {
        assertEquals(1, drafts.size());
        return drafts.get(0);
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        for (File child : children == null ? new File[0] : children) {
            delete(child);
        }
        file.delete();
    }
}
