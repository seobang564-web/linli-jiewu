package com.linlijiewu.server.chat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import com.linlijiewu.server.common.BusinessException;
import com.linlijiewu.server.image.ImageService;

@Service
public class ChatService {
    /** 校验后的待保存消息：content 为可读预览（旧客户端直接显示），附件写入 payload。 */
    public record Draft(String type, String content, String attachmentId, ChatModels.Attachment attachment) { }

    private final ChatTransactions transactions;
    private final ChatQueries queries;
    private final ImageService images;
    private final ChatFileService files;
    public ChatService(ChatTransactions transactions, ChatQueries queries, ImageService images, ChatFileService files) {
        this.transactions = transactions; this.queries = queries; this.images = images; this.files = files;
    }

    public ChatModels.Message send(long id, long actor, ChatModels.Send request) {
        String key = request.clientMsgId().toLowerCase(Locale.ROOT);
        Draft draft = draft(actor, request);
        try { return transactions.send(id, actor, draft, key); }
        catch (DuplicateKeyException exception) { return queries.repeated(id, actor, key); }
    }

    private Draft draft(long actor, ChatModels.Send request) {
        String type = request.type() == null ? "TEXT" : request.type();
        switch (type) {
            case "IMAGE" -> {
                if (request.imageId() == null) { throw BusinessException.badRequest("请先上传图片"); }
                String url = images.resolveOwned(request.imageId(), actor);
                return new Draft(type, "[图片]", request.imageId(),
                        new ChatModels.Attachment(url, null, null, null, null, null, null, null));
            }
            case "FILE" -> {
                if (request.fileId() == null) { throw BusinessException.badRequest("请先上传文件"); }
                ChatFileRow file = files.requireOwned(request.fileId(), actor);
                return new Draft(type, "[文件] " + file.originalName, file.fileId,
                        new ChatModels.Attachment(ChatFileService.url(file.fileId), file.fileId, file.originalName,
                                file.sizeBytes, file.mimeType, null, null, null));
            }
            case "LOCATION" -> {
                ChatModels.Location location = request.location();
                String label = location == null || location.label() == null ? "" : location.label().strip();
                if (location == null || label.isEmpty()) { throw BusinessException.badRequest("位置信息不完整"); }
                return new Draft(type, "[位置] " + label, null, new ChatModels.Attachment(null, null, null, null, null,
                        round(location.lat()), round(location.lng()), label));
            }
            default -> {
                String content = request.content() == null ? "" : request.content().strip();
                if (content.isEmpty()) { throw BusinessException.badRequest("content 不可为空白"); }
                return new Draft("TEXT", content, null, null);
            }
        }
    }

    private static double round(double value) {
        return BigDecimal.valueOf(value).setScale(7, RoundingMode.HALF_UP).doubleValue();
    }
}
