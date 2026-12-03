# 阶段 6 MySQL 增量迁移与权限验收

目标为已创建的 `127.0.0.1:3306/casecircuit_test`，使用 MySQL 9.7.2、Connector/J 26.10.0、Liquibase 5.0.4。两个已有专用账号通过 TLS 连接，并核对有效角色、连接身份、UTC 会话时区和 `READ COMMITTED` 隔离级别。凭据仅经本机进程输入。 [执行程序](../../backend/src/test/java/com/casecircuit/PhaseSixDatabase.java)

## 执行关口

1. 核验原始建库和迁移回执，比较 MySQL 上 15 项迁移的 ID、作者、路径、顺序和校验和，确认现有 14 张表与原始表定义匹配，核对两账号原有授权和 Liquibase 锁状态。
2. 校对五份 SQL 源文件的 SHA-256，按主 changelog 顺序核对 14 条新增 `CREATE TABLE` 语句。读取原有业务表的行数和整体摘要，行摘要由数据库计算，回执只保存表级结果。
3. Liquibase 按 **15 → 21 → 27 → 29** 执行。每组完成后核对表清单、历史、原有业务数据和表定义，并检查新表的复合外键、约束、索引列、生成列及 `DATETIME(6)`。成功完成后运行 `validate` 和一次空操作复跑。执行失败时保留已完成的回执和库状态，先核对实际 DDL 与迁移历史。
4. 完成增量后，维护账号在原生隐藏认证提示中验证目标并逐表应用审核过的授权。运行账号重新认证，核对实际授权并验证两个 Liquibase 历史表读取均被拒绝。

## 运行账号权限增量

| 表 | 本期新增权限 |
| --- | --- |
| `tenant_ticket_counters` | `SELECT, UPDATE`，复用原有 `INSERT` |
| `ticket_comments`、`ticket_status_histories`、`ticket_triage_histories`、`business_calendars`、`business_calendar_exceptions`、`sla_milestones` | `SELECT, INSERT` |
| `ticket_categories`、`tickets`、`ticket_assignments`、`sla_policies`、`ticket_sla_cycles`、`notification_outbox`、`notifications`、`ticket_attachments` | `SELECT, INSERT, UPDATE` |

每条授权限于 `casecircuit_test` 中的一张表和已有运行账号。迁移账号复用原有单库权限。加密备份、恢复演练及恢复后回归仍按项目路线安排在阶段 7。 [阶段 5 数据库迁移](phase-5-database-migration.md)

## 验证记录

2026-12-03，本机既有 `MySQL` Windows 服务从停止状态在授权内启动一次。Windows 服务 已验证进程 对应 3306 的 `mysqld.exe` 监听进程 已验证进程。SQL 会话核对目标为 `127.0.0.1:3306/casecircuit_test`，服务器版本 9.7.2，两个专用账号通过 Connector/J 26.10.0，维护会话使用原生 MySQL 客户端。三者均协商 `TLS_AES_128_GCM_SHA256`。

| 验收 | 结果 |
| --- | --- |
| 归属、基线与非破坏性核对 | 通过。采用原建库回执和现有 15 项 Liquibase 历史 |
| 阶段 3、4、5 顺序迁移 | 通过。历史数量依次为 15、21、27、29，增量 14 项，迁移后总表数 28 |
| 原历史、结构和业务数据 | 通过。原 15 项历史序列、已有表定义和数据指纹保持一致。新表外键、约束、索引列和时间精度按元数据复核 |
| Liquibase `validate` 与复跑 | 通过。复跑产生零变更。以上结论覆盖本机实际组合 |
| 迁移与应用账号 | 通过。复用两个专用账号，迁移账号原授权一致。15 条应用表级增量授权完成，核对未出现额外授权，运行账号读取两张 Liquibase 历史表均被拒绝 |
| 凭据与边界 | 本机隐藏输入，维护密码由原生命令行提示接收。全部授权限于指定库和既有运行账号，未创建库或账号，未执行备份、恢复和服务配置变更 |

 · [离线审查测试](../../backend/src/test/java/com/casecircuit/PhaseSixDatabaseTest.java)

Spring Boot 随后通过既有运行账号连接同一目标。实际会话为 `READ COMMITTED`、`+00:00`，并记录 Connector/J 版本和 TLS 密码套件。Edge 业务链路及该账号的九项查询计划均通过采集。并发专项的实测范围与剩余未执行项分开记录。 · [并发专项](phase-6-concurrency-verification.md)
