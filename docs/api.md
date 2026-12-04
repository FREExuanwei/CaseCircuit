# HTTP API

接口统一使用 `/api/v1`。成功响应使用 `data` 和 `meta`，错误使用 Problem Details 并包含可追踪的请求标识。列表采用游标；工单查询绑定会话、租户、查询参数和排序。登录由同源 Cookie 会话承载，写请求遵循 [CSRF 和授权规则](security.md)。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/health` | 回环健康探针；默认 readiness，可用 `probe=liveness` 查询存活 |
| GET | `/api/v1/auth/csrf` | 取会话 CSRF token |
| POST | `/api/v1/auth/login`、`/api/v1/auth/logout` | 登录与注销 |
| GET | `/api/v1/users/me` | 当前用户资料 |
| GET / POST | `/api/v1/tenants` | 可见组织列表与创建组织 |

下表以 `/api/v1/tenants/{tenantId}` 为前缀。

| 方法 | 资源 | 说明 |
| --- | --- | --- |
| GET / POST | `/tickets` | 按可见范围查工单，或以幂等键新建草稿 |
| GET | `/tickets/{ticketId}` | 工单详情与 ETag |
| PATCH | `/tickets/{ticketId}/draft`、`/triage` | 按工单版本编辑草稿或归类 |
| POST | `/tickets/{ticketId}/transitions`、`/assignments` | 带 `If-Match` 和幂等键提交动作或分派 |
| GET / POST | `/tickets/{ticketId}/comments` | 可见评论与获授权的公开回复或内部备注 |
| GET / POST | `/business-calendars`、`/sla-policies` | 管理版本化日历及策略 |
| GET | `/tickets/{ticketId}/sla` | 工单当前及历史 SLA 周期 |
| GET | `/notifications`、`/notifications/stream` | 持久收件箱与 SSE 刷新提示 |
| GET | `/analytics/summary` | 组织运营指标汇总 |
| GET / POST | `/tickets/{ticketId}/attachments` | 在启用且具备权限时访问附件元数据或上传 |

没有所需版本时返回 `428`，版本已经过期返回 `412`。同一个幂等键用不同载荷、或当前工单状态冲突时返回 `409`。无权访问的租户或对象通常返回 `404`；可见对象缺少操作权限返回 `403`。

回环开发诊断的 `dev` profile 提供 OpenAPI/Swagger。部署默认隐藏接口 UI。 [后端入口](../backend/README.md) · [工单 Controller](../backend/src/main/java/com/casecircuit/ticket/web/TicketController.java)
