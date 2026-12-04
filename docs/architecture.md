# 系统架构

CaseCircuit 是 Spring Boot 模块化单体。React SPA 经 HTTPS 同源入口访问 JSON API 与 SSE；应用以 MyBatis-Plus 和显式 MyBatis XML 访问 MySQL。Spring Security 承担 Cookie 会话、CSRF 和基础访问控制，业务服务在租户范围内继续核验动作和对象权限。 [README 架构图](../README.md#系统架构) · [应用配置](../backend/src/main/resources/application.yml)

| 模块 | 职责 |
| --- | --- |
| 身份与组织 | 用户、会话、组织成员、角色与权限、治理审计 |
| 工单 | 草稿与租户内编号、状态机、版本、分派、评论和历史 |
| SLA | 工作日历、版本化策略、周期、到期与追补 |
| 通知 | 事务发件箱、持久收件与 SSE 刷新提示 |
| 运营分析 | 按组织、时区、日期和分类聚合业务与服务时效 |
| 附件 | 配额、授权、私有存储和可信扫描门禁；部署默认关闭 |

状态修改与历史、审计、幂等记录及适用的 Outbox 事件在同一事务内提交。后台处理按受限批次读取候选，再在事务内重新取得租户与实体状态。 [工单流程](workflows.md) · [通知投递](notifications.md)

当前实测交付提供 Windows 同源 HTTPS 健康模式。容器与 Nginx 文件是部署模板，同样使用单体应用和独立数据库。 [运行与部署](deployment.md)
