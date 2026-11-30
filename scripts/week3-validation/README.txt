第三周 MySQL 隔离验收（2026-11-30）

在已部署第三周版本的 Ubuntu 服务器执行，要求 Python 3、JDK 17、mysql、mysqldump、runuser。
使用与既有部署脚本相同的 sudo/root 本机 MySQL socket，不需要在聊天中提供密码。

执行：
  sudo python3 verify_mysql.py
  cat week3-mysql-results.json

验证范围：
  1. MySQL 版本、InnoDB、借用者/requestId 唯一键、部署 JAR 哈希。
  2. 两个独立数据库连接等待同一物品行锁，放锁后只有一个借用赢家。
  3. 同一 requestId 跨四件物品八路并发，只产生一个订单和一处占用。
  4. 重复接受、接受/取消、借用/下架、归还/再次借用竞争。
  5. 日志 INSERT 故障时，申请及状态转移中订单、占用、日志的整体回滚。
  6. SQL 核对活动订单指针及物品/订单状态一致性。

运行边界：
  - 生产库只读元数据和无数据建表定义，不复制或修改生产业务数据。
  - 创建随机命名 linli_w3v_ 开头的临时库与专用 MySQL 用户。
  - 用已部署 app.jar 启动独立测试进程，仅监听 127.0.0.1 随机端口，最大 Java 堆 192MB。
  - 故障触发器只存在于临时库。正式 linli 服务不停止、不更新、不重启。
  - 正常结束或捕获失败后停止测试进程，删除本轮临时库/账号；保留本轮测试日志。
  - 若手动强杀脚本或服务器断电，请按结果里的临时库名称核对清理，勿操作生产库。

判定：success=true、passed=8、cleanupErrors=[]，并 observedIndependentWaitingConnections>=2。
失败时把结果 JSON 贴回聊天；它不记录密码、Token 或公网地址。
不要把整个 server.log 或 /etc/linli/server.env 贴回聊天。

verify_week3.py 是 HTTP 并发模块。直接对远端运行需要 --allow-remote，
会在目标服务创建三个测试账号和测试物品，最终下架本轮物品，保留账号/订单证据。
该模式的 databaseVerified=false，不能替代上述 MySQL 隔离验收。
