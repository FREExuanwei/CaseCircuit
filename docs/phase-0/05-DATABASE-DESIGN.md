# MySQL 概念设计与数据字典

## 键和约束

共享库共享表，InnoDB，业务文字 `utf8mb4`。服务产生不可猜测的 UUID，库中用 `BINARY(16)`，API 用 UUID 字符串。除显式写 `?` 的字段外，下述字段均为 `NOT NULL`。类型简记为 `ID=BINARY(16)`、`TS=DATETIME(6) UTC`、`Vn=VARCHAR(n)`、`U=BIGINT UNSIGNED`、`UI=INT UNSIGNED`、`D=DATE`、`B=BOOLEAN`。计时使用整秒存储。状态、优先级和可见范围使用受 CHECK 约束的字符码，时间、布尔值及预算加范围约束。

所有租户表均含 `tenant_id ID` 外键至 `tenants.id`，有单列代理主键的租户表同时设 `UNIQUE(tenant_id,id)`。字典中的 **T→** 表示复合外键 `(tenant_id,字段) → (tenant_id,id)`。图中省略每张租户表直连租户的重复边。所有 FK 默认 RESTRICT，关联管理和物理清理由受控用例按依赖顺序执行。FK 的列类型、顺序和字符排序规则须一致，所有复合引用目标均是唯一键。MySQL FK 允许含 NULL 的复合引用，应用持事务校验可空列与状态的联合不变量。

```mermaid
erDiagram
    USERS ||--o{ TENANT_MEMBERSHIPS : joins
    USERS ||--o{ IDEMPOTENCY_RECORDS : owns
    USERS o|--o{ AUDIT_LOGS : acts
    TENANTS ||--o{ TENANT_MEMBERSHIPS : includes
    TENANT_MEMBERSHIPS o|--o| TENANTS : owns
    TENANTS ||--o| TENANT_TICKET_COUNTERS : numbers
    TENANT_MEMBERSHIPS ||--o{ TENANT_INVITATIONS : issues
    TENANT_MEMBERSHIPS o|--o{ TENANT_INVITATIONS : redeems
    TENANT_MEMBERSHIPS ||--o{ MEMBERSHIP_ROLES : holds
    ROLES ||--o{ MEMBERSHIP_ROLES : grants
    ROLES ||--o{ ROLE_PERMISSIONS : groups
    PERMISSIONS ||--o{ ROLE_PERMISSIONS : defines
    TENANT_MEMBERSHIPS ||--o{ TICKETS : requests
    TENANT_MEMBERSHIPS o|--o{ TICKETS : assigned_to
    TICKET_CATEGORIES o|--o{ TICKETS : classifies
    TICKETS ||--o{ TICKET_ASSIGNMENTS : records
    TENANT_MEMBERSHIPS ||--o{ TICKET_ASSIGNMENTS : assignee
    TENANT_MEMBERSHIPS ||--o{ TICKET_ASSIGNMENTS : assigns
    TICKETS ||--o{ TICKET_COMMENTS : contains
    TENANT_MEMBERSHIPS ||--o{ TICKET_COMMENTS : writes
    TICKETS ||--o{ TICKET_STATUS_HISTORIES : transitions
    TENANT_MEMBERSHIPS ||--o{ TICKET_STATUS_HISTORIES : changes
    TICKETS ||--o{ TICKET_TRIAGE_HISTORIES : class_changes
    TENANT_MEMBERSHIPS ||--o{ TICKET_TRIAGE_HISTORIES : triages
    TICKET_CATEGORIES ||--o{ TICKET_TRIAGE_HISTORIES : previous_category
    TICKET_CATEGORIES ||--o{ TICKET_TRIAGE_HISTORIES : next_category
    TICKETS ||--o{ TICKET_ATTACHMENTS : includes
    TENANT_MEMBERSHIPS ||--o{ TICKET_ATTACHMENTS : uploads
    BUSINESS_CALENDARS ||--o{ BUSINESS_CALENDAR_EXCEPTIONS : overrides
    BUSINESS_CALENDARS ||--o{ SLA_POLICIES : applies
    TICKETS ||--o{ TICKET_SLA_CYCLES : measures
    SLA_POLICIES ||--o{ TICKET_SLA_CYCLES : fixes
    TICKET_SLA_CYCLES ||--o{ SLA_MILESTONES : raises
    TICKETS ||--o{ NOTIFICATION_OUTBOX : emits
    NOTIFICATION_OUTBOX ||--o{ NOTIFICATIONS : delivers
    TENANT_MEMBERSHIPS ||--o{ NOTIFICATIONS : receives
    TENANTS o|--o{ AUDIT_LOGS : scopes
    TENANTS o|--o{ IDEMPOTENCY_RECORDS : scopes
```

