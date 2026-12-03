# 阶段 5 开发者技术总结

先跟读工单命令如何调用 `NotificationEvents`。一次业务事务里同时修改工单和保存稳定事件，避免出现工单成功但事件丢失，或事务失败但通知已发。`NotificationDelivery` 从已提交的待投递事件读取快照，在短事务里复查权限并插入全体接收者。数据库唯一键把至少一次处理变成幂等持久化效果。用故障回滚和同事件重试解释比承诺端到端一次投递更准确。 [事件生产](../../backend/src/main/java/com/casecircuit/notification/application/NotificationEvents.java) · [可靠投递](../../backend/src/main/java/com/casecircuit/notification/application/NotificationDelivery.java)

SSE 通过同一个 HTTP 响应单向下发事件，客户端写入仍走正常 API。WebSocket 为双向消息通道；当前场景只需要通知更新提示。关闭旧组织连接、服务器复核身份、重连刷新持久化查询三个步骤共同处理网络断线、会话撤销和漏收。 [SSE 设计](sse-notification-design.md)

附件的存储边界与业务授权分开解决。服务器随机键和目录检查限定实际 I/O，工单和附件的租户复合外键及对象权限保护下载。数据库无法回滚已写文件，状态机用预留、隔离、扫描、可下载和清理衔接两种持久介质。可以用数据库失败后的文件复查解释为什么下载既要看状态也要核查文件。 [附件设计](attachment-security-design.md) · [存储实现](../../backend/src/main/java/com/casecircuit/attachment/infrastructure/AttachmentStorage.java)

最后跟踪报表由本地日期换算 UTC、SQL 执行有界聚合、前端绘制结果。首响每单一次，解决按周期，两个分母都明确处理未超时未完成、取消和不适用。窗口函数只在有界周期样本中求中位数。说明当前存量和期间事件的区别，就能解释重开后队列增加、旧解决周期却仍留在报表中的原因。 [运营 SQL](../../backend/src/main/resources/mapper/analytics/AnalyticsMapper.xml) · [指标定义](analytics-metric-definitions.md)
