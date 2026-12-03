# 系统架构

## 运行拓扑

```mermaid
flowchart LR
    Browser["浏览器 React SPA"] -->|HTTPS| Nginx["Nginx 同源入口"]
    Nginx -->|静态文件| SPA["Vite 构建产物"]
    Nginx -->|REST| API["Spring MVC / Security / Validation"]
    subgraph App["Spring Boot 模块化单体"]
      API --> Modules["Identity · Tenant · Permission · Ticket · Workflow"]
      Modules --> Ops["SLA · Notification · Attachment · Analytics · Audit"]
      Jobs["SLA 与 Outbox 工作任务"] --> Ops
    end
    Modules --> SQL["MyBatis-Plus / XML"]
    Ops --> SQL
    SQL --> DB["MySQL 8.4 · Flyway 迁移"]
    Ops --> Files["私有附件卷及扫描服务"]
    DB --> Backup["加密备份与恢复演练"]
    Files --> Backup
```

Nginx 承担 TLS、静态资源、SPA 路由与 API 反向代理。后台仅在私网暴露 MySQL 和扫描服务。首期单 JVM 运行 Spring MVC 与工作任务，浏览器采用服务器会话与同源 Cookie。运维健康、日志和指标经受限入口访问。

## 模块责任与依赖

箭头方向遵循调用方 → 提供方，模块间使用公开应用接口或事件契约，不跨模块写 Mapper。读取投影通过显式契约维护，高频聚合使用独立只读 Mapper 和租户谓词。构建使用包边界检查约束依赖方向。

| 模块 | 负责的数据和能力 | 所依赖模块或公开契约 |
| --- | --- | --- |
| Identity | 账号、密码、会话、登录限流、平台标识 | Audit；账号全局停用由平台应用入口协调 Tenant/Permission 的只读／锁定契约 |
| Tenant | 租户、成员、邀请、启停、组织设置 | Audit；账号状态由边界入口传入 |
| Permission | 种子角色、权限码、绑定、授权决策 | Tenant、Audit；权限办理由上层组合传入账号事实 |
| Ticket | 草稿与工单、类别、编号、分派历史、评论、读取策略 | Tenant、Permission、Workflow、SLA、Audit、Notification 的入站事件记录契约 |
| Workflow | 状态转换表、动作到守卫的映射、状态变更事实模型 | 纯领域规则；持久化在 Ticket 聚合命令中完成 |
| SLA | 日历策略、指标周期与里程碑、下一检查时间 | Audit、Notification 事件记录契约；Ticket 提供命令事实；批任务由组合根获取 Ticket 加锁入口 |
| Notification | 事务 Outbox、站内消息、收件与已读状态 | 通过组合根获得租户/工单对象访问判定；事件契约本身不依赖调用方 |
| Attachment | 上传预留、文件状态、扫描与下载 | Ticket 对象契约、Audit，借助私有存储及扫描端口 |
| Analytics | 按定义统计、可能的只读投影 | Ticket、SLA、Permission 的只读数据契约 |
| Audit | 脱敏操作记录、平台与租户范围查询 | 应用边界传入已认证主体和范围 |

跨模块治理操作放在应用组合根，例如创建组织时初始化成员与角色，所有者转让时同时更新成员角色与租户所有者指针。Identity 的平台控制器由组合根注入组织约束端口，Identity 领域模块不依赖 Tenant。SLA 的任务入口和通知收件人授权适配也位于组合根；领域依赖因此保持单向。

## 分层与请求处理

| 层 | 责任 |
| --- | --- |
| Controller / Web | 参数解析、Bean Validation、认证入口、ETag、错误映射和 DTO 序列化；上传与下载流式处理 |
| Application Service | 绑定身份与租户、执行授权、开启事务、调用领域规则、维护幂等、历史、审计与 Outbox |
| Domain | 工单状态机、SLA 工作时段计算、角色范围决策和领域错误；时间由注入的 Clock 提供 |
| Infrastructure | 配置、任务、日志、会话及限流适配、扫描与存储、外部系统连接 |
| Persistence | Repo/Mapper 实现，MP 管简单 CRUD，MyBatis XML 管带租户联接、统计、锁和版本条件的查询；持久化对象映射为领域对象 |

端口接口面向应用或领域层。入参严禁直接映射持久化对象，未知写入字段拒绝，校验枚举、范围、长度和时间。成功 JSON 格式为 `{data, meta}`，失败使用 Problem Details 与稳定业务 `code`。分页基于稳定排序的游标。统一 Web 异常处理及 Spring Security 入口分别把异常映射为相同结构，5xx 只公开请求 ID。详细约定见 [API 规范](06-API-SPECIFICATION.md)。

## 事务、并发与可靠投递

