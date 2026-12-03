# 阶段 6 事务与并发核验

## 已取得的证据

后端全量回归通过 64 项，数据库型单测使用隔离 H2。阶段 2 的 MySQL 实测覆盖身份、成员、RBAC、复合外键、邀请竞争和幂等重放。阶段 6 使用新增迁移后的 MySQL 9.7.2 和运行账号，完成下表七组范围内的本机验证。 [阶段 2 记录](mysql-9.7.2-integration.md)

| 场景 | 阶段 6 真实库结果 |
| --- | --- |
| 同租户并发提交 | 两个客户端请求并发提交两个草稿，实际两个编号均存在且不同 |
| 同一工单并发分派 | 两路请求持有同一个 ETag，实际 HTTP 200 和 412 各一次，分派与该动作历史各一条 |
| 幂等重放 | 相同键和内容返回原工单，相同键和不同内容返回 HTTP 409 |
| SLA 与工单状态 | 读取等待请求者前后的周期暂停和恢复，核对解决、结案及重开形成两个周期 |
| Outbox 写入失败 | 测试启动器只对指定合成工单，在实际 Mapper 写入后触发一次异常。重新读取版本、编号、状态、历史和 SLA，核对业务事务整体回滚 |
| Outbox 竞争及重复投递 | 两个线程在首轮各发现 2 个候选，第二轮均为 0。实际收件仅有一条相应类型的分派通知 |
| 跨租户复合外键 | 在始终回滚的事务里使用蓝方的有效成员尝试关联北方工单，MySQL 对 `fk_ticket_comments_ticket` 返回 SQLSTATE 23000 和 1452 |

运行账号 TLS、`READ COMMITTED`、UTC 与 Connector/J 版本由实际连接回执确认。工单命令先锁工单行再核对版本，Outbox 持有行锁后复核事件状态。过期 ETag 与幂等冲突均以应用返回码为证。 [测试启动器](../../backend/src/test/java/com/casecircuit/PhaseSixBrowserApplication.java) · [Edge 驱动](../../frontend/e2e/phase-6.mjs) · [工单命令](../../backend/src/main/java/com/casecircuit/ticket/application/TicketCommands.java) · [通知投递](../../backend/src/main/java/com/casecircuit/notification/application/NotificationDelivery.java)

定时任务与人工操作的精确竞争、真实进程重启后的补偿、多实例故障切换和死锁压力仍待独立实测。本机浏览器场景关闭了自动任务，验证了有积压时的手动追赶与 SSE 客户端离线后的恢复。
