package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 聊天文件类型：后缀优先于发送方填写的类型，网页、安装包、脚本类要先提醒。 */
public class FileTypesTest {
    private static final String APK = "application/vnd.android.package-archive";

    @Test
    public void extensionWinsOverClaimedType() {
        assertEquals("application/pdf", FileTypes.resolve("application/pdf", "text/html"));
        assertEquals("text/html", FileTypes.resolve(null, " Text/HTML "));
        assertEquals("application/octet-stream", FileTypes.resolve(null, null));
        assertEquals("application/octet-stream", FileTypes.resolve("", "  "));
    }

    @Test
    public void disguisedFilesStillNeedConfirmation() {
        assertTrue("后缀是安装包，类型谎称图片", FileTypes.risky("照片.APK", "image/png"));
        assertTrue("没有后缀，类型是安装包", FileTypes.risky("照片", APK));
        assertTrue(FileTypes.risky("说明.pdf.html", "text/html"));
        assertTrue(FileTypes.risky("图标.svg", "image/svg+xml"));
    }

    @Test
    public void ordinaryFilesOpenDirectly() {
        assertFalse(FileTypes.risky("使用说明.pdf", "application/pdf"));
        assertFalse(FileTypes.risky("清单.docx", "application/octet-stream"));
        assertFalse(FileTypes.risky(null, "text/plain"));
        assertEquals("", FileTypes.extension("没有后缀"));
    }
}
