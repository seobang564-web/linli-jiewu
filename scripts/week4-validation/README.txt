第四周云端验收

要求：Ubuntu 已有的 Python 3、MySQL 8 客户端、mysqldump、JDK 17、runuser；不需要 pip 或额外依赖。

在服务器解压并核对 SHA256 后执行：
  sudo python3 verify_mysql_week4.py
  cat week4-mysql-results.json

脚本只读取生产库的表结构，创建独立 linli_w4v_ 临时库与专用 MySQL 账号，
用已部署的同一 app.jar 启动仅监听 127.0.0.1 的测试进程。
只有该测试进程的超时扫描被调成每秒一次；生产服务仍保持原有配置。
过期时间调整、日志/预览故障触发器均只操作临时库。
正常结束或捕获失败后停止测试进程，并清理临时数据库和账号。

验收包含：
- 原第三周八项 MySQL 并发、事务回滚和活动指针一致性回归。
- 会话唯一性、自动订单关联、越权隔离。
- 消息持久化、重复发送幂等、双方未读隔离、beforeId/afterId 游标。
- 八路消息重发、跨会话唯一键竞争。
- WebSocket 实际握手、无效凭据和跨源浏览器拒绝。
- 接收方多连接投递、旁观者隔离、并发投递无重复遗漏。
- 新申请与七种借还操作的双方实时推送。
- 断线后通过 REST 补拉消息，重连后继续推送。
- MySQL 预览写入故障时，消息/未读/预览整体回滚且不误推送。
- 实际定时扫描取消过期 PENDING、清空占用、只写一次系统日志并推送双方；已接受订单不误取消。

预期：17 项 PASS，success=true，cleanupErrors=[]，
observedIndependentWaitingConnections 至少为 2，Temporary database/account cleaned: True。

原始 JSON 不包含密码、Token 或公网地址，可直接回传。
如果失败，保留 JSON，不必反复重跑；将 JSON 发回以便定位。
不要回传 /etc/linli/server.env，也不需要提供数据库密码。

verify_week4.py 可单独验证真实 HTTP/WebSocket，--base-url 填以 /api/ 结尾的地址；
远端必须加 --allow-remote。该模式为 13 项，创建专用测试账号/物品，
最终取消本轮活动订单并下架本轮物品，保留账号、订单和聊天记录作为证据。
它不修改数据库到期时间或注入故障，不能替代隔离库的真实超时验证。
