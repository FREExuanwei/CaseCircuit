# 完整工单状态机

`TicketWorkflow` 持有状态图，`TicketAccess` 叠加租户、对象、角色、分派关系、归档和重开时间窗口。`TicketCommands` 在事务内重查这些条件，并使用工单版本提交命令。客户端只提供动作、理由及适用的等待原因。

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> SUBMITTED: SUBMIT
    DRAFT --> CANCELLED: CANCEL
    SUBMITTED --> ASSIGNED: ASSIGN
    SUBMITTED --> CANCELLED: CANCEL
    ASSIGNED --> IN_PROGRESS: START
    ASSIGNED --> CANCELLED: CANCEL
    IN_PROGRESS --> PENDING: WAIT
    IN_PROGRESS --> RESOLVED: RESOLVE
    IN_PROGRESS --> CANCELLED: CANCEL
    PENDING --> IN_PROGRESS: RESUME
    PENDING --> CANCELLED: CANCEL
    RESOLVED --> CLOSED: CLOSE
    RESOLVED --> REOPENED: REOPEN
    CLOSED --> REOPENED: REOPEN
    REOPENED --> ASSIGNED: ASSIGN
    REOPENED --> CANCELLED: CANCEL
```

| 命令 | 授权与条件 | 写入效果 |
| --- | --- | --- |
| `SUBMIT` | 本人草稿、有效分类、必填字段 | 取得租户编号；有适用策略时开首轮 SLA |
| `ASSIGN` | 有分派权限、有资格的同租户 Agent | 待分派进入 `ASSIGNED`、增长版本、记录历史 |
| `TRANSFER` | 有分派权限、活动工单、新处理人与旧处理人不同、填写理由 | 结束旧分派并建立新区间，保留状态和时钟 |
| `START` | 当前处理人，有 `ticket.work` | 开始处理 |
| `WAIT` | 当前处理人，有 `ticket.work`，填写理由并选择等待类型 | 等待请求者时暂停解决。等待外部时继续计时 |
| `RESUME` | 当前处理人，有 `ticket.work` | 恢复处理，需要时重算剩余预算的截止 |
| `RESOLVE` | 当前处理人，有 `ticket.work`，填写公开解决结果 | 结算当前周期。首轮尚未响应时本次结论同时计入首次响应 |
| `CLOSE` | 本人或有管理结案权限 | 确认结案，沿用最近解决时刻和历史时效 |
| `REOPEN` | 本人或有管理重开权限，填写理由，距最近解决严格小于 168 小时 | 进入重新排队、结束旧分派、清空当前处理人并增加周期号 |
| `CANCEL` | 本人可取消草稿和首次待分派工单。已分派、处理中、等待中或重开后需管理取消权限 | 结束适用 SLA。已超时的事实保留 |

写入顺序沿用已存在的账号、租户和工单锁；分派还锁候选账号。工单、分派、状态历史、SLA、审计和幂等回执同事务提交。412 表示过期 ETag，409 表示当前状态或时间窗口冲突。相同幂等请求在当前权限复核后重放。 [正式设计](../phase-0/03-BUSINESS-WORKFLOWS.md) · [时效引擎](sla-engine-design.md)
