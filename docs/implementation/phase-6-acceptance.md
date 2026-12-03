# CaseCircuit 阶段 6 验收

2026-12-03。**真实 MySQL 主业务链路、增量迁移、最小权限、已执行并发用例、隔离回归和构建通过。阶段全部验收条件仍有未执行项，当前未取得发布结论。**

## 真实数据库和业务

| 验收项 | 实际结果 |
| --- | --- |
| 服务和连接 | 已批准的 Windows `MySQL` 服务原为停止状态，已启动一次并核对监听归属。最终状态 RUNNING。服务端为 9.7.2，应用使用 Connector/J 26.10.0、`TLS_AES_128_GCM_SHA256`、`READ COMMITTED`、UTC |
| 涉及的数据库 | `casecircuit_test`。保留原 15 条迁移历史、旧表定义及业务数据，增量 14 项成功，总计 29 项、28 张表。Liquibase `validate` 成功，复跑零变更。该验证覆盖本机实际组合 |
| 权限 | 既有迁移账号权限保持一致。运行账号仅新增 15 条表级授权，真实授权集合通过检查，读取两张 Liquibase 历史表均被拒绝，授权中没有 DDL、用户管理与全局管理员权限 |
| 应用与 Edge | Edge 158.0.4370.45 联调真实库通过。两个合成租户、所有者/请求者/调度员/处理人员独立会话，覆盖登录、组织管理、SLA 日历与策略、工单提交、分派、首次响应、等待请求者、恢复、回复、解决、结案、重开、审计及运营图表 |
| 会话和对象权限 | 真实库两租户范围通过，跨租户工单和附件内容返回 404，请求者运营汇总返回 403。调度权限撤销后原会话失去对象访问。退出后返回登录 |
| SLA、通知和附件 | SLA 暂停与恢复、重开两个周期验证通过。SSE 接收分派、刷新保留已读、断线后补领公开回复验证通过。附件进入 `SCAN_UNAVAILABLE`，持续隔离并拒绝下载 |
| 并发和事务 | 同租户并发编号、同工单分派 200/412、幂等重放及冲突、状态与历史、SLA、Outbox 注入异常的事务回滚、本机两线程 Outbox 投递和跨租户复合外键验证通过 |

[迁移与权限报告](phase-6-mysql-integration.md) · [并发与事务报告](phase-6-concurrency-verification.md)

## 安全、性能和回归

| 验收项 | 实际结果 |
| --- | --- |
| 安全审查 | 检查身份、授权、输入、存储、SSE、依赖与凭据处理。附件扫描和下载绑定同一份完整校验的字节，限制超时、并发和内存。专项 7 项通过。正式扫描及生产存储 ACL 尚未取得可信验证 |
| 依赖 | OSV 检查 129 个 Maven、224 个 npm 已解析版本。Bouncy Castle 1.84 有两项公告，CVE-2026-8763 和 CVE-2026-13506。依赖锁定版本保持不变 |
| MySQL 查询计划 | 9 种生产 Mapper 查询形态已取 JSON 计划。记录主索引、排序与现有索引选择。不更改索引，未执行索引变更前后对比 |
| 真实后端性能 | 本机并发 2，36 次业务操作全部成功。读操作 P95 为 7.02–13.73 ms，创建 21.59 ms、提交 39.82 ms。结果来自合成小样本 |
| 前端体积及体验 | 共享入口从 713.32 kB 减至 299.42 kB，gzip 232.14 kB 到 94.66 kB。Edge 冷加载首页 JS gzip 下降 59.2%，登录下降 46.3%。运营图表包保留一处 526.14 kB 构建提示，只在可绘制数据到达时加载，运营页 JS gzip 总量增长 0.37%。390 px 视口检查无横向溢出 |
| 工程回归 | 后端 64 项通过，Spring Boot 打包成功。前端 34 项通过，TypeScript 和 Vite 生产构建成功。另有隔离 H2 全链路 Edge 回归通过 |

[安全审查](phase-6-security-audit.md) · [数据库性能](phase-6-database-performance.md) · [后端性能](phase-6-backend-performance.md) · [前端优化](phase-6-frontend-optimization.md)

## 未执行及发布边界

- 未执行真实库定时任务与人工操作的精确竞争和实际进程重启后的补偿。本次实际验证了停止自动任务后的手动追赶与浏览器离线恢复。多实例可靠性、死锁压力和更大数据量性能待隔离验证。
- 正式扫描及生产存储 ACL 仍需验证，依赖公告须在发布前处置。备份、恢复和部署保留为阶段 7 的独立任务。
- 本次仅操作指定数据库，合成租户保留作为复核样本。沿用本机隐藏认证，未创建或重置账号，未修改服务配置、Windows 设置、其他数据库或 Git。MySQL 服务保持运行。

[阶段 7 发布前阻断项](phase-7-release-blockers.md) · [开发者技术总结](phase-6-developer-notes.md)

## 截图

-
-
-

## 新增和修改文件

- 后端应用。
  - [AttachmentMaintenance.java](../../backend/src/main/java/com/casecircuit/attachment/application/AttachmentMaintenance.java)
  - [AttachmentScanRunner.java](../../backend/src/main/java/com/casecircuit/attachment/infrastructure/AttachmentScanRunner.java)
  - [AttachmentScanner.java](../../backend/src/main/java/com/casecircuit/attachment/infrastructure/AttachmentScanner.java)
  - [AttachmentStorage.java](../../backend/src/main/java/com/casecircuit/attachment/infrastructure/AttachmentStorage.java)
