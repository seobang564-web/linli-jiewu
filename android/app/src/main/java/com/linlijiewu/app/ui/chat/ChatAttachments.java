package com.linlijiewu.app.ui.chat;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.FileProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.ChatFileStore;
import com.linlijiewu.app.ui.common.Session;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import okio.Okio;

/** 聊天附件的工具：文件信息、流式上传、应用内带登录凭据的下载、用其他应用打开。 */
final class ChatAttachments {
    static final long MAX_FILE_BYTES = 10L * 1024 * 1024;

    private ChatAttachments() {
    }

    /** 选中文件的展示信息；size 未知时为 -1。 */
    static final class FileInfo {
        final String name;
        final long size;
        final String mime;

        FileInfo(String name, long size, String mime) {
            this.name = name;
            this.size = size;
            this.mime = mime;
        }
    }

    /** 文件大小文案：B / KB / MB，保留一位小数。 */
    static String sizeText(long bytes) {
        if (bytes < 0) {
            return "";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }

    /** 下载保存用的文件名：去掉路径与非法字符，空名时退回“文件”。 */
    static String safeFileName(@Nullable String name) {
        String value = name == null ? "" : name;
        value = value.substring(Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\')) + 1);
        value = value.replaceAll("[\\p{Cntrl}:*?\"<>|]", "_").trim();
        return value.isEmpty() || value.equals(".") || value.equals("..") ? "文件" : value;
    }

    static FileInfo query(ContentResolver resolver, Uri uri) {
        String name = null;
        long size = -1;
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    name = cursor.getString(nameIndex);
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex);
                }
            }
        } catch (RuntimeException ignored) {
            // 个别文件提供方不支持查询，按未知处理
        }
        String mime = resolver.getType(uri);
        return new FileInfo(safeFileName(name == null ? uri.getLastPathSegment() : name), size,
                mime == null ? "application/octet-stream" : mime);
    }

    /** 从 content:// 直接流式上传，不把整个文件读进内存；大小未知时不设 Content-Length。 */
    static RequestBody streaming(ContentResolver resolver, Uri uri, String mime, long size) {
        MediaType type = MediaType.parse(mime);
        return new RequestBody() {
            @Override public MediaType contentType() {
                return type == null ? MediaType.parse("application/octet-stream") : type;
            }

            @Override public long contentLength() {
                return size;
            }

            @Override public void writeTo(@NonNull BufferedSink sink) throws IOException {
                try (InputStream input = resolver.openInputStream(uri)) {
                    if (input == null) {
                        throw new IOException("无法读取文件");
                    }
                    sink.writeAll(Okio.source(input));
                }
            }
        };
    }

    /** 下载失败；httpCode 为服务端状态码，本地错误（超限、写文件失败）为 0。 */
    static final class DownloadException extends IOException {
        final int httpCode;

        DownloadException(int httpCode, String message) {
            super(message);
            this.httpCode = httpCode;
        }
    }

    /** 下载写入的目标：拿到成功响应后才创建文件，失败时 abort 删掉写了一半的文件。 */
    interface Target {
        OutputStream open() throws IOException;

        void abort();
    }

    private static final ExecutorService DOWNLOADS = Executors.newSingleThreadExecutor();
    private static OkHttpClient downloadClient;

    private static synchronized OkHttpClient downloadClient() {
        if (downloadClient == null) {
            // 不设整体超时：10 MB 在慢网络上可能超过普通接口的 20 秒，只限制连接与两次读之间的间隔
            downloadClient = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .build();
        }
        return downloadClient;
    }

    /**
     * 带 Bearer 凭据请求文件并写入 target，返回写入的字节数。非 2xx 抛 {@link DownloadException}（不会创建文件），
     * 超过 {@link #MAX_FILE_BYTES} 时中止并删除已写部分。纯 Java，便于用 MockWebServer 测试。
     */
    static long fetch(OkHttpClient client, String url, String token, Target target) throws IOException {
        Request request = new Request.Builder().url(url).header("Authorization", "Bearer " + token).build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) {
                throw new DownloadException(response.code(), "HTTP " + response.code());
            }
            if (body.contentLength() > MAX_FILE_BYTES) {
                throw new DownloadException(0, "too large");
            }
            OutputStream out = target.open();
            boolean done = false;
            try (InputStream in = body.byteStream(); OutputStream sink = out) {
                long total = copyLimited(in, sink, MAX_FILE_BYTES);
                done = true;
                return total;
            } finally {
                if (!done) {
                    target.abort();
                }
            }
        }
    }

    /** 复制并计数，超过 max 字节立即抛错，防止服务端返回异常大的内容写满存储。 */
    static long copyLimited(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > max) {
                throw new DownloadException(0, "too large");
            }
            out.write(buffer, 0, read);
        }
        return total;
    }

    /** 同名文件时的备选名：“清单.txt” → “清单 (1).txt”；没有扩展名或以点开头时直接追加。 */
    static String numbered(String name, int n) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0) {
            return name + " (" + n + ")";
        }
        return name.substring(0, dot) + " (" + n + ")" + name.substring(dot);
    }

    /**
     * 点击文件气泡下载。没有用系统 DownloadManager：它只在“已验证可上网”的网络下才开始下载，
     * 校园局域网或模拟器这类连不上外网的环境会一直排队。改为应用内用 OkHttp 带凭据下载：
     * 保存位置记入本机库，之后点同一个文件直接打开；finished 在下载结束（无论成败）且页面还在时于主线程回调。
     * Android 10 起经 MediaStore 存到公共“下载”目录（无需存储权限），更早的版本存到应用专属下载目录；完成后提示并可直接打开。
     */
    static void download(Activity activity, String fileId, String url, String name, @Nullable String mime, Runnable finished) {
        String token = Session.token(activity);
        if (token == null || url == null) {
            Toast.makeText(activity, activity.getString(R.string.chat_file_download_failed,
                    activity.getString(R.string.auth_login_needed)), Toast.LENGTH_LONG).show();
            finished.run();
            return;
        }
        Context app = activity.getApplicationContext();
        long userId = Session.userId(activity);
        String fileName = safeFileName(name);
        String type = type(name, mime);
        WeakReference<Activity> page = new WeakReference<>(activity);
        Handler main = new Handler(Looper.getMainLooper());
        Snackbar.make(activity.findViewById(android.R.id.content),
                activity.getString(R.string.chat_file_download_started, fileName), Snackbar.LENGTH_SHORT).show();
        DOWNLOADS.execute(() -> {
            Uri saved = null;
            String error = null;
            String shownName = fileName;
            try {
                saved = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? saveToDownloads(app, url, token, fileName, type)
                        : saveToAppFolder(app, url, token, fileName);
                new ChatFileStore(app).save(userId, fileId, saved);
                // 重名时系统会改成“名称 (1).txt”，提示里显示真正保存的名字
                shownName = query(app.getContentResolver(), saved).name;
            } catch (DownloadException exception) {
                error = reason(app, exception);
            } catch (IOException | RuntimeException exception) {
                error = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            }
            Uri result = saved;
            String failure = error;
            String savedName = shownName;
            main.post(() -> {
                Activity current = page.get();
                if (current != null && !current.isFinishing() && !current.isDestroyed()) {
                    finished.run();
                }
                report(app, current, savedName, type, result, failure);
            });
        });
    }

    private static String reason(Context context, DownloadException exception) {
        switch (exception.httpCode) {
            case 0: return context.getString(R.string.chat_file_too_large);
            case 401: return context.getString(R.string.auth_login_needed);
            case 404: return context.getString(R.string.chat_file_gone);
            default: return exception.getMessage();
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static Uri saveToDownloads(Context app, String url, String token, String fileName, String mime) throws IOException {
        ContentResolver resolver = app.getContentResolver();
        Uri[] created = new Uri[1];
        fetch(downloadClient(), url, token, new Target() {
            @Override public OutputStream open() throws IOException {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                created[0] = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                OutputStream out = created[0] == null ? null : resolver.openOutputStream(created[0]);
                if (out == null) {
                    throw new IOException(app.getString(R.string.chat_file_save_failed));
                }
                return out;
            }

            @Override public void abort() {
                if (created[0] != null) {
                    resolver.delete(created[0], null, null);
                }
            }
        });
        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        resolver.update(created[0], done, null, null);
        return created[0];
    }

    private static Uri saveToAppFolder(Context app, String url, String token, String fileName) throws IOException {
        File folder = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (folder == null || (!folder.isDirectory() && !folder.mkdirs())) {
            throw new IOException(app.getString(R.string.chat_file_save_failed));
        }
        File file = new File(folder, fileName);
        for (int n = 1; file.exists(); n++) {
            file = new File(folder, numbered(fileName, n));
        }
        File target = file;
        fetch(downloadClient(), url, token, new Target() {
            @Override public OutputStream open() throws IOException {
                return new FileOutputStream(target);
            }

            @Override public void abort() {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        });
        return FileProvider.getUriForFile(app, app.getPackageName() + ".chatfiles", target);
    }

    private static void report(Context app, @Nullable Activity activity, String fileName, String mime,
                               @Nullable Uri saved, @Nullable String error) {
        String message = saved == null
                ? app.getString(R.string.chat_file_download_failed, error == null ? "" : error)
                : app.getString(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? R.string.chat_file_saved : R.string.chat_file_saved_app, fileName);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            // 页面已关闭：结果仍要告诉用户
            Toast.makeText(app, message, Toast.LENGTH_LONG).show();
            return;
        }
        // 同一个 Snackbar 位置替换掉“正在下载”，不与它叠在一起
        Snackbar bar = Snackbar.make(activity.findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG);
        if (saved != null) {
            bar.setAction(R.string.chat_file_open, v -> open(activity, saved, fileName, mime)).setDuration(6000);
        }
        bar.show();
    }

    /** 按文件名后缀决定用什么类型打开，不直接相信发送方填写的 mime；网页、安装包、脚本类先让用户确认。 */
    static void open(Activity activity, Uri uri, String name, @Nullable String mime) {
        String type = type(name, mime);
        if (!FileTypes.risky(name, type)) {
            view(activity, uri, type);
            return;
        }
        new MaterialAlertDialogBuilder(activity).setTitle(R.string.chat_file_risky_title)
                .setMessage(activity.getString(R.string.chat_file_risky_message, name))
                .setNegativeButton(R.string.chat_file_risky_cancel, null)
                .setPositiveButton(R.string.chat_file_risky_open, (d, w) -> view(activity, uri, type)).show();
    }

    private static String type(String name, @Nullable String mime) {
        return FileTypes.resolve(MimeTypeMap.getSingleton().getMimeTypeFromExtension(FileTypes.extension(name)), mime);
    }

    private static void view(Activity activity, Uri uri, String type) {
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(activity, R.string.chat_file_no_app, Toast.LENGTH_LONG).show();
        } catch (SecurityException exception) {
            // 选文件时的临时授权已失效，无法再转交给其他应用
            Toast.makeText(activity, R.string.chat_file_unreadable, Toast.LENGTH_LONG).show();
        }
    }

    /** 记录的本机文件是否还能读取（可能已被用户移动、删除，或读取授权已失效）。会访问文件，放后台线程调用。 */
    static boolean readable(Context context, Uri uri) {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            return input != null;
        } catch (IOException | RuntimeException exception) {
            return false;
        }
    }
}
