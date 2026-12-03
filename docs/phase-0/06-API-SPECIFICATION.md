# REST API 规范

## 传输约定

前缀为 `/api/v1`。下表 `T` 表示 `/tenants/{tenantId}`，`K` 表示 `T/tickets/{ticketId}`。路径 ID 一律为 UUID，工单号只是展示与查找参数。时间为 RFC 3339 UTC，布尔值用 JSON boolean。查询和写入 DTO 按白名单校验，写入 JSON 拒绝未知字段。涉及用户秘密的请求和所有已认证响应使用 `Cache-Control: no-store`。

成功 JSON 使用 `{"data": ...,"meta":{"requestId":"..."}}`。列表的 `meta` 另含 `nextCursor`（无下一页为 null）和 `limit`。下载、204 与 HTTP 探针使用自身协议。合成示例只表达结构。字段规则中 `?` 表示字段可选，更新省略字段保留原值；允许清空的字段另述。除特别指出，读/改为 200，创建为 201 并附 `Location`，登出等为空时 204。

列表默认 `limit=20`，区间 1–100，使用不透明、认证签名的游标，绑定用户、租户、接口、筛选规范和最后排序键，有效 30 分钟。默认按对应的更新时间或创建时间倒序，以 ID 倒序打破同时间平局。账表和配置目录使用稳定 ID 顺序。列表读为滚动读取，客户端以 ID 去重，刷新时重新读取首屏。报表 `from/to` 为 YYYY-MM-DD、左闭右开且最多 90 天。

工单普通字段从独立详情读取，`ETag: "ticket-7"` 为强实体标签，聚合字段每次有效命令加一。SLA、评论、分派与时间线可独立读取；详情中的可变用户标签和权限由其它读端点提供。更新前发送 `If-Match`，过期为 412，缺失为 428，多个标签和通配符按 400 拒绝。表中 `V` 表示必须带 `If-Match`，`I` 表示必须带 `Idempotency-Key`（16–80 个 ASCII 安全字符）。异载荷同键为 409，24 小时内按 [事务规范](04-SYSTEM-ARCHITECTURE.md) 重放原状态和回执，之后客户端须查询结果再决定生成新键。幂等回执不包含邀请令牌。写入配置时锁定记录串行执行，版本发布要求带 `baseRevision` 与当前版本一致。

## 认证、账号与平台

除状态公开端点及认证初始端点外，所有请求需要有效身份。所有非安全方法，包括登录与注册，校验 Origin 和 CSRF 头；`GET /auth/csrf` 提供匿名会话初始化，在登录、退出及安全状态变化后重新获取。

| 方法和路径 | 参数 / 请求体 | 成功数据 | 权限/范围 |
| --- | --- | --- | --- |
| GET `/auth/csrf` | — | `CsrfView{headerName,token}` | 匿名可用，同源不缓存 |
| POST `/auth/register` | `{email,password,displayName}` | `User`（201） | 匿名、频率限制、演示注册开关 |
| POST `/auth/login` | `{email,password}` | `User`，轮换会话 ID | 匿名、频率限制 |
| POST `/auth/logout` | — | 204，销毁会话 | 当前会话 |
| GET/PATCH `/users/me` | PATCH `{displayName}` | `User` | 本账号 |
| POST `/users/me/change-password` | `{currentPassword,newPassword}` | 204，需重新登录 | 本账号，校验旧密码并废止旧会话 |
| GET `/platform/users` | `status?,cursor?,limit?` | `User[]` | `platform.users.read` |
| PATCH `/platform/users/{userId}` | `{status,reason}` | `User` | `platform.users.manage` |
| GET `/platform/tenants` | `status?,cursor?,limit?` | `Tenant[]` | `platform.tenants.read`，元数据投影 |
| PATCH `/platform/tenants/{tenantId}` | `{status,reason}` | `Tenant` | `platform.tenants.manage`，治理范围 |
| GET `/platform/audit-logs` | `action?,cursor?,limit?` | `Audit[]` | `platform.audit.read`，平台记录 |

密码最小 12 字符、最长 128 字符，使用安全的 Unicode 字节上限和 Argon2id，不静默截断。认证失败统一 `401 AUTH_REQUIRED`，重复邮箱使用通用注册错误，注册与登录均计入限流。账号启停理由最多 500 字符。

## 组织、成员、权限与分类

