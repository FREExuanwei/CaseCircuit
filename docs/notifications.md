# Transactional Outbox 与 SSE

工单提交、分派、转交、主要状态转换和评论可在各自业务事务内写入 `notification_outbox`。SLA 里程碑也在同事务发件。稳定事件键连同租户和工单引用记录待发事实，业务回滚时发件一同回滚。

投递器按 `status, available_at, id` 找到有界批次。每条事件在独立短事务内重新加锁检查当前状态及有效收件人，插入持久通知并标记处理。通知对租户、事件和接收成员实施唯一约束。失败事务回滚后另记尝试次数和退避，最多尝试 8 次。进程恢复时会补处理到期行。 [投递代码](../backend/src/main/java/com/casecircuit/notification/application/NotificationDelivery.java)

接收人与事件类型相关，排除操作者。通知投递和读取时都复核有效组织成员、账号、工单可见性及事件权限。撤销权限后，过往相应通知也会退出可见范围。

`GET /api/v1/tenants/{tenantId}/notifications/stream` 通过已有 Cookie 会话建立 SSE，绑定会话、账号和租户并限制并发。流使用 `ready`、`notifications-changed` 及心跳。变更信号提示刷新列表和未读数，消息正文来自持久查询。客户端在断开后重连并重新查询，退出登录、切换组织或卸载时关闭旧连接。 [HTTP API](api.md) · [验收范围](quality.md)
