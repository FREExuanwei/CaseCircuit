# 阶段 3 工单迁移

**2026-12-02 实施决定**　真实 MySQL 阶段 3 增量与后续批次统一安排在阶段 6。下列原专项申请和执行记录作为历史保留。 [实施路线](../phase-0/10-ROADMAP-AND-MILESTONES.md)

阶段 3 通过 `db/changelog/db.changelog-master.yaml` 依次加载原有 `phase-2.sql` 和新增 `phase-3.sql`。历史 changeset 文件保持原路径及内容，现有组织与编号游标继续使用。阶段 2 `phase-2.sql` 的 SHA-256 为 `9a47b3673236b7f0fc78c5d0556dfbf08238873359394d578617b48d313c7824`。 [阶段 2 迁移实测](mysql-9.7.2-integration.md)

| Changeset | 新表 | 数据约束 |
| --- | --- | --- |
| `phase3-ticket-categories` | `ticket_categories` | 租户内分类码唯一，停用保留历史引用 |
| `phase3-tickets` | `tickets` | `tenant_id, number` 唯一，提交分配编号，申请人、处理人和分类使用复合外键 |
| `phase3-ticket-assignments` | `ticket_assignments` | 工单及成员复合外键，生成列保证每个工单最多一个开放分派区间 |
| `phase3-ticket-status-histories` | `ticket_status_histories` | 工单版本内状态记录唯一，保存动作、状态、操作者、周期和理由可见性 |
| `phase3-ticket-triage-histories` | `ticket_triage_histories` | 原分类与新分类限定同租户，保存版本、优先级和理由 |
| `phase3-ticket-comments` | `ticket_comments` | 评论与作者、工单双重复合外键，可见性枚举以及按可见性的分页索引 |

新增对象使用 InnoDB。工单列表索引以 `tenant_id` 为首列，分别覆盖请求者、处理者、分类、状态、优先级和时间。分页以时间加 UUID 打破平局。现有 `tenant_ticket_counters` 编号游标由提交事务递增。新迁移只创建表、约束和索引，无回填、历史 changeset 变更或实例配置修改。分类由有权限的组织用户从界面创建。向前迁移无需执行回滚语句。

## 真实数据库操作申请

目标仅为此前已验证的 Windows `MySQL` 服务及 `127.0.0.1:3306/casecircuit_test`。若服务已运行，保持运行状态。若已停止，仅在明确批准启动后核对服务身份、二进制和监听端口，再启动一次。任何连接使用 TLS，核验实际版本 9.7.2、加密密码套件、登录账号、目标库归属、已有 15 项 changeset 的 ID 和 checksum 以及 6 个新增对象的名称未占用。

使用既有 `casecircuit_test_migrator@127.0.0.1`，在真实库执行上述 6 个增量 changeset。使用既有授权管理员对 `casecircuit_test_runtime@127.0.0.1` 附加以下表级权限，再核对账号有效授权。已有 `tenant_ticket_counters` 的 `INSERT` 保留。应用账号继续在 127.0.0.1 通过 TLS 连接。

| 表 | 增加的运行权限 |
| --- | --- |
| `ticket_categories`、`tickets`、`ticket_assignments` | `SELECT, INSERT, UPDATE` |
| `ticket_status_histories`、`ticket_triage_histories`、`ticket_comments` | `SELECT, INSERT` |
| `tenant_ticket_counters` | `SELECT, UPDATE` |

真实测试使用新建的两个合成组织和隔离的 `example.test` 应用业务账号，记录工单、评论、分派和历史结果。保留测试样本与验证证据。数据库账号继续使用现有迁移及运行账号，凭据在本机隐藏提示输入。

InnoDB 的 DDL 以各 changeset 为范围执行。如果版本、迁移历史、库归属、授权或表名不符合预检，或迁移执行失败，立即停止，记录已执行 changeset、待执行 changeset 及错误编号。保留现场和数据，根据具体失败另行审查增量修复。阶段 3 不执行回滚删表、清除 checksum、禁用外键、删除重建库或恢复演练。

## 已执行的验证

H2 先应用阶段 2 再应用合并入口。六项新增 changeset 成功，历史 ID、文件路径和校验和保持原样，第二次迁移无变更。另通过 Liquibase 的 MySQL 9.7.2 离线模式生成只含六条 `CREATE TABLE` 的增量 SQL，核对无旧对象变更、用户变更或删除语句。 迁移用例回执 · MySQL 增量 SQL

**执行状态**　真实库迁移、授权与阶段 3 集成待专项批准。 [阶段 3 验收](phase-3-acceptance.md)