| 方法和路径 | 参数 / 请求体 | 成功数据 | 权限/范围 |
| --- | --- | --- | --- |
| GET `/tenants` | `cursor?,limit?` | 当前账号有效的 `Tenant[]` | 账号级，成员过滤 |
| POST `/tenants` | I；`{name,slug,reportZone}` | `Tenant` | 账号级，原子初始化角色、拥有者、编号、SLA 默认配置 |
| GET `T` | — | `Tenant` | `tenant.read` |
| PATCH `T` | `{name?,reportZone?}` | `Tenant` | `tenant.manage` |
| GET `T/me` | — | `Access{membershipId,roleCodes,permissionCodes}` | `tenant.read`，切换组织的验证入口 |
| POST `T/transfer-owner` | I；`{membershipId,reason}` | `Tenant` | `tenant.owner.transfer` |
| GET `T/invitations` | `status?,cursor?,limit?` | `Invitation[]` | `members.manage`，不返回令牌 |
| POST `T/invitations` | `{email}` | `Invitation` 加一次性 `inviteCode` | `members.manage`；有效同邮箱邀请需先撤回 |
| DELETE `T/invitations/{inviteId}` | — | 204 | `members.manage`；已使用返回 409 |
| POST `/invitations/accept` | I；`{inviteCode}` | `Tenant,Membership`（200，在同一个 data 对象中） | 账号级，令牌有效且绑定邮箱匹配 |
| GET `T/members` | `status?,role?,cursor?,limit?` | `Membership[]` | `members.read` |
| PATCH `T/members/{membershipId}` | `{status,reason}` | `Membership` | `members.manage`，受层级及活跃工单约束 |
| GET `T/roles` | `cursor?,limit?` | `Role[]` | `roles.read` |
| GET `T/permissions` | `cursor?,limit?` | `Permission[]` | `roles.read` |
| PUT `T/members/{membershipId}/roles` | `{roleCodes,reason}` | `Membership` | `roles.assign`；替换可委派角色，固定角色保留 |
| GET `T/assignees` | `cursor?,limit?` | `{membershipId,displayName}[]` | `ticket.assignee.read`，仅有效 Agent |
| GET `T/categories` | `includeInactive?,cursor?,limit?` | `Category[]` | `category.read`，含停用需 `category.manage` |
| POST `T/categories` | `{code,name}` | `Category` | `category.manage` |
| PATCH `T/categories/{categoryId}` | `{name?,active?}` | `Category` | `category.manage` |
| GET `T/audit-logs` | `action?,targetId?,cursor?,limit?` | `Audit[]` | `audit.read`，租户记录 |

邀请默认 48 小时过期，消费按摘要和账户绑定。重复提交同一兑换在幂等窗口返回此前结果。不存在、已过期或邮箱不匹配统一 `404 INVITATION_NOT_AVAILABLE`。成员管理结果只返回组织业务所需的账号标识、显示名和成员信息。

## 工单、工作流、评论与附件

| 方法和路径 | 参数 / 请求体 | 成功数据 | 权限/范围 |
| --- | --- | --- | --- |
| POST `T/tickets` | I；`{title?,description?,categoryId?}`，允许空草稿 | `Ticket`、ETag | `ticket.create` |
| GET `T/tickets` | `scope=mine/assigned/queue, number?, status?, priority?, categoryId?, assigneeId?, archived?, cursor?, limit?` | `Ticket[]` | 依次要求 `ticket.read.self`、`ticket.read.assigned`、`ticket.read.tenant`，默认 mine；assigned 只返回当前分派，queue 排除所有未提交记录 |
| GET `K` | — | `Ticket`、ETag | 有权读取工单 |
| PATCH `K/draft` | V；`{title?,description?,categoryId?}` 可将类别设 null | `Ticket`、新 ETag | `ticket.draft.edit` 本人草稿 |
| PATCH `K/triage` | V；`{priority?,categoryId?,reason}` | `Ticket`、新 ETag | `ticket.triage`及状态/SLA 检查 |
| GET `K/actions` | — | `{allowedActions,assignable,version}` | 工单可见，结合当前角色和状态 |
| POST `K/transitions` | V、I；`{action,reason?,waitingReason?}` | `Ticket`、新 ETag（200） | SUBMIT 用 `ticket.draft.edit`，START/WAIT/RESUME/RESOLVE 用 `ticket.work`，关闭与重开用 `ticket.finish.self` 或 `ticket.finish.manage`，取消用 `ticket.cancel.self` 或 `ticket.cancel.manage`；同时应用状态守卫 |
| POST `K/assignments` | V、I；`{assigneeMembershipId,reason?}` | `{assignment,ticketVersion}`，`meta.ticketEtag`，200 | `ticket.assign`；转交必填理由；识别 ASSIGN 或 TRANSFER |
| GET `K/assignments` | `cursor?,limit?` | `Assignment[]` | 工单可见，投影按权限隐藏内部理由 |
| GET `K/history` | `cursor?,limit?` | `HistoryEntry[]` | 工单可见，按公开/内部范围过滤 |
| GET `K/comments` | `cursor?,limit?` | `Comment[]` | 工单可见，内部备注需 `ticket.comment.internal` |
| POST `K/comments` | I；`{body,visibility}` | `Comment` | `ticket.comment.public` 或 `ticket.comment.internal`，有效业务状态 |
| GET `K/attachments` | `cursor?,limit?` | `Attachment[]` | `ticket.attachment.read`，按可见性 |
| POST `K/attachments` | multipart `file,visibility` | `Attachment`（202，`Location` 指向状态资源） | `ticket.attachment.write`，内部需内部备注权限，票状态与配额检查 |
| GET `K/attachments/{attachmentId}` | — | `Attachment` | 工单和附件均可见；隔离状态只对上传者和有管理权限者可见 |
| GET `K/attachments/{attachmentId}/content` | — | 文件流、下载响应头 | 同上且 `AVAILABLE`，越界为 404 |

