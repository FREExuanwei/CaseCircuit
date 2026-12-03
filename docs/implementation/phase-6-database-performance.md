# 阶段 6 数据库性能

## 查询计划与索引评估

2026-12-03，在本机 MySQL 9.7.2、运行账号 TLS 会话执行了九种生产 MyBatis 查询形态的 `EXPLAIN FORMAT=JSON`。主合成租户有 5 张已提交工单和 1 张草稿。计划中的行数是优化器估算值。此次使用普通 `EXPLAIN`，从回执的各访问节点查看索引和排序。

| 生产查询 | 小样本实际计划 | 评估 |
| --- | --- | --- |
| 工单列表和分页 | `tickets_updated`，按租户索引访问，无额外排序 | 基本分页与现有索引顺序匹配 |
| 工单历史 | `ticket_status_occurred`、`ticket_triage_occurred`，两支物化后排序 | 分支已使用联合索引。最终合并排序没有单一索引可替代 |
| SLA 到期发现 | `sla_cycles_next_check`，租户和工单用主键连接 | 截止时间范围索引按预期使用 |
| SLA 风险列表 | `uq_tickets_tenant_id` 和 `uq_sla_cycles_number`，计算风险后排序 | 动态风险条件及动态优先级排序需关注真实数据分布 |
| Outbox 到期发现 | 先用 `tenants_status`，连接 `uq_notification_outbox_tenant_id`，随后排序 | 当前样本选租户驱动。现有 `notification_outbox_available` 可服务到期扫描，需在真实基数下复核 |
| 未读计数 | `notifications_recipient_created`，再过滤未读并核对授权 | 小样本选择收件时间索引，未使用现有未读专用索引 |
| 通知列表 | `notifications_recipient_created`，各主键连接和权限复核 | 现有联合索引满足接收人和时间顺序 |
| 附件列表 | `ticket_attachments_created`，再按可见性过滤 | 复合范围和排序符合列表入口 |
| 按日期与分类的运营量 | `uq_tickets_tenant_id`，过滤后聚合 | 当前样本以租户范围访问。保留日期与分类候选索引用于数据规模增长后复盘 |

### 关键查询的现有设计

| 生产查询 | 候选索引与筛选 |
| --- | --- |
| 工单列表与分页 | `tickets_updated` 支持租户固定后按更新时间与 ID 游标前进。固定状态或处理人使用不同联合索引，验证稳定排序与回表 |
| 工单历史 | 状态和分诊分支分别以租户和工单限定。`ticket_status_occurred`、`ticket_triage_occurred` 可服务分支排序，最终 UNION 仍可能排序 |
| SLA 风险列表与到期扫描 | 列表使用当前周期和动态风险条件，表达式排序可能需要排序。到期扫描由 `sla_cycles_next_check` 从截止时间开始 |
| Outbox 到期领取 | `notification_outbox_available` 先匹配 `status`，再按 `available_at, id` 扫描 |
| 通知列表及未读数 | `notifications_recipient_created` 和 `notifications_recipient_read` 分别支持时间序与未读条件。计划还要核对可见性子查询的访问成本 |
| 附件列表 | `ticket_attachments_created` 在租户与工单等值约束后匹配列表时间顺序；管理者和上传人的可见性条件不同 |
| 运营分析 | `tickets_submitted` 按租户和提交时段过滤；有分类时对照 `tickets_category_submitted`，总体耗时还取决于聚合及相关联表 |

查询计划有个别排序和偏离候选索引的选择。当前样本不足以支持额外索引的写入成本，因此保留现有索引，没有索引变更前后实测。报告保留完整 JSON，包括访问路径、各节点估算行数和过滤条件。共享实例上未运行 `EXPLAIN ANALYZE` 或大样本压测。 · [真实查询启动器](../../backend/src/test/java/com/casecircuit/PhaseSixBrowserApplication.java)
