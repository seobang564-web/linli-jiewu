# 邻里借物地图

基于 Android 的附近闲置物品借用系统（移动应用开发及安全 课程设计）。
App 名称「邻里借物」，标语：好东西出门串个门，记得回家。

小组成员：方舒煜、隋骐泽、韩召然

## 当前进度

| 模块 | 状态 |
| --- | --- |
| 工程骨架 | Android 与 Spring Boot 工程已建立，`/api/hello`、数据库健康检查已上云验收 |
| 地图定位 | 高德 3D 地图、定位、隐私合规弹窗已接入；定位异常（未授权、系统定位关闭、网络/GPS/模拟位置/Key 错误）给出可操作提示；debug 可配置固定定位 |
| 客户端界面 | 登录、发布、详情、附近列表、分类搜索、申请借用、订单、聊天与个人统计已接真实接口；聊天为 REST 发送 + WebSocket 推送 + 断线轮询兜底，支持图片、拍照、位置、文件消息，底栏「消息」带未读汇总角标 |
| 业务接口 | 已实现账户、JWT、图片上传、物品管理、附近检索、借还状态机、12 小时自动取消、聊天附件、未读汇总与 WebSocket 推送；1000 条数据附近检索本机实测 p95 ≤ 3.6 ms（H2，环境见第 5 周记录） |

### 客户端页面

| 页面 | 说明 |
| --- | --- |
| 登录 / 注册 | 真实服务端验证，保存有期限的 Token，401 清除旧登录态 |
| 发现 | 高德地图 + 附近物品标记，500 m / 1 km / 3 km / 5 km 半径切换，底部抽屉列出附近物品与分类；标记与列表联动（先选中定位，再点进入详情），可切换到任意位置附近检索 |
| 浏览 | 真实分类与关键词检索，300ms 防抖、半径切换、分页、加载/失败重试/空状态；最近搜索存 SQLite，搜索框为空时可一键复用 |
| 物品详情 / 申请借用 | 真实详情与图片；物主编辑/下架；借用者提交真实申请，失败重试保留同一 requestId |
| 发布 | 选图压缩 → 上传 → 发布，提交真实交接点坐标；草稿存 SQLite 并按账户隔离，旧版 SharedPreferences 草稿自动迁移 |
| 取物点选择 | 拖动地图选点，下方列出高德周边地点，支持关键词搜索地点，返回名称与 GCJ-02 坐标 |
| 订单 / 订单详情 | 真实借入/借出分页、状态筛选、快照、时间轴和按身份显示的七种状态操作 |
| 消息 / 聊天 | 真实会话列表与未读数、消息分页与时间分隔、REST 发送（clientMsgId 幂等、失败可重试）、进入即清零未读；WebSocket 推送 + 断线退避重连，仅断线时 5 秒 `afterId` 轮询；顶部显示真实连接状态，可翻看更早消息，订单状态变化插入提示；左下角“+”发送相册图片、拍摄照片、位置与文件（≤10 MB，双方可下载）；底栏「消息」显示未读汇总（`99+` 封顶），读完自动回落 |
| 我的 | 真实登录信息、发布与借还数量、分页列表、按编号查看物品、退出登录；保留服务连接入口 |

动效：页面推入 / 弹出转场、发布页上滑、按压缩放、列表错峰进场、数字滚动；
网络加载时显示吉祥物加载弹层（背景变暗）。系统关闭动画时全部自动跳过。

### 界面截图

第五周已部署聊天附件及未读汇总接口。下图为 12 月 14 日 Android 模拟器连接云端的双账户联调，更多截图与验证范围见[第五周记录](docs/周记录/第5周.md)。

| 会话列表与未读角标 | 物主视角 | 借用者视角 |
| --- | --- | --- |
| <img src="docs/screenshots/week5-cloud-inbox.png" width="240" /> | <img src="docs/screenshots/week5-cloud-chat.png" width="240" /> | <img src="docs/screenshots/week5-cloud-peer.png" width="240" /> |

聊天附件（本机 H2 双账户联调）：

| 加号面板 | 图片、文件与位置消息 | 文件下载完成 |
| --- | --- | --- |
| <img src="docs/screenshots/week5-chat-attach-sheet.png" width="240" /> | <img src="docs/screenshots/week5-chat-attach-messages.png" width="240" /> | <img src="docs/screenshots/week5-chat-attach-download.png" width="240" /> |

## 仓库结构