- 默认依赖 InnoDB 的已提交读与显式行锁。写入按 **涉及的账号 → 涉及的租户 → 成员 → 幂等记录 → 工单 → 子记录** 顺序取锁，同类 ID 升序。对普通写使用共享锁保护账号、租户及成员状态，仅治理修改才取排他锁。分派、成员停用与 Agent 撤销锁定相关成员到事务结束，互相重检活动工单。所有涉及停用所有者的操作按相同顺序锁定账号及组织。检测到死锁时有界重试整笔命令。
- 工单行更新同时检查 `tenant_id`、`id` 和 `version`，状态迁移、分派、当前 SLA 快照、历史、成功审计与 Outbox 一次提交。编号通过事务内原子更新 `tenant_ticket_counters` 取得，所有提交路径在拿票行锁后取计数器锁。评论和附件变更锁工单重新检查状态及读写授权，独立资源不改变工单主版本。SLA 批处理只更新自身周期及里程碑。
- 创建组织、创建草稿、状态命令、分派和评论等指定 POST 使用 `Idempotency-Key`。主体、范围与操作名（含资源 ID）限定键空间，规范化参数和原 `If-Match` 参与请求指纹。相同请求可在重新认证和对象授权后重放已提交结果，先命中幂等记录再比较新版本；当前状态门槛只对新请求执行。提交事务落回执，回滚释放该键，键复用异载荷返回 409。附件上传基于预留记录和独立状态推进，失败后清理私有暂存文件。
- 事务性 Outbox 为首期站内通知提供可恢复交付。生产者写事件类型、版本、工单、最少引用和目标成员快照。消费者读取待处理行，锁定一条 Outbox 并在同一数据库事务插入通知及标记完成，按事件与收件人唯一键去重。数据库报错保留待处理或短事务写失败计数，退避重试 8 次后进入可见失败队列并告警。回放保持事件 ID。消费时基于锁定前取得的当前授权快照去除无资格的收件人，读取与计数再实时授权，避免消费与撤权竞争暴露信息。轮询站内消息，外部渠道和独立消息系统留给第二版。
- 站内文件采用生成的随机存储键和隔离卷。上传事务先预留附件，在事务外写入和扫描，最终状态事务核对票状态、扫描结果及配额。处理中附件不可下载，扫描故障保持隔离，超时任务负责清理。下载从 API 鉴权后由后端私有流输出，浏览器拿到受控下载响应。

## 前端组织

| 路由段 | 工作区 |
| --- | --- |
| `/login`、`/register`、`/organizations`、`/join`、`/account` | 身份与组织进入 |
| `/t/:tenantId/requests`、`/t/:tenantId/requests/new`、`/t/:tenantId/tickets/:id` | 请求门户、工单详情与时间线 |
| `/t/:tenantId/workbench`、`/t/:tenantId/notifications` | 处理队列、通知中心 |
| `/t/:tenantId/admin/members`、`roles`、`categories`、`sla`、`audit`、`analytics` | 组织管理子路由 |
| `/platform/users`、`/platform/tenants`、`/platform/audit` | 平台治理 |

采用 `app`、`features/{identity,tenant,ticket,notification,admin,analytics}` 与 `shared` 包。共享组件负责表格、表单字段、日期/时区、错误和空状态。功能包负责业务 DTO、查询、命令和界面组合。React Router 管地址和权限路由守卫，TanStack Query 管服务端状态，URL 管筛选，组件本地状态管表单与暂态界面；Zustand 延后到出现跨路由 UI 状态需求。Axios 统一注入 CSRF、处理统一错误与取消请求。租户查询键含租户 ID，登录周期隔离用户缓存，切换组织或退出时取消旧请求和清理敏感缓存，过期响应不得回填新工作区。针对 412 提供刷新与用户确认后重试，关键状态变更使用服务器确认。

## 运维与故障恢复

环境区分开发、隔离 CI、演示与未来生产，配置通过环境键或挂载密钥注入，仓库仅登记合成示例变量名。开发和测试使用独立实例或容器，演示使用独立账号、库和卷。Flyway 用单次迁移入口及独立 DDL 账号，应用账号限制 DML，迁移后验证版本再使应用就绪。启停、探针和 CI 方案见 [路线](10-ROADMAP-AND-MILESTONES.md)。

结构化日志字段含 UTC 时间、级别、服务版本、请求 ID、动作、结果、耗时与必要的内部 ID。管理级别错误保留栈，在请求响应、用户日志和通知模板中隐藏秘密及原始个人信息。监控 5xx、登录限流、SQL 延迟、备份年龄、SLA 最老积压、Outbox 重试、扫描状态和磁盘容量。存活检查只看进程；就绪检查数据库、迁移状态与必要配置；扫描失败影响上传，按降级指标告警。

每天将 MySQL 与对应附件卷做加密备份并校验清单，先暂停写入或用一致性标记创建两者对应的恢复点。容器镜像和迁移版本以 digest 与版本记录。升级使用扩展再收缩的迁移，旧应用仅在兼容结构上回滚。破坏性迁移失败时先保护现有数据，再根据恢复点演练还原。演示环境不把数据库端口、私有文件卷与 Actuator 对公网公开。
