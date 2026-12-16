第五周云端隔离验收（Ubuntu，Java 17，MySQL 8，Python 3 标准库）

先按 docs/部署说明.md 备份、执行增量迁移 002、003 和 004、部署同批次服务端。
在新建的验收目录解压后逐步执行，任何一步失败都停止并保留结果。

    sha256sum --check SHA256SUMS
    sudo python3 verify_mysql_week5.py
    cat week5-mysql-results.json

检查已部署的 /opt/linli/app.jar 哈希、八张 InnoDB 表、附件字段和四个唯一键。
只复制表结构至临时库，使用独立账号、临时上传目录与回环端口运行 JAR。
每秒扫描、调整过期时间和故障触发器仅在隔离环境中使用。结束后清理临时库和账号。
预期 21 项 PASS，success=true，cleanupErrors=[]，两处 innodbTables=8，
observedIndependentWaitingConnections 至少为 2。异常时检查结果 JSON 和 logPath。
沿用前 17 项借还、回滚、聊天和超时测试，新增最近订单与未读隔离、文件八路重试和
下载权限、图片和位置消息回读、文件消息回滚与重试。不要分享 server.env、原始密钥或登录凭据。

verify_week5.py 是另一套 HTTP/WebSocket 入口，需指定 --base-url，以 /api/ 结尾。
默认仅本机，预期 16 项 PASS。显式 --allow-remote 会向目标服务写入测试数据，
结束时取消活动订单并下架物品，账号、历史、图片与附件会保留。
