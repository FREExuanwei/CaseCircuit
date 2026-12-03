# 阶段 2 RBAC 核验

平台管理员由受控账户属性统一授予五项平台治理权限。每个组织初始化 Tenant Owner、Tenant Admin、Dispatcher、Agent、Requester 五个内置角色。组织创建者同时获得所有者和基础 Requester 角色。成员通过组织内角色的权限并集获得能力，平台身份本身无法读取任何组织的成员、邀请或职能数据。

Owner 可委派 Tenant Admin、Dispatcher、Agent；Tenant Admin 只可管理层级较低的非自身成员。Owner 角色通过同组织、有效账号和有效成员校验下的一次事务转让。平台启停、成员启停、邀请、角色和所有权变更均写入相应作用域的审计。应用在每次请求重读权限，角色撤销和停用对已有会话的下一次请求生效。

## 36 个正式权限码

| 权限码 | 阶段 2 状态 |
| --- | --- |
| `platform.users.read` | 平台账户分页 |
| `platform.users.manage` | 平台账户启停、账号版本撤销 |
| `platform.tenants.read` | 平台组织元数据分页 |
| `platform.tenants.manage` | 平台组织启停 |
| `platform.audit.read` | 平台治理审计 |
| `tenant.read` | 组织详情和本人权限 |
| `tenant.manage` | 名称和报告时区修改 |
| `tenant.owner.transfer` | 同租户有效成员原子转让 |
| `members.read` | 租户成员目录 |
| `members.manage` | 成员启停、创建与撤回邀请 |
| `roles.read` | 角色和权限目录 |
| `roles.assign` | 内置角色分配与撤销 |
| `category.read` | 已入词典和内置角色授权。阶段 3接入查看启用类别。 |
| `category.manage` | 已入词典和内置角色授权。阶段 3接入创建、改名、停用或恢复类别。 |
| `ticket.assignee.read` | 已入词典和内置角色授权。阶段 3接入可分派人员列表。 |
| `ticket.create` | 已入词典和内置角色授权。阶段 3接入创建草稿。 |
| `ticket.draft.edit` | 已入词典和内置角色授权。阶段 3接入编辑和提交草稿。 |
| `ticket.read.self` | 已入词典和内置角色授权。阶段 3接入本人详情和时间线。 |
| `ticket.read.assigned` | 已入词典和内置角色授权。阶段 3接入已分派详情。 |
| `ticket.read.tenant` | 已入词典和内置角色授权。阶段 3接入队列与租户详情。 |
| `ticket.triage` | 已入词典和内置角色授权。阶段 3接入归类、调优先级。 |
| `ticket.assign` | 已入词典和内置角色授权。阶段 3接入分派与转交。 |
| `ticket.work` | 已入词典和内置角色授权。阶段 3接入开始、等待、恢复、解决。 |
| `ticket.cancel.self` | 已入词典和内置角色授权。阶段 3接入自助取消。 |
| `ticket.cancel.manage` | 已入词典和内置角色授权。阶段 3接入调度取消。 |
| `ticket.finish.self` | 已入词典和内置角色授权。阶段 3接入关闭和重开。 |
| `ticket.finish.manage` | 已入词典和内置角色授权。阶段 3接入管理关闭和重开。 |
| `ticket.comment.public` | 已入词典和内置角色授权。阶段 3接入公开评论。 |
| `ticket.comment.internal` | 已入词典和内置角色授权。阶段 3接入内部备注和阅读。 |
| `ticket.attachment.read` | 已入词典和内置角色授权。阶段 5接入下载和读元数据。 |
| `ticket.attachment.write` | 已入词典和内置角色授权。阶段 5接入上传。 |
| `notification.self` | 已入词典和内置角色授权。阶段 5接入自己的消息、读状态。 |
| `sla.read` | 已入词典和内置角色授权。阶段 4接入工单时效视图。 |
| `sla.manage` | 已入词典和内置角色授权。阶段 4接入日历与 SLA 策略版本。 |
| `analytics.read` | 已入词典和内置角色授权。阶段 5接入组织运营统计。 |
| `audit.read` | 租户审计记录 |

## 验收边界

后端 HTTP 测试验证 36 个词典项、五个组织角色、Requester 权限拒绝、管理员跨组织隔离、自己不能改角色、撤销、原子转让、最后所有者保护和平台治理范围。Edge 验证角色显隐、刷新与角色撤销后管理页面被拒绝。内置角色与阶段 0 矩阵保持一致。自定义角色和修改权限词典属于后续范围。工单上线时，成员、账号停用及 Agent 撤销还需检查活跃工单并配合分派锁。

[正式权限矩阵](../phase-0/02-ROLES-AND-PERMISSIONS.md) · [租户隔离核验](tenant-isolation-verification.md)
