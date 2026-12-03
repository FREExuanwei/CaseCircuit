# CaseCircuit 阶段 3 验收

**更新日期**　2026-12-01（Asia/Shanghai）。本阶段交付基础工单闭环。实际 MySQL 9.7.2 的增量迁移及应用集成待专项授权。阶段 2 的真实库验收保留为既有基线，数据库备份恢复延期至阶段 7。 [真实库操作申请](ticket-database-migration.md) · [阶段 2 备份与恢复状态](mysql-9.7.2-backup-recovery.md)

**2026-12-02 实施决定**　阶段 3 至阶段 5 的真实 MySQL 迁移、集成及并发验收集中安排在阶段 6。下表保留阶段 3 的实际执行记录。 [实施路线](../phase-0/10-ROADMAP-AND-MILESTONES.md)

## 功能与交付范围

- 组织工作台展示待处理事项、已提交、分派给我的工单及最近工单，由 API 按当前租户和权限返回真实数量。连接诊断功能保留独立入口。
- 请求者可新建或编辑草稿、提交和跟踪本人请求。队列支持关键词、状态、优先级、分类、处理人、创建时间、排序及服务端游标分页。
- 调度员可归类、调整优先级、分派或转交。处理者可开始处理并提交结果。请求者可查看公开回复、历史和结案。内部备注按规则过滤。组织管理提供分类管理。
- 工单有独立强 ETag，控制并发版本和重复提交。分派、编号与历史使用事务和数据库约束。越界资源统一从服务端隔离。 [领域设计](ticket-domain-design.md) · [API 清单](ticket-api-implementation.md) · [安全核验](ticket-security-verification.md)

## 文件清单

| 部分 | 新增或修改 |
| --- | --- |
| 数据库 | 新增 `backend/src/main/resources/db/changelog/db.changelog-master.yaml`、`phase-3.sql`，调整 `application.yml` 的 changelog 入口。阶段 2 原文件内容与路径保留。 |
| 工单后端 | 新增 `ticket/domain/TicketWorkflow.java`，`ticket/application/` 内的访问判断、读写服务、目录、验证和 DTO，`ticket/persistence/TicketMapper.java`、`ticket/web/TicketController.java`，以及 `mapper/ticket/TicketMapper.xml`。 |
| 成员治理 | 在 `Organizations.java` 和 `PlatformService.java` 接入活跃工单检查，复用现有账号、租户锁和权限边界。 |
| 前端 | 新增 `frontend/src/features/tickets/` 工作台、列表、表单、详情、分类及 API 封装。更新 `App.tsx`、`Shell.tsx`、样式与浏览器验收命令。 |
| 测试 | 新增 `PhaseThreeHttpTest.java`、`PhaseThreeMigrationTest.java`、`TicketWorkflowTest.java`、`PhaseThreeRoutes.test.tsx` 和 `frontend/e2e/phase-3.mjs`。 |
| 文档 | 新增阶段 3 验收、工单领域、API、迁移及安全文档。更新根 `README.md`、路线文档、阶段 2 验收和备份恢复记录。 |

## 执行证据

| 检查 | 结果 |
| --- | --- |
| Maven 回归与打包 | 30 项通过，0 失败、0 错误、0 跳过。包括阶段 1、阶段 2 回归及工单迁移、HTTP 与状态图。打包产物 `backend/target/casecircuit-api-0.2.0.jar`。 |
| H2 增量迁移 | 15 项历史校验保持不变，6 项增量执行，重复运行无变更。真实数据库兼容 SQL 已离线生成。 MySQL 9.7.2 增量 SQL |
| 工单 API 和安全 | 6 个 HTTP 集成用例通过。覆盖分页、筛选、同号跨组织、分派和转交、历史及分类、过期版本、并发编号和分派、幂等评论、跨租户复合外键及事务回滚。 HTTP 测试回执 |
| 前端测试、类型和生产构建 | Vitest 21 项通过，其中阶段 3 新增 9 项。TypeScript 和 Vite 构建通过。工作台、列表、表单、详情、分类均按路由懒加载。共享主包 697.98 kB，gzip 227.26 kB，保留 500 kB 体积提醒。 |
| 阶段 2 Edge 回归 | 7 个既有检查点通过。 |
| 阶段 3 Edge | Edge 158.0.4370.45 使用隔离 H2 和真实 Spring Boot API。8 个检查点通过，包括桌面与 390px 手机视口、草稿到结案、公开回复/内部备注、查询筛选、跨租户拒绝和网络故障重试。H2 数据在浏览器刷新后可读取。 |
| 真实 MySQL 9.7.2 | 阶段 3 迁移、运行授权调整和工单集成待批准，未操作实例。离线 SQL 和 H2 证据用于当前阶段代码验证。 |

## 浏览器截图

-
-
-

## 待完成

真实 MySQL 9.7.2 的迁移、应用最小权限和工单闭环仍待授权验证。高级状态流转、SLA、附件与真实数据库备份恢复沿用约定的后续阶段，当前均无通过结论。前端共享主包仍有体积提醒。

## 阶段 4 建议

按批准的状态图实现 `WAIT`、`RESUME` 和 `REOPEN`，增加等待类别、168 小时重开窗口、解决周期和 SLA，扩展并发测试到真实 InnoDB 多连接。保持现有版本、可见范围和幂等契约，再细化组织级锁的争用。 [阶段 0 工作流](../phase-0/03-BUSINESS-WORKFLOWS.md)