```
linli-jiewu/
├── android/                Android 客户端（Java + XML，Android Studio 工程）
│   └── app/src/main/java/com/linlijiewu/app/
│       ├── ui/             各页面：auth、main、discover、browse、item、publish、orders、chat、profile、bootstrap
│       ├── ui/common/      通用工具：Ui、Motion 动效、LoadingDialog、Session
│       ├── data/model/     物品、订单、会话等数据模型
│       ├── data/local/     SQLite：发布草稿、搜索历史（按账户隔离）
│       ├── data/remote/    Retrofit 接口、DTO、拦截器
│       └── data/repository/
├── server/                 服务端（Java 17 + Spring Boot 3 + MyBatis + MySQL 8）
├── scripts/                构建、打包、验收脚本（PowerShell 7）
└── docs/
    ├── 开发约定.md          分支、提交、代码规范、密钥管理（开工前必读）
    ├── 接口文档.md          前后端唯一接口契约，改接口先改这里
    ├── 数据库设计.sql       MySQL 建表脚本
    ├── 开发计划.md          六周任务与分工
    ├── 部署说明.md          云服务器部署步骤
    ├── ui-prototype.html   可交互界面原型（浏览器直接打开）
    ├── screenshots/        联调截图
    └── 周记录/              每周进度
```

## 技术栈

| 层次 | 技术 |
| --- | --- |
| 客户端 | Android Studio、Java 17、XML 布局、Material Components、Retrofit + OkHttp、Gson、Glide |
| 地图定位 | 高德 3D 地图 SDK、定位 SDK、搜索 SDK（坐标统一 GCJ-02） |
| 服务端 | Spring Boot 3、Spring Web、Spring WebSocket、MyBatis、jjwt、BCrypt |
| 数据 | MySQL 8（共享数据）、SQLite（客户端草稿与搜索历史）、服务端图片目录 |
| 协作 | Git + GitHub，功能分支 + Pull Request 审查 |

## 快速开始

1. 阅读 `docs/开发约定.md`。
2. 服务端：见 `server/README.md`。
3. 客户端：见 `android/README.md`。复制 `android/local.properties.example` 为 `local.properties`，
   填写 SDK 路径、服务器地址和高德 Key（不进 Git）。
4. 想先看界面效果，可在浏览器打开 `docs/ui-prototype.html`。

## 构建

在仓库根目录的 PowerShell 7 中运行：

```powershell
.\scripts\Build-Week1.ps1
```

需要 JDK 17、Android SDK Platform 35 / Build Tools 35.0.0；Gradle 和 Maven 使用仓库 Wrapper。
仅构建服务端加 `-Component Server`，仅 Android 加 `-Component Android`。
macOS / Linux 也可直接在 `android/` 下运行 `./gradlew assembleDebug`。

- APK：`android/app/build/outputs/apk/debug/app-debug.apk`
- 服务端构建产物为 `server/target/app.jar`。运行 `.\scripts\Package-Server.ps1 -Week 5`，再运行 `.\scripts\Package-Week4Validation.ps1 -Week 5` 生成同批次部署包和验收包。旧环境先备份、依次执行 `002_images.sql`、`003_chat_attachments.sql` 和 `004_profile_recovery_orders.sql`，再更新服务。详见[部署说明](docs/部署说明.md)。

本地联调可运行 `scripts/Start-Week2-Smoke.ps1`，使用 H2 测试库和 18080 端口。第五周服务端的本地及云端验收结果见[第五周记录](docs/周记录/第5周.md)。

第三周已接通“真实附近检索 → 详情/申请 → 物主接受/交接 → 申请归还 → 物主验收”的客户端及服务端流程。运行 `scripts/Verify-Week3.ps1` 验证 36 项真实 HTTP 检查；结果写入本机忽略目录 `.artifacts/week3-http-results.json`。2026-11-30 已核对第三周云端部署，公网业务 36 项、六类 HTTP 并发及真实 MySQL 临时库八项验收通过；独立模拟器流程与云端验收证据见 [第 3 周记录](docs/周记录/第3周.md)。

第 4 周服务端已实现每分钟超时取消、会话/消息/未读 REST 接口、订单会话关联，以及事务提交后的 MESSAGE/BORROW_UPDATED WebSocket 推送。2026-11-30 已完成本周云端部署，公网借还回归 36 项、HTTP/WebSocket 13 类及真实 MySQL 隔离库 17 项验收全部通过，包含实际自动调度与故障回滚，见 [第 4 周记录](docs/周记录/第4周.md)。本分支已整合客户端聊天、重连/轮询、SQLite 本地数据和未读角标，2026-12-06 的整合验证见同一周记录。手机需安装整合后的新版 APK。

第 5 周聊天补全（PR #14，接口 v0.6）增加历史翻页、真实连接状态、订单状态联动、未读汇总接口以及图片/文件/位置消息；附近检索在 1000 条数据下做了性能测试（MockMvc 与真实 HTTP 两种口径，M1 Pro 本机 + H2 内存库实测 p95 均 ≤ 3.6 ms，不代表生产服务器耗时），见 [第 5 周记录](docs/周记录/第5周.md)。本地运行 `cd server && ./mvnw test` 即可，时区相关测试的数据显式使用上海时间，非 UTC+8 的电脑上也能通过。