## 身份、组织与权限

除另述外，业务参考数据在租户存在或仍被历史引用时保留，停用使用状态字段。

| 表与职责 | 主键、字段及外键 | 唯一性与查询索引 | 隔离和保留 |
| --- | --- | --- | --- |
| `users` 全局账号 | PK `id ID`；`email_key V254`、`display_name V100`、`password_hash V255`、`status V16`、`platform_admin B`、`session_version U`、`created_at TS`、`updated_at TS` | UQ `email_key`（ASCII binary，应用 trim、lowercase），IX `(status,id)` | 全局限 Identity；长期禁用后依隐私政策匿名化但保留历史键；哈希从常规查询 DTO 排除 |
| `tenants` 租户与当前负责人 | PK `id ID`；`slug V63`、`name V120`、`report_zone V80`、`status V16`、`owner_member_id ID?` T→`tenant_memberships`（用 `(id,owner_member_id)`）；`created_at TS`、`updated_at TS` | UQ `slug`；IX `(status,id)` | 根实体；初始化同事务填上所有者，稳态必有启用所有者；停用可逆 |
| `tenant_memberships` 组织成员 | PK `id ID`；`user_id ID` FK → users，`status V16`、`joined_at TS`、`updated_at TS` | UQ `(tenant_id,user_id)`；IX `(user_id,status,tenant_id)`、`(tenant_id,status,id)` | T；停用保留历史引用 |
| `tenant_invitations` 入组邀请 | PK `id ID`；`email_key V254`、`token_digest BINARY(32)`、`invited_by ID` T→成员、`accepted_by ID?` T→成员、`expires_at TS`、`accepted_at TS?`、`revoked_at TS?`、`created_at TS` | UQ `token_digest`；IX `(tenant_id,email_key,expires_at)`、`(expires_at,id)` | T，兑换入口凭摘要定位后确认租户与邮箱；过期或使用 30 天后清除 |
| `roles` 租户角色 | PK `id ID`；`role_code V40`、`name V80`、`is_builtin B`、`created_at TS` | UQ `(tenant_id,role_code)` | T，5 个种子角色；随租户保留 |
| `permissions` 权限词典 | PK `code V80`；`description V255` | PK 已覆盖查码 | 全局稳定能力码，版本迁移维护；不回收曾公开的码 |
| `role_permissions` 能力绑定 | PK `(tenant_id,role_id,permission_code)`；`role_id ID` T→roles；`permission_code V80` FK → permissions | IX `(permission_code,tenant_id,role_id)` | T，当前绑定；变更轨迹进入审计 |
| `membership_roles` 成员授权 | PK `(tenant_id,membership_id,role_id)`；各 ID T→成员、roles，`granted_at TS` | IX `(tenant_id,role_id,membership_id)` | T，当前授予关系；历史由审计保存 |

## 工单与内容