- 后端验证。
  - [PhaseSixBrowserApplication.java](../../backend/src/test/java/com/casecircuit/PhaseSixBrowserApplication.java)
  - [PhaseSixDatabase.java](../../backend/src/test/java/com/casecircuit/PhaseSixDatabase.java)
  - [PhaseSixDatabaseTest.java](../../backend/src/test/java/com/casecircuit/PhaseSixDatabaseTest.java)
  - [SyntheticAttachmentScanner.java](../../backend/src/test/java/com/casecircuit/attachment/SyntheticAttachmentScanner.java)
  - [AttachmentScanRunnerTest.java](../../backend/src/test/java/com/casecircuit/attachment/infrastructure/AttachmentScanRunnerTest.java)
  - [AttachmentStorageTest.java](../../backend/src/test/java/com/casecircuit/attachment/infrastructure/AttachmentStorageTest.java)
- 前端路由及公用代码。
  - [AntWorkspaceTheme.tsx](../../frontend/src/app/AntWorkspaceTheme.tsx)
  - [App.test.tsx](../../frontend/src/app/App.test.tsx)
  - [App.tsx](../../frontend/src/app/App.tsx)
  - [PhaseFiveRoutes.test.tsx](../../frontend/src/app/PhaseFiveRoutes.test.tsx)
  - [PhaseThreeRoutes.test.tsx](../../frontend/src/app/PhaseThreeRoutes.test.tsx)
  - [PhaseTwoRoutes.test.tsx](../../frontend/src/app/PhaseTwoRoutes.test.tsx)
  - [Shell.tsx](../../frontend/src/app/Shell.tsx)
  - [styles.css](../../frontend/src/app/styles.css)
  - [theme.tsx](../../frontend/src/app/theme.tsx)
  - [requestFeedback.ts](../../frontend/src/shared/api/requestFeedback.ts)
  - [workspace.ts](../../frontend/src/shared/api/workspace.ts)
  - [workspaceUi.tsx](../../frontend/src/shared/api/workspaceUi.tsx)
  - [routes.ts](../../frontend/src/shared/routes.ts)
  - [vite.config.ts](../../frontend/vite.config.ts)
- 前端功能页面。
  - [OrganizationAdmin.tsx](../../frontend/src/features/admin/OrganizationAdmin.tsx)
  - [AnalyticsPage.tsx](../../frontend/src/features/analytics/AnalyticsPage.tsx)
  - [AnalyticsPreview.tsx](../../frontend/src/features/analytics/AnalyticsPreview.tsx)
  - [ReportCharts.tsx](../../frontend/src/features/analytics/ReportCharts.tsx)
  - [analytics.css](../../frontend/src/features/analytics/analytics.css)
  - [TicketAttachments.tsx](../../frontend/src/features/attachments/TicketAttachments.tsx)
  - [HealthPage.tsx](../../frontend/src/features/health/HealthPage.tsx)
  - [AccountPage.tsx](../../frontend/src/features/identity/AccountPage.tsx)
  - [AuthPage.tsx](../../frontend/src/features/identity/AuthPage.tsx)
  - [IdentityPages.tsx](../../frontend/src/features/identity/IdentityPages.tsx)
  - [PasswordField.tsx](../../frontend/src/features/identity/PasswordField.tsx)
  - [session.ts](../../frontend/src/features/identity/session.ts)
  - [NotificationPage.tsx](../../frontend/src/features/notifications/NotificationPage.tsx)
  - [BusinessCalendarsPage.tsx](../../frontend/src/features/sla/BusinessCalendarsPage.tsx)
  - [SlaPoliciesPage.tsx](../../frontend/src/features/sla/SlaPoliciesPage.tsx)
  - [TicketSlaPanel.tsx](../../frontend/src/features/sla/TicketSlaPanel.tsx)
  - [OrganizationPages.tsx](../../frontend/src/features/tenant/OrganizationPages.tsx)
  - [workspaceContext.ts](../../frontend/src/features/tenant/workspaceContext.ts)
  - [TicketCategoriesPage.tsx](../../frontend/src/features/tickets/TicketCategoriesPage.tsx)
  - [TicketDashboard.tsx](../../frontend/src/features/tickets/TicketDashboard.tsx)
  - [TicketDetailPage.tsx](../../frontend/src/features/tickets/TicketDetailPage.tsx)
  - [TicketFormPage.tsx](../../frontend/src/features/tickets/TicketFormPage.tsx)
  - [TicketListPage.tsx](../../frontend/src/features/tickets/TicketListPage.tsx)
  - [TicketUi.tsx](../../frontend/src/features/tickets/TicketUi.tsx)
- 前端回归工具。
  - [phase-6.mjs](../../frontend/e2e/phase-6.mjs)
  - [prepareWorkspaceRoutes.ts](../../frontend/src/test/prepareWorkspaceRoutes.ts)
  - [setup.ts](../../frontend/src/test/setup.ts)
- 项目记录。阶段 6 的验收、MySQL、并发、安全、数据库性能、后端性能、前端优化、学习总结、发布前阻断项，以及附件设计、README 和实施路线。运行记录和截图位于 Git 忽略的 `.integration/`。
