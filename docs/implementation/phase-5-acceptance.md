# CaseCircuit 阶段 5 验收

**日期**　2026-12-02（Asia/Shanghai）。阶段 5 交付可靠通知、SSE、私有附件和运营分析。测试使用合成数据和独立 H2。阶段 3–5 的真实 MySQL 验收保留在阶段 6，正式备份与恢复保留在阶段 7。

## 功能与文件清单

| 部分 | 实际实现与位置 |
| --- | --- |
| 通知与 Outbox | `backend/src/main/java/com/casecircuit/notification/` 与 `mapper/notification/`，接入工单命令、既有 SLA 事件，提供持久收件、未读数、游标、已读写入及失败重试 |
| SSE | 通知模块建立会话、组织和用户绑定，推送无正文的变化提示，前端按组织打开、关闭和重连 |
| 附件 | `backend/src/main/java/com/casecircuit/attachment/`、`mapper/attachment/`、`AttachmentGate.java`，提供私有暂存、格式验证、扫描状态、权限与下载 |
| 运营分析 | `backend/src/main/java/com/casecircuit/analytics/`、`mapper/analytics/AnalyticsMapper.xml`，提供租户汇总、自然日趋势、SLA 样本及工作量 |
| 前端 | `frontend/src/features/{notifications,attachments,analytics}/`，更新导航、工单工作台和详情，按路由拆分分析与图表 |
| 迁移和测试 | 新增两个阶段 5 changeset，沿用主 changelog；新增运营 HTTP、通知 HTTP/SSE、附件及迁移测试和 `frontend/e2e/phase-5.mjs` |
| 文档 | 更新 README。新增本报告、通知 Outbox、SSE、附件、指标、迁移、安全及开发者文档 |

## 设计约束与当前限制

通知用事务 Outbox 实现可重试投递，数据库唯一约束确保收件效果幂等。SSE 只提示变更，通知中心在刷新及重连后重新查询持久记录。附件正式扫描适配器尚不可用，未获可信通过结果的文件禁止下载。前端使用既有 Ant Design、React 与 ECharts。 [通知](notification-outbox-design.md) · [SSE](sse-notification-design.md) · [附件](attachment-security-design.md) · [运营口径](analytics-metric-definitions.md)

## 执行证据

| 检查 | 实际结果 |
| --- | --- |
| 后端和构建 | 58 项 Maven 测试通过，0 失败、0 错误、0 跳过。Spring Boot 打包成功。投递测试包含并发去重、多收件人失败回滚、重试上限和撤权或退出后的 SSE 关闭。 |
| 前端和构建 | 33 项 Vitest 测试通过，TypeScript 检查和 Vite 生产构建成功。无新增依赖。共享入口 713.32 kB，gzip 232.14 kB；ECharts 路由图表包 546.28 kB，gzip 186.04 kB。两个 500 kB 体积提示留待阶段 6。 |
| 迁移 | H2 27 → 29、从空库迁移、旧数据保留和重复执行均通过。阶段 2–4 源 SQL 哈希保持一致，离线 MySQL 增量含两条业务建表语句。 [迁移记录](phase-5-database-migration.md) |
| Edge 阶段 5 | 本机 Edge 158.0.4370.45、真实 Spring Boot HTTP 回环及隔离 H2 的 6 个检查点通过。覆盖独立会话通知、断线补偿、已读持久化、附件扫描状态、内容完整性和隔离、日历时区口径下的 KPI、重开、展开趋势图和主题切换。 |
| 既有 Edge 回归 | 阶段 2 的 7 个、阶段 3 的 8 个和阶段 4 的 8 个检查点用最终构建重新通过。 |
| 安全与运行边界 | 检查 145 个生产源码和配置文件、4 份本轮日志。限定凭据特征匹配为 0，页面外部请求来源为 0。验证 `.integration`、`.runtime`、环境文件和日志忽略规则，生产 JAR 不含合成扫描器或浏览器测试启动器。未连接真实 MySQL 或修改系统配置。 [核验范围](phase-5-security-verification.md) |

## 截图

-
-
-

## 阶段 6 集中待验

- 经授权核验 MySQL 9.7.2、TLS、资源归属和最小权限。顺序应用阶段 3 的工单、阶段 4 的 SLA、阶段 5 的通知及附件增量，核对原有历史与数据保留。
- 验证 InnoDB 编号和分派、ETag 冲突、状态和审计回滚、SLA 后台补偿、Outbox 多连接领取及多接收者失败重试、附件配额与状态竞争。验证复合外键、唯一约束、日期与时区精度、迁移和运行账号的最小表级权限。
- 用真实 MySQL 验证组织隔离、会话和 SSE 权限变更、附件状态与扫描适配器、报表精度及规模下查询计划。记录负载结果、运行指标与前端共享包优化。
- 附件的磁盘耗尽和进程崩溃恢复还需独立故障演练。本轮验证了隔离状态、文件完整性、合成扫描拒绝、路径校验与暂存清理。

## 阶段 7 待办

部署与运维配置、正式扫描环境与私有存储权限检查、真实加密备份、文件完整性、恢复演练及恢复后回归均留在阶段 7。公开发布及作品集整理按届时的明确授权执行。 [既有备份状态](mysql-9.7.2-backup-recovery.md)

[数据库迁移](phase-5-database-migration.md) · [安全检查](phase-5-security-verification.md) · [开发者技术总结](phase-5-developer-notes.md)