提交完整校验、重开窗口、并发和状态规则见 [业务流程](03-BUSINESS-WORKFLOWS.md)。工单 ETag 对应工单详情验证；分派响应在 `data.ticketVersion` 返回新版本，在响应 `meta.ticketEtag` 返回工单 ETag 供客户端后续使用，分派回执本身无实体 ETag。附件 `visibility` 取 PUBLIC 或 INTERNAL，查询不会泄露越权行的计数或标识。上传没有通用幂等重放，客户端超时先查询上传列表。上传文件初始只接受 JPEG、PNG 和 UTF-8 纯文本。

## SLA、通知与统计

| 方法和路径 | 参数 / 请求体 | 成功数据 | 权限/范围 |
| --- | --- | --- | --- |
| GET `K/sla` | `cursor?,limit?` | `SlaCycle[]` | `sla.read` 同时有工单可见性 |
| GET `T/business-calendars` | `calendarKey?,cursor?,limit?` | `Calendar[]` | `sla.manage` |
| POST `T/business-calendars` | I；`{key,baseRevision,zoneId,weeklyIntervals,exceptions}` | `Calendar` | `sla.manage`，新 key 的 baseRevision=0 |
| GET `T/sla-policies` | `priority?,active?,cursor?,limit?` | `Policy[]` | `sla.manage` |
| POST `T/sla-policies` | I；`{priority,baseRevision,calendarId,responseMinutes,resolutionMinutes,warningPct}` | `Policy` | `sla.manage`，立即切换该优先级，旧版留存 |
| GET `T/notifications` | `unread?,cursor?,limit?` | `Notification[]` | `notification.self`，验证工单及事件可见性 |
| GET `T/notifications/unread-count` | — | `{count}` | 同上 |
| PUT `T/notifications/{id}/read` | — | `Notification` | 同上，重复保留首次 `readAt` |
| GET `T/analytics/summary` | `from,to,categoryId?` | `AnalyticsSummary` | `analytics.read`、租户 |
| GET `T/analytics/trends` | `from,to,categoryId?` | `AnalyticsTrends` | 同上 |
| GET `T/analytics/workload` | `from,to,categoryId?,cursor?,limit?` | `Workload[]`，`meta.asOf` | 同上 |

### 响应字段与取值

| DTO | 字段 |
| --- | --- |
| User / Tenant | User 含 `id,email,displayName,status`。Tenant 含 `id,slug,name,reportZone,status`；平台列表隐藏所有者信息，组织授权详情可附 `ownerMembershipId`。 |
| Membership / Invitation | `id,userId,displayName,status,roleCodes,joinedAt` / `id,email,status,expiresAt`。 |
| Role / Permission / Category | `code,name,permissionCodes` / `code,description` / `id,code,name,active`。 |
| Ticket | `id,number,title,description,categoryId,priority,status,waitingReason,requesterMembershipId,assigneeMembershipId,version,cycleNo,createdAt,updatedAt,firstSubmittedAt,lastResolvedAt,archivedAt`。可空字段对应字典；number 为带前缀字符串。 |
| Assignment / HistoryEntry / Comment | `id,assigneeMembershipId,actorMembershipId,startedAt,endedAt,reason` / `id,kind,action,actorMembershipId,fromStatus,toStatus,reason,occurredAt,cycleNo` / `id,authorMembershipId,visibility,body,createdAt`。按权限和事件类型省略敏感或不适用字段。 |
| Attachment | `id,displayName,contentType,byteSize,visibility,status,createdAt`；状态为 RESERVED、SCANNING、AVAILABLE、REJECTED、EXPIRED 之一。 |
| SlaCycle / Calendar / Policy | `cycleNo,openedAt,endedAt,endKind,response,resolution`；指标含 `budgetMinutes,workSeconds,dueAt,completedAt,pausedAt,breachedAt`，后续周期 response 为 null。日历含 `id,key,revision,zoneId,weeklyIntervals,exceptions`；策略含 `id,priority,revision,calendarId,responseMinutes,resolutionMinutes,warningPct,effectiveAt,retiredAt`。周区间以 ISO 周日序号 1–7 为键，每段 `{start,end}` 用 HH:mm，`24:00` 只作区间结束。例外数组元素含 `date,intervals,label?`。 |
| Notification / Audit | `id,ticketId,type,createdAt,readAt` / `id,actor,action,targetType,targetId,outcome,requestId,occurredAt,detail`，只公布经过白名单的数据。 |
| AnalyticsSummary / AnalyticsTrends / Workload | Summary 含 `from,to,reportZone,asOf,totalSubmitted,cancelled,queued,working,completed,medianResolutionWorkMinutes,resolutionSamples,responseSla,resolutionSla,categoryTotals`；SLA 对象含 `met,eligible,rate`，rate 为 0–1 或 null。Trends 含 `reportZone,asOf,buckets`，每桶 `date,submitted,closed`。Workload 含 `membershipId,displayName,activeAssigned,resolvedCycles`。 |

