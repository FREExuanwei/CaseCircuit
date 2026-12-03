# 阶段 6 开发者技术总结

## 数据库与事务

- H2 的 MySQL 模式可运行隔离 HTTP 和迁移回归。真实 InnoDB 的二进制 UUID 外键、排序规则、锁等待、生成列及优化器行为仍要在目标数据库上观察。MySQL 应用配置要求 TLS，并为连接池设定 `READ COMMITTED` 与 UTC。逐会话验证比只查实例默认值更可靠。 [MySQL 配置](../../backend/src/main/resources/application-mysql.yml) · [UUID 类型处理器](../../backend/src/main/java/com/casecircuit/common/infrastructure/UuidBinaryTypeHandler.java)
- Liquibase 用 ID、作者、文件路径确定 changeset 身份，用记录的校验和跟踪其定义。迁移应先验证 15 条历史记录和原有数据，再按主文件顺序只执行批准的 14 条增量。MySQL DDL 与历史记录可能在不同时间提交，失败后先核对实物和历史。 [主 changelog](../../backend/src/main/resources/db/changelog/db.changelog-master.yaml) · [授权与迁移工具](../../backend/src/test/java/com/casecircuit/PhaseSixDatabase.java)
- 联合索引把等值约束列放在前面，接上范围、排序列和可稳定翻页的 ID。对照 MySQL EXPLAIN 的选用键、使用的键列、估算行数、过滤率、排序和临时表。联合索引有写入成本，应结合真实数据分布观察。 [数据库性能](phase-6-database-performance.md)
- 工单 Mapper 的 `FOR UPDATE` 让两个事务依次读取同一行并收敛编号和状态变更。乐观版本和 ETag 让持旧版本的客户端收到 412。幂等键为同请求重试提供稳定结果，带不同请求内容的重复使用返回冲突。状态、历史、SLA 和 Outbox 应作为一个业务事务提交。 [工单 Mapper](../../backend/src/main/resources/mapper/ticket/TicketMapper.xml) · [工单命令](../../backend/src/main/java/com/casecircuit/ticket/application/TicketCommands.java) · [并发验证](phase-6-concurrency-verification.md)

## 授权、安全和可靠性

- 组织成员身份、权限码和具体工单关系分别约束对象访问。列表 SQL 按租户和主体过滤，跨租户复合外键为存储层再加一层边界。授权撤销需检查已有会话和通知流。 [工单范围](../../backend/src/main/java/com/casecircuit/ticket/application/TicketAccess.java) · [通知流](../../backend/src/main/java/com/casecircuit/notification/web/NotificationStreams.java)
- Transactional Outbox 把待投递事件持久化进业务事务。投递器重新锁定和检查事件，再用租户、事件、接收者唯一键限制重复通知。SSE 是刷新提示，断线后的可见范围和已读状态由持久化收件箱恢复。 [投递实现](../../backend/src/main/java/com/casecircuit/notification/application/NotificationDelivery.java) · [通知 Mapper](../../backend/src/main/resources/mapper/notification/NotificationMapper.xml)
- 附件写入私有命名空间，授权和状态通过后才读取。扫描和下载复用已核对的同一字节快照，超时和异常保持隔离。安全回归覆盖本地文件在校验后的内容变化。正式扫描判定与存储 ACL 尚待验证。 [附件设计](attachment-security-design.md) · [安全审查](phase-6-security-audit.md)

## 性能和验收

- P95 或 P99 表示给定比例请求在该延迟内完成。小样本中尾分位常与最大值相同。应同时查看测量边界、并发、样本量及错误率。 [后端测量设计](phase-6-backend-performance.md)
- 按路由分割公共页、登录和工作台，能减少冷启动阶段下载和解析的脚本。图表按需加载并单独观察其冷启动成本。包体积与 Edge 真实传输量各自保留测量证据。 [前端优化](phase-6-frontend-optimization.md)
- 已通过的隔离回归、依赖证据、真实库测试和发布前缺口在验收记录中分别标明。 [阶段 6 验收](phase-6-acceptance.md)
