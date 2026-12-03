# CaseCircuit 阶段 4 验收

**验收日期**　2026-12-02（Asia/Shanghai）。阶段 4 交付完整工作流、工作日历、版本化 SLA 策略、周期计时、风险查询和后台超时检测。真实 MySQL 无连接或操作，本报告记录隔离验收。 [实施路线](../phase-0/10-ROADMAP-AND-MILESTONES.md)

## 功能与边界

- 9 个状态与 16 条转换按正式状态图实现。等待请求者时暂停解决，等待外部继续计时。恢复、解决、关闭、取消和 168 小时窗口内重开均检查对象授权、状态、版本及必要条件。重开清空当前处理人并保留旧周期。 [状态机](workflow-state-machine.md)
- 管理员可发布工作日历、例外日期和 SLA 策略版本并停用策略。正常业务从首次提交或重开选择并固定时效规则。通过 UTC 时间窗计算工作预算，以首次公开回复或解决结果记录首次响应。 [时效引擎](sla-engine-design.md) · [日历设计](business-calendar-design.md)
- 到期任务在有界批次中重检和补偿，使用幂等约束写里程碑、最小化审计及 Outbox。事务并发、失败回滚以及退避由隔离用例验证。 [调度可靠性](sla-scheduler-reliability.md)
- 前端提供日历与策略管理、明确的发布确认、工单时效、历史周期以及服务端风险筛选和排序。工作台按当前授权显示风险计数。共享主包 699.11 kB，gzip 227.63 kB，保留 Vite 500 kB 提醒，集中优化安排在阶段 6。

## 新增与修改文件

| 部分 | 文件 |
| --- | --- |
| SLA 领域与应用 | `sla/domain/WorkCalendar.java`、`sla/application/{SlaManagement,SlaQueries,TicketSla,SlaScheduler,SlaScheduledTask}.java` |
| API 与数据 | `sla/web/SlaController.java`、`sla/persistence/SlaMapper.java`、`mapper/sla/SlaMapper.xml`、`db/changelog/phase-4.sql`；更新主 changelog 和工单 mapper/query DTO |
| 工单与组织 | 更新 `TicketWorkflow`、`TicketAccess`、`TicketCommands`、`TicketQueries`、`TicketViews`、`TicketController`、`Organizations` 和 `AuditTrail` |
| SPA | 新增 `frontend/src/features/sla/`，更新租户导航、工作台、工单详情、列表、API 及样式。保留按路由拆包 |
| 测试与浏览器 | 新增 `WorkCalendarTest`、`PhaseFourMigrationTest`、`PhaseFourHttpTest`、`SlaEngineTest`、`PhaseFourBrowserApplication` 和 `frontend/e2e/phase-4.mjs`；扩展状态图、工单路由测试和浏览器命令 |
| 文档 | 新增本报告、状态机、时效引擎、日历、调度、迁移、安全及开发者技术总结，更新根 README、实施路线和阶段 3 的数据库验收安排 |

## 执行结果

| 验收 | 实际结果 |
| --- | --- |
| Maven 后端与打包 | 47 项通过，0 失败、0 错误、0 跳过。包含阶段 1–3 回归、日历时区与 DST、SLA 版本、调级、精确边界、调度、事务和安全用例。生成 `backend/target/casecircuit-api-0.2.0.jar`。 |
| 前端测试与生产构建 | Vitest 27 项通过。TypeScript 检查和 Vite 生产构建成功。日历、策略和工单页面按路由拆分。 |
| 阶段 4 Edge 端到端 | Edge 158.0.4370.45 启动实际 Spring Boot 和隔离 H2，8 个检查点通过。覆盖配置发布、首次响应、两类等待、暂停余量、恢复重算、临近超时、超时、结案重开、保留旧结果、旧 ETag、网络重试、跨租户拒绝和主题持久化。桌面、900px 平板和 390px 移动端通过剧本。 |
| 既有 Edge 回归 | 阶段 2 的 7 个检查点和阶段 3 的 8 个检查点均使用本轮构建重新通过。 |
| 数据库迁移 | H2 15 → 21 → 27 项升级通过，旧数据和校验和保留，第二次迁移无新变更。核验复合外键、唯一约束、版本及事件持久化。六条新增建表语句已离线生成并静态审查。 [迁移与离线 SQL](phase-4-database-migration.md) |
| 多租户安全 | 验证普通请求者管理拒绝、跨租户策略和日历引用、工单 SLA 和审计隔离、已撤销范围拒绝、乐观锁及幂等回滚。 [安全核验](phase-4-security-verification.md) |
| 真实 MySQL 9.7.2 | 阶段 6 待验迁移、方言、数据完整性、InnoDB 多连接竞争、租户隔离、权限和性能执行计划。阶段 4 未连接实例。 |
| 真实加密备份及恢复 | 阶段 7 待验，保留历史实际状态。 [备份与恢复记录](mysql-9.7.2-backup-recovery.md) |

## 截图与安全检查

-
-
-
-

时间推进通过测试进程标准输入，生产包中无该启动器或可调时钟。浏览器应用请求日志记录外部请求来源为 0。只读扫描了 108 个生产源码与配置文件、4 份本轮日志，凭据规则匹配为 0；核验 `.integration`、环境文件和日志的忽略规则。操作范围为本项目，没有真实 MySQL、其他项目、Windows 配置或发布操作。 [安全检查范围](phase-4-security-verification.md)

## 阶段 5 建议

从现有 SLA Outbox 的事件键、可见性和收件人快照接入通知消费者。消费与读取分别复核当前成员和工单权限，确保存量重投只产生一条通知。在明确文件边界和审计要求后接入附件。运营分析从已验证的周期和里程碑汇总，保留正式分母与时间范围口径。

[开发者技术总结](phase-4-developer-notes.md)
