package com.linlijiewu.server.chat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import com.linlijiewu.server.common.BusinessException;

/**
 * 聊天文件附件：任意类型，单个不超过 10 MB，以随机名保存在上传目录的 chat-files 子目录。
 * 下载只允许上传者本人和引用该文件的会话双方，且一律按附件（application/octet-stream）返回，不在浏览器内执行。
 */
@Service
public class ChatFileService {
    public static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatFileService.class);
    private final ChatFileMapper files;
    private final Path root;
    public record Uploaded(String fileId, String url, String name, long size, String mime) { }
    public record Download(Path path, String name) { }

    public ChatFileService(ChatFileMapper files, Environment environment) {
        this.files = files;
        root = Path.of(environment.getProperty("linli.upload-dir", "./uploads"), "chat-files").toAbsolutePath().normalize();
    }

    public static String url(String fileId) { return "/api/chat-files/" + fileId; }

    @Transactional
    public Uploaded upload(long userId, MultipartFile file) {
        if (file.isEmpty()) { throw BusinessException.badRequest("请选择文件"); }
        if (file.getSize() > MAX_BYTES) { throw new BusinessException(413, 41301, "文件不能超过 10 MB"); }
        ChatFileRow row = new ChatFileRow();
        row.fileId = UUID.randomUUID().toString().replace("-", "");
        row.ownerId = userId;
        row.fileName = row.fileId + ".bin";
        row.originalName = safeName(file.getOriginalFilename());
        row.mimeType = safeMime(file.getContentType());
        row.sizeBytes = file.getSize();
        Path target = root.resolve(row.fileName);
        try (InputStream input = file.getInputStream()) {
            Files.createDirectories(root);
            Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException exception) {
            throw new IllegalStateException("文件保存失败", exception);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    try { Files.deleteIfExists(target); }
                    catch (IOException exception) { LOGGER.warn("回滚聊天文件清理失败", exception); }
                }
            }
        });
        files.insert(row);
        return new Uploaded(row.fileId, url(row.fileId), row.originalName, row.sizeBytes, row.mimeType);
    }

    /** 发送 FILE 消息前校验：文件存在且属于发送者。 */
    public ChatFileRow requireOwned(String id, long userId) {
        if (!id.matches("[a-f0-9]{32}")) { throw BusinessException.badRequest("文件编号不正确"); }
        ChatFileRow row = files.find(id);
        if (row == null || !Files.isRegularFile(root.resolve(row.fileName))) {
            throw BusinessException.badRequest("文件不存在，请重新上传");
        }
        if (row.ownerId != userId) { throw BusinessException.forbidden(); }
        return row;
    }

    /** 无权访问与不存在一样返回 404，避免探测文件编号。 */
    public Download download(String id, long userId) {
        if (!id.matches("[a-f0-9]{32}")) { throw BusinessException.notFound(); }
        ChatFileRow row = files.find(id);
        if (row == null || (row.ownerId != userId && files.visibleTo(id, userId) == 0)) { throw BusinessException.notFound(); }
        Path path = root.resolve(row.fileName).normalize();
        if (!path.startsWith(root) || !Files.isRegularFile(path)) { throw BusinessException.notFound(); }
        return new Download(path, row.originalName);
    }

    /** 去掉路径与控制字符、Windows 非法字符，最长 100 个字符；为空时用“文件”。 */
    static String safeName(String original) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\p{Cntrl}:*?\"<>|]", "_").strip();
        if (name.codePointCount(0, name.length()) > 100) {
            name = name.substring(0, name.offsetByCodePoints(0, 100));
        }
        return name.isEmpty() || name.equals(".") || name.equals("..") ? "文件" : name;
    }

    static String safeMime(String mime) {
        return mime != null && mime.length() <= 100 && mime.matches("[\\w.+-]+/[\\w.+-]+")
                ? mime.toLowerCase(java.util.Locale.ROOT) : "application/octet-stream";
    }
}
