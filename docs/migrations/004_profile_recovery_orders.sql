-- 接口 v0.7：头像与简介、密保找回、登录版本、订单按本人隐藏。只新增列，不修改已有数据。
-- 在部署新 JAR 前执行：sudo mysql < 004_profile_recovery_orders.sql（或 mysql -u <有建表权限的用户> -p < 004_profile_recovery_orders.sql）
-- 可重复执行：MySQL 8 的 ADD COLUMN 不支持 IF NOT EXISTS，这里逐列查 information_schema，只补缺少的列。
USE linli_jiewu;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'avatar_url') = 0,
    'ALTER TABLE users ADD COLUMN avatar_url VARCHAR(255) NULL COMMENT ''头像，/files/ 下的公开图片''',
    'SELECT ''users.avatar_url 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'bio') = 0,
    'ALTER TABLE users ADD COLUMN bio VARCHAR(100) NOT NULL DEFAULT '''' COMMENT ''个人简介，公开''',
    'SELECT ''users.bio 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'security_question') = 0,
    'ALTER TABLE users ADD COLUMN security_question VARCHAR(50) NULL COMMENT ''密保问题，NULL 表示未设置''',
    'SELECT ''users.security_question 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'security_answer_hash') = 0,
    'ALTER TABLE users ADD COLUMN security_answer_hash VARCHAR(100) NULL COMMENT ''密保答案 BCrypt''',
    'SELECT ''users.security_answer_hash 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'recovery_fails') = 0,
    'ALTER TABLE users ADD COLUMN recovery_fails INT NOT NULL DEFAULT 0 COMMENT ''计数窗口内的答错次数''',
    'SELECT ''users.recovery_fails 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'recovery_window_until') = 0,
    'ALTER TABLE users ADD COLUMN recovery_window_until DATETIME NULL COMMENT ''答错计数的截止时间，过后重新计数''',
    'SELECT ''users.recovery_window_until 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'token_version') = 0,
    'ALTER TABLE users ADD COLUMN token_version INT NOT NULL DEFAULT 0 COMMENT ''登录版本，重置密码后加一，旧 Token 失效''',
    'SELECT ''users.token_version 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'borrows' AND COLUMN_NAME = 'owner_deleted') = 0,
    'ALTER TABLE borrows ADD COLUMN owner_deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''物主已从自己的列表删除''',
    'SELECT ''borrows.owner_deleted 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'borrows' AND COLUMN_NAME = 'borrower_deleted') = 0,
    'ALTER TABLE borrows ADD COLUMN borrower_deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''借用者已从自己的列表删除''',
    'SELECT ''borrows.borrower_deleted 已存在，跳过'' AS note');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
