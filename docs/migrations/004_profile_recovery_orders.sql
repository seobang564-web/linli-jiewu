-- 接口 v0.7：头像与简介、密保找回、订单按本人隐藏。只新增列，不修改已有数据。
-- 在部署新 JAR 前执行：sudo mysql < 004_profile_recovery_orders.sql（或 mysql -u <有建表权限的用户> -p < 004_profile_recovery_orders.sql）
-- 可重复执行：MySQL 8 的 ADD COLUMN 不支持 IF NOT EXISTS，这里先查 information_schema，列已存在时跳过。
USE linli_jiewu;

SET @has_bio := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'bio');
SET @ddl := IF(@has_bio = 0,
    'ALTER TABLE users
         ADD COLUMN avatar_url            VARCHAR(255) NULL COMMENT ''头像，/files/ 下的公开图片'',
         ADD COLUMN bio                   VARCHAR(100) NOT NULL DEFAULT '''' COMMENT ''个人简介，公开'',
         ADD COLUMN security_question     VARCHAR(50)  NULL COMMENT ''密保问题，NULL 表示未设置'',
         ADD COLUMN security_answer_hash  VARCHAR(100) NULL COMMENT ''密保答案 BCrypt'',
         ADD COLUMN recovery_fails        INT          NOT NULL DEFAULT 0 COMMENT ''连续答错次数'',
         ADD COLUMN recovery_locked_until DATETIME     NULL COMMENT ''答错过多后的锁定截止时间''',
    'SELECT ''users 资料与密保列已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_deleted := (SELECT COUNT(*) FROM information_schema.COLUMNS
                     WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'borrows' AND COLUMN_NAME = 'owner_deleted');
SET @ddl := IF(@has_deleted = 0,
    'ALTER TABLE borrows
         ADD COLUMN owner_deleted    TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''物主已从自己的列表删除'',
         ADD COLUMN borrower_deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''借用者已从自己的列表删除''',
    'SELECT ''borrows 删除标记列已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
