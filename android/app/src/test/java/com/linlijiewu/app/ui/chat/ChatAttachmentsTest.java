package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ChatAttachmentsTest {
    @Test
    public void sizeTextUsesReadableUnits() {
        assertEquals("", ChatAttachments.sizeText(-1));
        assertEquals("0 B", ChatAttachments.sizeText(0));
        assertEquals("1023 B", ChatAttachments.sizeText(1023));
        assertEquals("1.0 KB", ChatAttachments.sizeText(1024));
        assertEquals("12.5 KB", ChatAttachments.sizeText(12800));
        assertEquals("10.0 MB", ChatAttachments.sizeText(10L * 1024 * 1024));
    }

    @Test
    public void safeFileNameDropsPathsAndIllegalCharacters() {
        assertEquals("借用清单.pdf", ChatAttachments.safeFileName("../../借用清单.pdf"));
        assertEquals("a_b_.txt", ChatAttachments.safeFileName("C:\\tmp\\a:b?.txt"));
        assertEquals("文件", ChatAttachments.safeFileName(".."));
        assertEquals("文件", ChatAttachments.safeFileName(null));
        assertEquals("文件", ChatAttachments.safeFileName("  "));
    }
}
