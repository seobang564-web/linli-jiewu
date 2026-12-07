-- 聊天附件（接口 v0.6）：消息新增类型与附件列，新增 chat_files 表；不修改已有数据，旧消息自动为 TEXT。
-- 在部署新 JAR 前执行：mysql -u <有建表权限的用户> -p linli_jiewu < 003_chat_attachments.sql
-- 只能执行一次（MySQL 8 的 ADD COLUMN 不支持 IF NOT EXISTS）；执行前可用 SHOW COLUMNS FROM messages LIKE 'type' 确认。
USE linli_jiewu;
ALTER TABLE messages
    ADD COLUMN type          VARCHAR(16)   NOT NULL DEFAULT 'TEXT' COMMENT 'TEXT / IMAGE / FILE / LOCATION',
    ADD COLUMN attachment_id VARCHAR(64)   NULL COMMENT 'IMAGE 为 images.image_id，FILE 为 chat_files.file_id',
    ADD COLUMN payload       VARCHAR(1024) NULL COMMENT '附件 JSON',
    ADD KEY idx_msg_attachment (attachment_id);
CREATE TABLE IF NOT EXISTS chat_files (
    file_id        VARCHAR(64)  NOT NULL PRIMARY KEY,
    owner_id       BIGINT       NOT NULL,
    file_name      VARCHAR(100) NOT NULL,
    original_name  VARCHAR(120) NOT NULL,
    mime_type      VARCHAR(100) NOT NULL,
    size_bytes     BIGINT       NOT NULL,
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_chat_files_name (file_name),
    KEY idx_chat_files_owner (owner_id),
    CONSTRAINT fk_chat_files_owner FOREIGN KEY (owner_id) REFERENCES users (id)
) ENGINE=InnoDB;
