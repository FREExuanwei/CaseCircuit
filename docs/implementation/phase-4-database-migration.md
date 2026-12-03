# 阶段 4 增量迁移

新增 `phase-4.sql`，合并入口按阶段 2、3、4 顺序加载。阶段 2 的 15 项、阶段 3 的 6 项 changeset 保留原路径、ID、内容和校验和。阶段 4 向前迁移只添加 6 张表及索引、约束，保留已有组织和工单数据。

| Changeset | 数据表与关键约束 |
| --- | --- |
| `phase4-business-calendars` | `business_calendars` 保存不可变日历与冻结规则，租户、日历标识和版本唯一 |
| `phase4-business-calendar-exceptions` | `business_calendar_exceptions` 使用租户、日历、日期主键与复合外键 |
| `phase4-sla-policies` | `sla_policies` 保存生命周期与预算，生成列限定每租户每优先级至多一个活动版本 |
| `phase4-ticket-sla-cycles` | `ticket_sla_cycles` 限定每单每轮一个记录及一个开放周期，政策、工单和成员复合外键，带 UTC 时效和版本 |
| `phase4-sla-milestones` | `sla_milestones` 唯一标识周期内单指标预警和违约 |
| `phase4-notification-outbox` | `notification_outbox` 使用租户级事件唯一键与待投递索引 |

复用 `audit_logs` 及既有幂等回执。快照和事件载荷使用应用验证的 JSON 文本来兼顾两种驱动绑定，业务日期使用 `DATE`，UTC 瞬时值使用 `DATETIME(6)`。实际 MySQL 计划中仍需验证生成列、CHECK、UTC 精度、外键、事件重放、应用表级权限和热查询执行计划。

H2 验证从 15 项至 21 项再到 27 项，已有组织、已有工单及旧校验和保留，重复迁移无变更。还验证了租户复合外键和周期、策略、里程碑的唯一性。MySQL 9.7.2 离线增量的业务 DDL 仅有以上 6 条建表语句。 H2 迁移报告 · MySQL 9.7.2 增量 SQL

真实 MySQL 增量、事务及权限验证安排在阶段 6。阶段 7 进行加密备份、恢复与恢复后回归。 [实施路线](../phase-0/10-ROADMAP-AND-MILESTONES.md)
