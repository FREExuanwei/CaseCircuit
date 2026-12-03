# 工单 API 实施记录

所有接口位于 `/api/v1/tenants/{tenantId}`。`K` 表示 `/tickets/{ticketId}`。继续使用 `data`、`meta.requestId`、Problem Details 和服务端游标。认证及 CSRF 沿用既有同源会话。

| 方法 | 路径 | 用途与约定 |
| --- | --- | --- |
| GET | `/tickets` | `scope=mine/assigned/queue`；编号、关键词、状态、优先级、分类、处理人、归档及创建时间过滤；按白名单排序，游标分页 |
| GET | `/tickets/summary` | 按作用域和实际可见性计算工作台基础数量 |
| POST | `/tickets` | 新建草稿。返回 201、`Location`、强 ETag，并使用 `Idempotency-Key` |
| GET | `K` | 工单详情及强 ETag |
| PATCH | `K/draft` | 修改标题、描述、类别或优先级，使用 `If-Match` |
| PATCH | `K/triage` | 更新提交待分派工单的分类与优先级，带版本和理由 |
| GET | `K/actions` | 当前角色、状态和归属所允许的动作、分派、编辑与评论标志 |
| POST | `K/transitions` | `SUBMIT`、`START`、`RESOLVE`、`CLOSE`、`CANCEL`，同时携带 `If-Match` 与 `Idempotency-Key` |
| GET / POST | `K/assignments` | 分派历史或首次分派与转交。写入使用版本与幂等键，返回 `data.ticketVersion`、`meta.ticketEtag` |
| GET | `K/history` | 状态、转交和归类记录，按时间与 ID 分页 |
| GET / POST | `K/comments` | 公开回复和获授权的内部备注。新增使用幂等键 |
| GET / POST | `/categories` | 可用分类列表及管理端创建，停用分类需管理权限方可列出 |
| PATCH | `/categories/{categoryId}` | 调整名称或启用状态 |
| GET | `/assignees` | 具备分派资格的有效成员，分页 |

草稿写入兼容设计阶段未提交优先级的客户端，默认 `P3`。列表在原规范上增加 `q`、`createdFrom`、`createdTo`、`sort`。排序值为 `updatedDesc`、`updatedAsc`、`createdDesc`、`createdAsc`，缺省为 `updatedDesc`。分页游标绑定当前会话账号、租户、查询路径与筛选条件。 [阶段 0 API 规范](../phase-0/06-API-SPECIFICATION.md)

标题最多 120 字符，描述 5,000 字符，评论 3,000 字符，理由 500 字符。工单详情和写入响应使用版本绑定的聚合字段。列表和 `/actions` 提供当前显示名称，避免名称变动使主工单 ETag 失去强验证语义。前端保留 `/requests`、`/requests/new`、`/workbench` 兼容入口，并将工单列表与表单归到 `/t/{tenantId}/tickets/`。

版本缺失返回 `428`，旧版本返回 `412`，不允许的状态转换返回 `409`。授权在服务端检查。对象或租户超出可见范围时返回 `404`，有对象访问权但缺少操作权限时返回 `403`。幂等请求重放先通过当前授权检查，异载荷复用同键返回 `409`。 [授权和隔离核验](ticket-security-verification.md)
