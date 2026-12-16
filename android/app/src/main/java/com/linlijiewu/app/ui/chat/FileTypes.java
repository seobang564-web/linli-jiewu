package com.linlijiewu.app.ui.chat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 聊天文件的类型由发送方填写，不可信。打开时以文件名后缀对应的类型为准（由调用方查系统表传入），
 * 没有已知后缀才用对方填写的；能运行代码或显示网页的文件要先提醒用户。纯 Java，便于单元测试。
 */
final class FileTypes {
    private static final String UNKNOWN = "application/octet-stream";
    private static final Set<String> RISKY_EXTENSIONS = set("apk", "apks", "xapk", "jar", "dex", "exe", "msi", "bat",
            "cmd", "com", "scr", "ps1", "vbs", "sh", "js", "mjs", "html", "htm", "xhtml", "mht", "mhtml", "svg");
    private static final Set<String> RISKY_TYPES = set("application/vnd.android.package-archive",
            "application/java-archive", "application/x-msdownload", "application/x-msdos-program", "application/x-sh",
            "text/html", "application/xhtml+xml", "image/svg+xml", "application/javascript", "text/javascript",
            "multipart/related", "message/rfc822");

    private FileTypes() {
    }

    private static Set<String> set(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }

    static String extension(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }

    /** byExtension 为系统按后缀查到的类型，可为 null。 */
    static String resolve(String byExtension, String claimed) {
        if (byExtension != null && !byExtension.isEmpty()) {
            return byExtension;
        }
        return claimed == null || claimed.trim().isEmpty() ? UNKNOWN : claimed.trim().toLowerCase(Locale.ROOT);
    }

    static boolean risky(String name, String type) {
        return RISKY_EXTENSIONS.contains(extension(name)) || RISKY_TYPES.contains(type);
    }
}
