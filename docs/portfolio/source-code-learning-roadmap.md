# 源码学习路线

每次选一条业务请求，在浏览器网络面板、Controller、应用服务、Mapper XML、表定义和测试间往返。先预测结果，再用隔离测试验证。源文件路径以项目根为准。

| 单元 | 阅读文件与调用链 | 必须理解和自练 | 面试问题 |
| --- | --- | --- | --- |
| 1. 启动和架构 | `CaseCircuitApplication` → `application.yml` / `application-mysql.yml` → `HealthController`。对照 `backend/pom.xml` 和 `frontend/package.json` | 区分默认健康模式、隔离测试和真实库。练习在本机不同端口访问 readiness 与 liveness | 为什么健康成功无法证明数据库恢复成功？ |
| 2. 请求链 | `frontend/src/shared/api/client.ts` → `TicketController` → `TicketQueries` → `TicketMapper.xml`。阅读 `TicketHttpTest` | 从一次 GET 看请求 ID、分页与 Problem Details。练习追踪游标错误 | 为什么返回游标而非任意 SQL offset？ |
| 3. 身份会话 | `SecurityConfiguration` → `IdentityController` → `IdentityService.login` → `UserMapper.xml` | 解释 Argon2、会话 ID、CSRF 和 Cookie，练习用隔离浏览器检查退出后 API 响应 | HttpOnly 和 CSRF 分别解决什么？ |
| 4. 租户和 RBAC | `TenantWebConfiguration` → `TenantContext` → `Organizations.assign` → `RoleMapper.xml` / `TicketAccess` | 对比组织级角色和对象访问。练习添加一位合成请求者并验证无权浏览队列 | 为什么有 tenantId 参数仍需要成员核验？ |
| 5. DDL 和 MyBatis | `PhaseTwoConfiguration` → `UuidBinaryTypeHandler` → `db.changelog-master.yaml` / 各阶段 SQL。看 `PhaseSixDatabaseTest` | 对比 BINARY(16)、UUID 字符串和复合外键。练习画出 `ticket_comments` 的 FK | Liquibase 如何识别已运行 changeset？ |
| 6. 状态机 | `TicketWorkflow.next` → `TicketCommands.transition` → `TicketMapper.updateTransition` / 历史记录。看 `TicketWorkflowTest` | 核对 9 种状态和 16 条边。练习加入一条非法转换测试 | 为什么重开要新建周期？ |
| 7. 事务和幂等 | `TicketWriteContext` → `TicketCommands.assign` → `TicketMapper.lock` 与版本条件 → 幂等收据。看真实阶段 6 并发证据 | 对比 409、412 与重放，练习在两个会话提交同一 ETag | 为什么同时需要数据库行锁和 HTTP 版本？ |
| 8. SLA | `SlaManagement.publishPolicy` → `WorkCalendar` → `TicketSla` → `SlaMapper.xml`。看 `SlaEngineTest` | 按工作秒计算响应和解决，练习用虚拟时钟跨休息日推进 | 等待请求者与等待外部的计时区别？ |
| 9. 定时任务与 Outbox | `SlaScheduler.runOnce` → `TicketSla.settleScheduled` → `NotificationEvents` → `NotificationDelivery.runOnce` | 分享锁顺序、候选重查与事务回滚。查看测试进程的 SQL 后屏障，练习先预测重复扫描结果 | 为什么发送前必须重新读取候选？ |
| 10. SSE | `NotificationController` → `NotificationStreams` → `NotificationInbox` / `NotificationMapper.xml` → 前端通知页 | 查起始状态、断线回源、可见性和资源释放。练习离线再连 | 持久通知与 SSE 事件的可靠性边界？ |
| 11. 附件 | `AttachmentController` → `AttachmentAvailability` / `AttachmentService` → `AttachmentStorage` / `AttachmentScanRunner` | 解释私有目录、哈希、可信扫描和默认禁用。只在隔离测试检查合成文件 | 为什么 MIME 或扩展名检查无法替代扫描？ |
| 12. 数据分析 | `AnalyticsController` → `AnalyticsMapper.xml`，对照 `phase-6-database-performance.md` 和 `AnalyticsHttpTest` | 核对租户日期边界、统计分母、索引和以 JSON 输出的估算行数 | 为什么有候选索引时优化器会选择别的键？ |
| 13. React 组织 | `App.tsx` → `Shell.tsx` / `session.ts` → `TicketListPage.tsx` / `ReportCharts.tsx`，查看 `PhaseThreeRoutes.test.tsx` | 练习修改路由加载及筛选参数，测 390px 和深浅色，确认图表按数据延迟加载 | 缓存键为何必须包含当前租户？ |
| 14. 测试和运维 | `backend/src/test`、`frontend/e2e`、`deploy`、阶段 7 回执和运维手册 | 分开理解打包、隔离回归、真实验证和恢复。练习写一个只读部署验收探针 | 为什么加密与哈希通过后还需要独立库恢复？ |

Java 类均在 `backend/src/main/java/com/casecircuit` 的对应模块，Mapper XML 位于 `backend/src/main/resources/mapper`。建议短周期按业务场景重复阅读。 [整体架构](../implementation/current-architecture.md) · [阶段 6 技术细读](../implementation/phase-6-developer-notes.md) · [阶段 7 开发者笔记](../implementation/phase-7-developer-notes.md)
