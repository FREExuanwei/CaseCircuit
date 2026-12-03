# 阶段 5 增量迁移

主 changelog 加入 `phase-5-notification.sql` 和 `phase-5-attachments.sql`。既有 27 项 changeset 保留路径、标识和校验和。H2 验证 27 → 29 升级、从空库的完整链、重复运行、原工单与旧 Outbox 数据保留。 迁移用例

新增 `notifications`，以组织、Outbox 和接收者约束唯一，并限制 Outbox 与成员属于该组织。新增 `ticket_attachments`，以租户复合外键限制工单和上传成员，随机存储键全局唯一，`AVAILABLE` 要求已有摘要、扫描时间且无待扫描或清理时点。复用已有 Outbox 状态及索引。报表复用工单提交、状态历史和时效周期索引。

MySQL 离线业务 DDL 为两条 `CREATE TABLE`。真实 MySQL 需验证约束和生成列语义、数据库锁、到期查询和分析 SQL 执行计划。阶段 6 最小权限审查应核对 `notification_outbox` 的 `SELECT,INSERT,UPDATE`，以及 `notifications`、`ticket_attachments` 各自所需的 `SELECT,INSERT,UPDATE`，按实际执行范围授予。 MySQL 9.7.2 离线 SQL · [集中待办](phase-5-acceptance.md)