| 表与职责 | 主键、字段及外键 | 唯一性与查询索引 | 隔离和保留 |
| --- | --- | --- | --- |
| `tenant_ticket_counters` 租户编号游标 | PK `tenant_id ID`；`last_number U` 默认 0 | PK 行争用，事务更新 | T；租户寿命内保留，归档不回收编号 |
| `ticket_categories` 平级类别 | PK `id ID`；`code V50`、`name V100`、`active B`、`created_at TS`、`updated_at TS` | UQ `(tenant_id,code)`，IX `(tenant_id,active,name,id)` | T；停用后历史仍可解析，名称按当前显示，历史改名见审计 |
| `tickets` 聚合根 | PK `id ID`；`number U?`、`requester_member_id ID` T→成员、`current_assignee_id ID?` T→成员、`category_id ID?` T→类别、`title V120`、`description TEXT`、`priority V2`、`status V20`、`version U`、`cycle_no UI`、`waiting_reason V25?`、`created_at TS`、`updated_at TS`、`first_submitted_at TS?`、`last_resolved_at TS?`、`archived_at TS?` | UQ `(tenant_id,number)`（可有多个 NULL）；IX `(tenant_id,status,updated_at,id)`、`(tenant_id,requester_member_id,updated_at,id)`、`(tenant_id,current_assignee_id,status,updated_at,id)`、`(tenant_id,first_submitted_at,id)`、`(tenant_id,category_id,first_submitted_at,id)` | T；草稿可有空字符串，提交必须完整。归档后只读，保留随工单策略 |
| `ticket_assignments` 分派区间 | PK `id ID`；`ticket_id ID` T→工单、`assignee_member_id ID`、`actor_member_id ID` T→成员，`started_at TS`、`ended_at TS?`、`reason V500?`；生成列 `active_slot TINYINT?`（仅未结束取 1） | UQ `(tenant_id,ticket_id,active_slot)`，IX `(tenant_id,ticket_id,started_at,id)`、`(tenant_id,assignee_member_id,ended_at,id)` | T；历史随工单，重开或转交结束旧区间。保留同时只能存在一条当前分派 |
| `ticket_status_histories` 转换事实 | PK `id ID`；`ticket_id ID` T→工单、`actor_member_id ID` T→成员、`command V20`、`from_state V20`、`to_state V20`、`ticket_version U`、`cycle_no UI`、`reason V500?`、`reason_visibility V10`、`occurred_at TS` | UQ `(tenant_id,ticket_id,ticket_version)`，IX `(tenant_id,ticket_id,occurred_at,id)`、`(tenant_id,to_state,occurred_at,id)` | T；追加写，随工单保留 |
| `ticket_triage_histories` 分级、归类历史 | PK `id ID`；`ticket_id ID` T→工单、`actor_member_id ID` T→成员、`old_category_id ID`、`new_category_id ID` T→类别、`old_priority V2`、`new_priority V2`、`ticket_version U`、`reason V500`、`occurred_at TS` | UQ `(tenant_id,ticket_id,ticket_version)`，IX `(tenant_id,ticket_id,occurred_at,id)` | T；随工单保留，公开投影只展示分类、优先级与时间 |
| `ticket_comments` 评论与内部备注 | PK `id ID`；`ticket_id ID` T→工单、`author_member_id ID` T→成员、`body TEXT`、`visibility V10`、`created_at TS` | IX `(tenant_id,ticket_id,created_at,id)`、`(tenant_id,ticket_id,visibility,created_at,id)` | T；首期追加写，依法脱敏走受控流程，随工单保留 |
| `ticket_attachments` 工单文件与扫描状态 | PK `id ID`；`ticket_id ID` T→工单、`uploaded_by ID` T→成员、`storage_key V180`、`display_name V180`、`content_type V80?`、`byte_size U`、`content_sha256 BINARY(32)?`、`visibility V10`、`status V20`、`created_at TS`、`scan_due_at TS?`、`scanned_at TS?` | UQ `storage_key`，IX `(tenant_id,ticket_id,created_at,id)`、`(status,scan_due_at,id)` | T；拒绝或超时的字节及时清理，相关元数据 30 天；有效文件按附件保留期处理 |

工单的 `(status,first_submitted_at,number)` 联合约束允许未提交草稿和草稿取消含 NULL，已提交的一切后续状态保留时间与号。当前处理人、开放分派记录和状态转换由同事务协调。分级和归类时间线读取专用历史，操作时捕获前后值。分派角色回查使用启用成员、角色绑定和当前工单行。

## SLA、通知、幂等与审计

