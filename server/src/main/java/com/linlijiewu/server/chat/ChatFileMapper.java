package com.linlijiewu.server.chat;

import org.apache.ibatis.annotations.*;

@Mapper
public interface ChatFileMapper {
    @Insert("""
            INSERT INTO chat_files(file_id,owner_id,file_name,original_name,mime_type,size_bytes)
            VALUES(#{fileId},#{ownerId},#{fileName},#{originalName},#{mimeType},#{sizeBytes})
            """)
    int insert(ChatFileRow row);
    @Select("SELECT file_id,owner_id,file_name,original_name,mime_type,size_bytes FROM chat_files WHERE file_id=#{id}")
    ChatFileRow find(String id);
    /** 该文件是否出现在 userId 参与的会话消息里。 */
    @Select("""
            SELECT COUNT(*) FROM messages m JOIN conversations c ON c.id=m.conversation_id
            WHERE m.type='FILE' AND m.attachment_id=#{fileId} AND (c.owner_id=#{userId} OR c.borrower_id=#{userId})
            """)
    long visibleTo(@Param("fileId") String fileId, @Param("userId") long userId);
}
