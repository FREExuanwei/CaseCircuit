# 中文简历项目经历

**CaseCircuit｜多租户企业级工单协作平台｜个人全栈项目**

- 使用 Java 25、Spring Boot、Spring Security、MyBatis-Plus 和 React 实现工单流转、SLA、组织权限、实时通知及运营分析，设计并验证从创建工单到分派、响应、结案和重开的完整流程。
- 设计共享表多租户隔离，以用户会话、租户成员、RBAC 和对象范围逐层授权，利用 `tenant_id` 联合约束和复合外键禁止跨组织引用。在 MySQL 9.7.2 TLS 环境验证两个租户及独立角色。
- 通过 InnoDB 行锁、ETag 版本和幂等键处理并发编号、分派冲突和请求重放。使用 Transactional Outbox 保证业务数据与可靠事件的原子提交，使用持久收件箱、唯一约束和 SSE 实现通知去重及离线补领。
- 使用 Liquibase 完成 14 个增量 changeset，保留原有数据和迁移历史，实测共 29 项。分析九种生产 Mapper 的 MySQL 执行计划，按路由拆分 React 入口和运营图表。本机合成数据及客户端并发 2 的 36 次操作全部成功，读操作 P95 为 7.02–13.73 ms，Edge 首页冷加载脚本 gzip 传输量下降 59.2%。

可按版面选三条。真实数据仅来自本机合成验收。项目为求职作品，业务功能、分级验收与遗留项可在仓内核对。 [阶段 6 验收](../implementation/phase-6-acceptance.md) · [最终验收](../implementation/phase-7-acceptance.md)
