package com.linlijiewu.server.chat;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ChatMapper {
    String DETAIL = """
            SELECT c.*, i.title AS item_title, i.image_url, i.status AS item_status,
              o.nickname AS owner_nickname, b.nickname AS borrower_nickname,
              o.avatar_url AS owner_avatar_url, b.avatar_url AS borrower_avatar_url,
              lb.id AS latest_borrow_id, lb.status AS latest_borrow_status
            FROM conversations c JOIN items i ON i.id=c.item_id
            JOIN users o ON o.id=c.owner_id JOIN users b ON b.id=c.borrower_id
            LEFT JOIN borrows lb ON lb.id=(SELECT MAX(x.id) FROM borrows x WHERE x.item_id=c.item_id AND x.borrower_id=c.borrower_id)
            """;
    @Select(DETAIL + " WHERE c.id=#{id}")
    ConversationRow find(long id);
    @Select("SELECT * FROM conversations WHERE id=#{id} FOR UPDATE")
    ConversationRow lock(long id);
    @Select("SELECT * FROM conversations WHERE item_id=#{itemId} AND borrower_id=#{borrowerId}")
    ConversationRow forItem(@Param("itemId") long itemId, @Param("borrowerId") long borrowerId);
    @Insert("INSERT INTO conversations(item_id,owner_id,borrower_id) VALUES(#{itemId},#{ownerId},#{borrowerId})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertConversation(ConversationRow row);
    @Update("UPDATE borrows SET conversation_id=#{conversationId} WHERE item_id=#{itemId} AND borrower_id=#{borrowerId} AND conversation_id IS NULL")
    int attach(@Param("itemId") long itemId, @Param("borrowerId") long borrowerId, @Param("conversationId") long conversationId);
    @Select(DETAIL + " WHERE c.owner_id=#{userId} OR c.borrower_id=#{userId} ORDER BY COALESCE(c.last_message_at,c.created_at) DESC,c.id DESC LIMIT #{size} OFFSET #{offset}")
    List<ConversationRow> list(@Param("userId") long userId, @Param("size") int size, @Param("offset") long offset);
    @Select("SELECT COUNT(*) FROM conversations WHERE owner_id=#{userId} OR borrower_id=#{userId}")
    long count(long userId);
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN owner_id=#{userId} THEN owner_unread ELSE borrower_unread END),0)
            FROM conversations WHERE owner_id=#{userId} OR borrower_id=#{userId}
            """)
    long unreadTotal(long userId);
    @Select("SELECT * FROM messages WHERE sender_id=#{senderId} AND client_msg_id=#{key}")
    MessageRow messageByKey(@Param("senderId") long senderId, @Param("key") String key);
    @Insert("""
            INSERT INTO messages(conversation_id,sender_id,content,client_msg_id,created_at,type,attachment_id,payload)
            VALUES(#{conversationId},#{senderId},#{content},#{clientMsgId},#{createdAt},#{type},#{attachmentId},#{payload})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertMessage(MessageRow row);
    @Update("""
            UPDATE conversations SET last_message=#{preview},last_message_at=#{time},
              owner_unread=owner_unread+CASE WHEN #{owner} THEN 0 ELSE 1 END,
              borrower_unread=borrower_unread+CASE WHEN #{owner} THEN 1 ELSE 0 END WHERE id=#{id}
            """)
    int sent(@Param("id") long id, @Param("owner") boolean owner, @Param("preview") String preview, @Param("time") LocalDateTime time);
    @Update("""
            UPDATE conversations SET owner_unread=CASE WHEN #{owner} THEN 0 ELSE owner_unread END,
              borrower_unread=CASE WHEN #{owner} THEN borrower_unread ELSE 0 END WHERE id=#{id}
            """)
    int read(@Param("id") long id, @Param("owner") boolean owner);
    @Select("""
            <script>SELECT * FROM messages WHERE conversation_id=#{id}
            <if test="beforeId != null">AND id &lt; #{beforeId}</if>
            ORDER BY id DESC LIMIT #{limit}</script>
            """)
    List<MessageRow> history(@Param("id") long id, @Param("beforeId") Long beforeId, @Param("limit") int limit);
    @Select("SELECT * FROM messages WHERE conversation_id=#{id} AND id > #{afterId} ORDER BY id ASC LIMIT #{limit}")
    List<MessageRow> after(@Param("id") long id, @Param("afterId") long afterId, @Param("limit") int limit);
}
