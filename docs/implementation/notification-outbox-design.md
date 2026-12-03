# 通知 Outbox 与投递

工单提交、分派、转交、主要状态流转和评论在各自业务事务内写既有 `notification_outbox`。SLA 继续用阶段 4 的里程碑同事务发件。业务回滚时发件一并回滚。事件包含稳定事件键、组织与工单引用、事件类型、可见性及候选成员标识，标题和摘要来自服务器文案目录。草稿、普通字段编辑及草稿取消不发件。

候选人按正式事件矩阵选择并排除操作者。提交给调度成员，分派给请求者与新处理人，公开评论给参与者，内部备注与 SLA 只给具备对应权限的工作人员。投递和读取都复核有效成员、账号、工单可见性和事件权限。原处理人或内部权限被撤销时，相应通知不再出现在列表、徽标及跳转中。

处理器利用 `status,available_at,id` 查有界批次，每事件只用一个短事务锁定租户和记录、重检状态、插入所有符合条件的收件记录并标记处理成功。`tenant_id,outbox_id,recipient_member_id` 防重复效果。一次插入失败让同事件的整批写入回滚，独立事务按已见尝试次数更新退避时间。最多 8 次，超限落失败状态，应用重启后从已持久化的到期行继续。隔离验证覆盖多领取者和失败重试，实际 InnoDB 多进程竞争安排在阶段 6。

接口在 `/tenants/{tenantId}/notifications`，包含列表、未读数、单条和全标已读。列表支持 `type`、`unread` 和游标，已读时间取首次成功写入。 [投递代码](../../backend/src/main/java/com/casecircuit/notification/application/NotificationDelivery.java) · [接收规则](../phase-0/03-BUSINESS-WORKFLOWS.md)
