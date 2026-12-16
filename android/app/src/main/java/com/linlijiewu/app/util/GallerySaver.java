package com.linlijiewu.app.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import androidx.annotation.RequiresApi;
import com.bumptech.glide.Glide;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutionException;

/**
 * 把查看中的图片原样存进系统相册的“邻里借物”文件夹。Android 10 起走 MediaStore、无需权限；
 * 更早的版本写公共图片目录，调用前要先取得 WRITE_EXTERNAL_STORAGE。只能在后台线程调用。
 */
public final class GallerySaver {
    private static final String FOLDER = Environment.DIRECTORY_PICTURES + "/邻里借物";

    private GallerySaver() {
    }

    public static void save(Context context, Uri source) throws IOException {
        Context app = context.getApplicationContext();
        String mime = mime(app, source);
        String name = "linli_" + System.currentTimeMillis() + extension(mime);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveToMediaStore(app, source, mime, name);
        } else {
            saveToPictures(app, source, mime, name);
        }
    }

    /** 本机图片直接读；网络图片取 Glide 已缓存的原始文件，没有缓存时重新下载。 */
    private static InputStream open(Context app, Uri source) throws IOException {
        if (!"http".equals(source.getScheme()) && !"https".equals(source.getScheme())) {
            InputStream input = app.getContentResolver().openInputStream(source);
            if (input == null) {
                throw new IOException("无法读取图片");
            }
            return input;
        }
        try {
            return new FileInputStream(Glide.with(app).downloadOnly().load(source.toString()).submit().get());
        } catch (ExecutionException exception) {
            throw new IOException("图片下载失败", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("已取消", exception);
        }
    }

    private static String mime(Context app, Uri source) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = open(app, source)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        if (options.outMimeType == null) {
            throw new IOException("不是有效的图片");
        }
        return options.outMimeType;
    }

    static String extension(String mime) {
        switch (mime) {
            case "image/jpeg": return ".jpg";
            case "image/webp": return ".webp";
            case "image/gif": return ".gif";
            case "image/heif":
            case "image/heic": return ".heic";
            default: return ".png";
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static void saveToMediaStore(Context app, Uri source, String mime, String name) throws IOException {
        ContentResolver resolver = app.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (target == null) {
            throw new IOException("无法写入相册");
        }
        boolean done = false;
        try (InputStream input = open(app, source); OutputStream output = resolver.openOutputStream(target)) {
            if (output == null) {
                throw new IOException("无法写入相册");
            }
            copy(input, output);
            done = true;
        } finally {
            if (!done) {
                resolver.delete(target, null, null);
            }
        }
        ContentValues ready = new ContentValues();
        ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
        resolver.update(target, ready, null, null);
    }

    @SuppressWarnings("deprecation") // 只在 Android 9 及以下使用
    private static void saveToPictures(Context app, Uri source, String mime, String name) throws IOException {
        File folder = new File(Environment.getExternalStorageDirectory(), FOLDER);
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("无法写入相册");
        }
        File target = new File(folder, name);
        boolean done = false;
        try (InputStream input = open(app, source); OutputStream output = new FileOutputStream(target)) {
            copy(input, output);
            done = true;
        } finally {
            if (!done) {
                target.delete();
            }
        }
        MediaScannerConnection.scanFile(app, new String[]{target.getPath()}, new String[]{mime}, null);
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
    }
}
