# 阶段 4 开发者技术总结

从一笔工单提交跟读。`TicketWorkflow` 给出动作能够抵达的状态，`TicketAccess` 补齐请求者、处理者、调度员的责任边界，`TicketCommands` 把规则放进加锁后的事务中。设计允许在不改变业务图的情况下重用相同动作的 HTTP、测试和工作台能力查询。用 `WAITING_REQUESTER` 和 `WAITING_EXTERNAL` 两个分支可以说明为什么状态和计时条件是不同维度。 [工作流代码](../../backend/src/main/java/com/casecircuit/ticket/domain/TicketWorkflow.java) · [命令入口](../../backend/src/main/java/com/casecircuit/ticket/application/TicketCommands.java)

工作时间计算将每个本地工作时段映射到 UTC 半开时间窗。计算两个时候之间的工作秒时，对时段和查询区间求交，合并相邻转折可能产生的重叠再累加。计算截止则反向做预算分配，按日期消费每段可用时间。用周五 16:00 起算、周一休息、240 分钟预算的例子演示周二 12:00 截止；再用纽约秋季重叠时刻解释为什么不能简单相减本地时间。 [日历实现](../../backend/src/main/java/com/casecircuit/sla/domain/WorkCalendar.java)

解决计时的暂停将“从上一恢复点至当前的工作秒”加到累计值，恢复只把剩余预算放到新的起点。首次响应独自推进，并由首次有资格的公开答复结算。比较违约使用已固定的 UTC 截止而非轮询发现时间。策略版本引用固定的日历版本；若管理员改下一版预算或假日，历史和开放周期还能解释当时的计算。 [时效命令](../../backend/src/main/java/com/casecircuit/sla/application/TicketSla.java)

后台检测从索引读取可处理候选，然后在单工单事务重读版本和截止。两个实例即使读到同一个候选，后到的事务也会看到已更改的周期。唯一键把每周期、每指标、每类里程碑限制为一条。同一事务写 Outbox 并更新下一次检查时刻，故障回滚后以持久化状态重做。可以用故意让 Outbox 插入失败的测试说明这个机制。 [调度代码](../../backend/src/main/java/com/casecircuit/sla/application/SlaScheduler.java) · [SLA 引擎测试](../../backend/src/test/java/com/casecircuit/SlaEngineTest.java)

并发和隔离是分层保证。ETag 检查用户据以操作的版本，幂等键保护同一命令的网络重试；锁与条件更新保证不同写者的数据库一致性。对任意对象的授权由当前组织与成员关系取得，SQL 和复合外键把同一组织条件落实到读写，后台跨租户发现与最终写入分开验证。浏览器的角色按钮和查询缓存只是交互层。 [数据库映射](../../backend/src/main/resources/mapper/sla/SlaMapper.xml) · [安全证据](phase-4-security-verification.md)
