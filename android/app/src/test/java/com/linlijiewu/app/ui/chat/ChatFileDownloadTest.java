package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** 聊天文件的应用内下载：带凭据、非 2xx 不建文件、超限中止并删除半成品。 */
public class ChatFileDownloadTest {
    private MockWebServer server;
    private final OkHttpClient client = new OkHttpClient();

    /** 记录 open / abort 调用的内存目标。 */
    private static final class Memory implements ChatAttachments.Target {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean opened;
        boolean aborted;

        @Override public OutputStream open() {
            opened = true;
            return bytes;
        }

        @Override public void abort() {
            aborted = true;
        }
    }

    @Before public void start() throws Exception {
        server = new MockWebServer();
        server.start();
    }

    @After public void stop() throws Exception {
        server.shutdown();
    }

    private String url() {
        return server.url("/api/chat-files/abc").toString();
    }

    @Test
    public void downloadSendsBearerTokenAndWritesBody() throws Exception {
        byte[] body = "【测试】借用清单".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setHeader("Content-Type", "application/octet-stream").setBody(new Buffer().write(body)));
        Memory target = new Memory();

        long written = ChatAttachments.fetch(client, url(), "t-1", target);

        RecordedRequest request = server.takeRequest();
        assertEquals("GET", request.getMethod());
        assertEquals("/api/chat-files/abc", request.getPath());
        assertEquals("Bearer t-1", request.getHeader("Authorization"));
        assertEquals(body.length, written);
        assertArrayEquals(body, target.bytes.toByteArray());
        assertFalse(target.aborted);
    }

    @Test
    public void errorStatusDoesNotCreateFile() throws Exception {
        for (int code : new int[]{401, 404, 500}) {
            server.enqueue(new MockResponse().setResponseCode(code).setBody("{\"code\":40401}"));
            Memory target = new Memory();
            try {
                ChatAttachments.fetch(client, url(), "t", target);
                fail("expected " + code);
            } catch (ChatAttachments.DownloadException exception) {
                assertEquals(code, exception.httpCode);
            }
            assertFalse(target.opened);
        }
    }

    @Test
    public void oversizedBodyIsAbortedAndRemoved() throws Exception {
        Buffer big = new Buffer().write(new byte[(int) ChatAttachments.MAX_FILE_BYTES + 1]);
        // 不声明长度（chunked），只能边下边数
        server.enqueue(new MockResponse().setChunkedBody(big, 64 * 1024));
        Memory target = new Memory();
        try {
            ChatAttachments.fetch(client, url(), "t", target);
            fail("expected too large");
        } catch (ChatAttachments.DownloadException exception) {
            assertEquals(0, exception.httpCode);
        }
        assertTrue(target.opened);
        assertTrue(target.aborted);
    }

    @Test
    public void declaredOversizeIsRejectedBeforeWriting() throws Exception {
        server.enqueue(new MockResponse().setBody(new Buffer().write(new byte[(int) ChatAttachments.MAX_FILE_BYTES + 1])));
        Memory target = new Memory();
        try {
            ChatAttachments.fetch(client, url(), "t", target);
            fail("expected too large");
        } catch (ChatAttachments.DownloadException exception) {
            assertEquals(0, exception.httpCode);
        }
        assertFalse(target.opened);
    }

    @Test
    public void copyLimitedAllowsExactlyMax() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(5, ChatAttachments.copyLimited(new ByteArrayInputStream(new byte[5]), out, 5));
        try {
            ChatAttachments.copyLimited(new ByteArrayInputStream(new byte[6]), new ByteArrayOutputStream(), 5);
            fail("expected too large");
        } catch (ChatAttachments.DownloadException expected) {
            assertEquals(0, expected.httpCode);
        }
    }

    @Test
    public void numberedKeepsExtension() {
        assertEquals("清单 (1).txt", ChatAttachments.numbered("清单.txt", 1));
        assertEquals("a.tar (2).gz", ChatAttachments.numbered("a.tar.gz", 2));
        assertEquals("README (3)", ChatAttachments.numbered("README", 3));
        assertEquals(".env (1)", ChatAttachments.numbered(".env", 1));
    }
}