| 表与职责 | 主键、字段及外键 | 唯一性与查询索引 | 隔离和保留 |
| --- | --- | --- | --- |
| `business_calendars` 不可变日历版本 | PK `id ID`；`calendar_key V50`、`revision UI`、`zone_id V80`、`tzdb_version V25`、`zone_rules JSON`（UTC 转折与前后偏移）、`rules_from D`、`rules_until D`（上界不含）、`weekly_intervals JSON`、`created_at TS` | UQ `(tenant_id,calendar_key,revision)` | T；只要策略有引用即保留，规则工件覆盖往前一年至未来五年，新策略须至少覆盖未来一年，接近开放周期的覆盖上界时告警 |
| `business_calendar_exceptions` 日期例外 | PK `(tenant_id,calendar_id,local_business_date)`；`calendar_id ID` T→日历、`local_business_date D`、`intervals JSON`、`label V100?` | PK 支持版本内日期范围扫描 | T；随日历版本，空数组代表全天休息 |
| `sla_policies` 策略版本 | PK `id ID`；`priority V2`、`revision UI`、`calendar_id ID` T→日历、`response_minutes UI`、`resolution_minutes UI`、`warning_pct TINYINT UNSIGNED`、`effective_at TS`、`retired_at TS?`、`created_at TS`；生成 `active_slot TINYINT?`（无退休时间取 1） | UQ `(tenant_id,priority,revision)`、`(tenant_id,priority,active_slot)`；IX `(tenant_id,priority,effective_at)` | T；发布新版本同事务切换，每优先级一个当前版本，历史随 SLA 引用 |
| `ticket_sla_cycles` 周期与两个指标 | PK `id ID`；`ticket_id ID` T→工单、`policy_id ID` T→策略、`cycle_no UI`、`opened_at TS`、`ended_at TS?`、`end_kind V16?`、`response_due_at TS?`、`responded_at TS?`、`response_work_seconds U?`、`resolution_due_at TS?`、`resolution_work_seconds U`、`last_resumed_at TS`、`paused_at TS?`、`next_check_at TS?`、`failure_count UI`、`resolved_by ID?` T→成员 | UQ `(tenant_id,ticket_id,cycle_no)`，IX `(next_check_at,tenant_id,id)`、`(tenant_id,opened_at,id)`、`(tenant_id,ended_at,resolved_by,id)` | T；首次响应列后续轮次为空，指标有效期和超时事实随工单保留 |
| `sla_milestones` 指标预警与超时事实 | PK `id ID`；`cycle_id ID` T→周期、`metric V12`、`kind V12`、`effective_at TS`、`recorded_at TS` | UQ `(tenant_id,cycle_id,metric,kind)`，IX `(tenant_id,effective_at,id)` | T；追加写，随工单 |
| `notification_outbox` 后台可靠投递 | PK `id ID`；`ticket_id ID` T→工单、`event_key V160`、`event_type V40`、`visibility V10`、`schema_version UI`、`payload JSON`、`status V16`、`attempt_count UI`、`available_at TS`、`created_at TS`、`processed_at TS?`、`last_error_code V60?` | UQ `(tenant_id,event_key)`，IX `(status,available_at,id)` | T；目标成员引用以事件快照存入 JSON，消费按 T 和事件可见性验证。成功事件与站内消息同留 90 天；失败保留至人工处理后 90 天 |
| `notifications` 站内收件 | PK `id ID`；`outbox_id ID` T→outbox、`recipient_member_id ID` T→成员、`type V40`、`created_at TS`、`read_at TS?` | UQ `(tenant_id,outbox_id,recipient_member_id)`，IX `(tenant_id,recipient_member_id,created_at,id)`、`(tenant_id,recipient_member_id,read_at,created_at,id)` | T + 本人 + 工单读权限；90 天后先清通知再清 Outbox |
| `idempotency_records` 命令回执 | PK `id ID`；`actor_user_id ID` FK → users、`tenant_id ID?` FK → tenants、`scope_key V48`、`operation V150`、`key_digest BINARY(32)`、`request_hash BINARY(32)`、`status V16`、`result JSON?`、`created_at TS`、`expires_at TS` | UQ `(actor_user_id,scope_key,operation,key_digest)`，IX `(expires_at,id)`；检查 scope 与可空租户一致 | 全局命令以固定账号级范围，租户命令以租户 UUID；保存最小回执 24 小时 |
| `audit_logs` 治理或业务审计 | PK `id ID`；`tenant_id ID?` FK → tenants、`actor_user_id ID?` FK → users、`actor_member_ref ID?` 应用校验快照、`action V80`、`target_type V35`、`target_id ID?`、`outcome V16`、`request_id V64`、`detail JSON`、`occurred_at TS` | IX `(tenant_id,occurred_at,id)`、`(tenant_id,target_type,target_id,occurred_at,id)` | T 或平台范围；追加写，建议 365 天，可按约定提前脱敏或冻结删除 |

`file_metadata` 合并到一对一的附件记录。少量组织设置放 `tenants`，需要独立生命周期再增加设置表。首期把权限授予、状态历史和操作审计分别保留，因为它们分别服务在线授权、业务读模型和治理追责。会话和登录限流在单 JVM 使用运行时存储；Flyway 自管的技术表不纳入产品关系。

## 数据生命周期与读写验证

- 复合 FK 检查写入引用，读取和统计仍显式绑定租户。XML 每个租户侧 JOIN 条件带匹配的 `tenant_id`，分页用租户前导索引与唯一尾键，查询计划以合成代表数据 `EXPLAIN` 验证。
- 关闭、取消、未重开的已解决工单在最近终止动作 180 天后可归档。热列表默认排除归档，有权用户可显式查询归档。建议工单和关联业务历史保存 24 个月，附件保存 180 天后可清字节并保留脱敏记录。正式保留策略待阶段 7 确认。业务归档和清理按租户分批，优先支持合成演示数据重置。
- 清理先检查合法保留或失败投递，再依赖顺序删除通知、事件、附件对象和元数据、周期里程碑、周期、状态及分级历史、评论、分派、工单等。清理失败可重试，附件状态持久化，租户注销采用运维审批。保留必要审计时可匿名化账号并使用稳定代理键。

复合外键目标与索引依据见 [MySQL 8.4 外键约束](https://dev.mysql.com/doc/refman/8.4/en/create-table-foreign-keys.html)。
