package com.linlijiewu.server.borrow;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface BorrowMapper {
    @Select("SELECT id FROM borrows WHERE status = 'PENDING' AND expires_at <= #{now} AND id > #{afterId} ORDER BY id LIMIT #{size}")
    List<Long> expired(@Param("now") java.time.LocalDateTime now, @Param("afterId") long afterId, @Param("size") int size);

    String DETAIL = """
            SELECT b.*, o.nickname AS owner_nickname, o.contact AS owner_contact, o.avatar_url AS owner_avatar_url,
                   u.nickname AS borrower_nickname, u.contact AS borrower_contact,
                   u.avatar_url AS borrower_avatar_url
            FROM borrows b JOIN users o ON o.id = b.owner_id JOIN users u ON u.id = b.borrower_id
            """;

    @Select(DETAIL + " WHERE b.id = #{id}")
    BorrowRow find(long id);

    @Select("SELECT * FROM borrows WHERE id = #{id} FOR UPDATE")
    BorrowRow lock(long id);

    @Update("""
            UPDATE borrows SET status = #{status}, cancel_type = #{cancelType},
                               cancel_reason = #{cancelReason}, updated_at = #{updatedAt} WHERE id = #{id}
            """)
    int update(BorrowRow row);

    @Update("""
            UPDATE items SET status = #{status}, active_borrow_id = #{activeBorrowId}
            WHERE id = #{itemId} AND active_borrow_id = #{borrowId}
            """)
    int changeItem(@Param("itemId") long itemId, @Param("borrowId") long borrowId,
                   @Param("status") String status, @Param("activeBorrowId") Long activeBorrowId);

    @Select("SELECT * FROM borrows WHERE borrower_id = #{borrowerId} AND request_id = #{requestId}")
    BorrowRow findRequest(@Param("borrowerId") long borrowerId, @Param("requestId") String requestId);

    @Insert("""
            INSERT INTO borrows(item_id, owner_id, borrower_id, conversation_id, status, due_at, expires_at,
                                note, request_id, item_snapshot, created_at, updated_at)
            VALUES(#{itemId}, #{ownerId}, #{borrowerId}, #{conversationId}, #{status}, #{dueAt}, #{expiresAt},
                   #{note}, #{requestId}, #{itemSnapshot}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(BorrowRow row);

    @Update("""
            UPDATE items SET status = 'RESERVED', active_borrow_id = #{borrowId}
            WHERE id = #{itemId} AND status = 'AVAILABLE' AND active_borrow_id IS NULL
            """)
    int reserve(@Param("itemId") long itemId, @Param("borrowId") long borrowId);

    @Insert("""
            INSERT INTO borrow_logs(borrow_id, actor_id, from_status, to_status, reason, created_at)
            VALUES(#{borrowId}, #{actorId}, #{fromStatus}, #{toStatus}, #{reason}, #{createdAt})
            """)
    int insertLog(BorrowLogRow row);

    @Select("""
            SELECT l.*, u.nickname AS actor_nickname FROM borrow_logs l LEFT JOIN users u ON u.id = l.actor_id
            WHERE l.borrow_id = #{id} ORDER BY l.id ASC
            """)
    List<BorrowLogRow> logs(long id);

    String FILTER = """
            <choose><when test="owner">b.owner_id</when><otherwise>b.borrower_id</otherwise></choose> = #{userId}
            AND <choose><when test="owner">b.owner_deleted</when><otherwise>b.borrower_deleted</otherwise></choose> = 0
            <if test="statuses != null">AND b.status IN
            <foreach collection="statuses" item="status" open="(" separator="," close=")">#{status}</foreach></if>
            """;

    @Select("<script>" + DETAIL + " WHERE " + FILTER + " ORDER BY b.id DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<BorrowRow> list(@Param("userId") long userId, @Param("owner") boolean owner,
                         @Param("statuses") List<String> statuses, @Param("size") int size, @Param("offset") long offset);

    /** 关键词搜索用：标题在 JSON 快照里，取出本人全部订单后在 Java 中匹配，单人订单量有限。 */
    @Select("<script>" + DETAIL + " WHERE " + FILTER + " ORDER BY b.id DESC</script>")
    List<BorrowRow> all(@Param("userId") long userId, @Param("owner") boolean owner, @Param("statuses") List<String> statuses);

    /** 只隐藏本人一侧；updated_at 赋原值，避免触发 ON UPDATE 改掉订单时间。 */
    @Update("""
            UPDATE borrows SET owner_deleted = CASE WHEN #{owner} THEN 1 ELSE owner_deleted END,
                               borrower_deleted = CASE WHEN #{owner} THEN borrower_deleted ELSE 1 END,
                               updated_at = updated_at WHERE id = #{id}
            """)
    int hide(@Param("id") long id, @Param("owner") boolean owner);

    @Select("<script>SELECT COUNT(*) FROM borrows b WHERE " + FILTER + "</script>")
    long count(@Param("userId") long userId, @Param("owner") boolean owner, @Param("statuses") List<String> statuses);
}
