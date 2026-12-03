# 阶段 7 开发者笔记

## 可验证的事务与操作

- 从 `SlaMapper.due` 和 `SlaScheduler.process` 区分候选快照、重新获取的锁和事务里的当前行。当用户暂停或解决工单时，旧候选只能按最新状态再次判断。测试类在实际 Mapper 查询返回后暂停一个工作实例，以明确排列两个操作，不依靠睡眠猜测。
- 从 `NotificationDelivery.lockPending` 跟到 `deliver` 和 `processed`，关注同一个事务的提交边界。若写入通知后进程退出，事务回滚后旧 Outbox 仍可重新读取。想定位重复通知时，先按事件 ID 和接收成员查唯一约束，再核对应用的重新鉴权。
- 阶段 7 浏览器驱动复用阶段 6 的主链路，用本地 stdin 移动测试时钟和驱动应用任务。测试控制仅在测试类路径。运行包不包含测试启动器和合成扫描器。
- 加密、逻辑内容完整性和恢复分开验收。备份只覆盖数据库对象和记录时，附件表的元数据与磁盘上的附件应分别说明。先确认恢复目标库及 SQL 边界，再考虑独立恢复账号，最后比较结构和数据摘要。

[可靠性驱动](../../backend/src/test/java/com/casecircuit/PhaseSevenReliability.java) · [实际验收](phase-7-acceptance.md) · [源码学习路线](../portfolio/source-code-learning-roadmap.md)