### 错误

所有 API 错误采用 `application/problem+json`，含 `type,title,status,detail,instance,code,requestId`，字段错误附上 `errors:[{field,code,message}]`。秘密、SQL 与栈留在受限运维系统。浏览器跨域请求被入口和 CSRF 策略拒绝。

| HTTP | 典型稳定错误码 | 客户端行为 |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR`、`INVALID_CURSOR`、`INVALID_IF_MATCH`、`REGISTRATION_UNAVAILABLE` | 修正字段或重载列表 |
| 401 | `AUTH_REQUIRED` | 登录或重新认证 |
| 403 | `FORBIDDEN`、`CSRF_INVALID` | 更新访问上下文；获取新 token 后按幂等规则重试 |
| 404 | `RESOURCE_NOT_FOUND`、`INVITATION_NOT_AVAILABLE` | 统一显示不可访问 |
| 409 | `TICKET_STATE_CONFLICT`、`IDEMPOTENCY_CONFLICT`、`MEMBER_HAS_ACTIVE_TICKETS`、`PROTECTED_OWNER`、`ASSIGNEE_INVALID`、`ATTACHMENT_NOT_READY`、`ATTACHMENT_LIMIT`、`REVISION_CONFLICT`、`ALREADY_EXISTS` | 显示具体业务冲突，更新服务端状态 |
| 412 / 428 | `VERSION_MISMATCH` / `PRECONDITION_REQUIRED` | 刷新工单，确认后重新提交 |
| 413 / 415 | `FILE_TOO_LARGE` / `MEDIA_TYPE_UNSUPPORTED` | 调整文件 |
| 429 | `RATE_LIMITED` | 按 `Retry-After` 等待 |
| 500 / 503 | `INTERNAL_ERROR` / `DEPENDENCY_UNAVAILABLE` | 记录请求 ID，临时失败按有限退避重试 |

### 示例

已授权处理人员发起 WAIT，`If-Match: "ticket-7"`，`Idempotency-Key: synthetic-wait-command-08`。

```json
{
  "action": "WAIT",
  "waitingReason": "WAITING_REQUESTER",
  "reason": "请补充合成环境的应用名称。"
}
```

HTTP 200，`ETag: "ticket-8"`。

```json
{
  "data": {
    "id": "11111111-1111-4111-8111-111111111111",
    "number": "CC-000018",
    "title": "合成实验室账号访问异常",
    "description": "无法打开测试工作台。",
    "categoryId": "11111111-1111-4111-8111-111111111112",
    "priority": "P3",
    "status": "PENDING",
    "waitingReason": "WAITING_REQUESTER",
    "requesterMembershipId": "11111111-1111-4111-8111-111111111113",
    "assigneeMembershipId": "11111111-1111-4111-8111-111111111114",
    "version": 8,
    "cycleNo": 1,
    "createdAt": "2026-11-27T01:00:00Z",
    "updatedAt": "2026-11-27T03:00:00Z",
    "firstSubmittedAt": "2026-11-27T02:00:00Z",
    "lastResolvedAt": null,
    "archivedAt": null
  },
  "meta": {"requestId":"synthetic-request-08"}
}
```

另一个已授权请求携带旧版本与新的命令键时返回 HTTP 412。

```json
{
  "type": "about:blank",
  "title": "版本已更新",
  "status": 412,
  "detail": "请刷新工单后重新提交。",
  "instance": "/api/v1/tenants/11111111-1111-4111-8111-111111111110/tickets/11111111-1111-4111-8111-111111111111/transitions",
  "code": "VERSION_MISMATCH",
  "requestId": "synthetic-request-09"
}
```

标准参考 [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457.html)、[RFC 9110](https://www.rfc-editor.org/rfc/rfc9110.html)。
