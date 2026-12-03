# 当前实现架构

## 系统与边界

```mermaid
flowchart LR
  U[Edge 或其他浏览器] -->|HTTPS 同源| P[Windows Node 入口或 Nginx 模板]
  P --> W[React 与 Vite 静态产物]
  P -->|/api/v1| B[Spring Boot 模块化单体]
  B --> M[MyBatis XML 与 Connector/J]
  M -->|TLS| DB[(MySQL 9.7 LTS)]
  L[独立 Liquibase 迁移账号] --> DB
  B -->|附件启用且有可信扫描器时| S[私有附件目录]
```

## 模块关系

```mermaid
flowchart LR
  Identity --> Tenant
  Tenant --> Permission
  Ticket --> Permission
  Ticket --> Workflow
  Ticket --> SLA
  Ticket --> Audit
  Ticket --> Outbox
  SLA --> Outbox
  SLA --> Audit
  Outbox --> Inbox
  Inbox --> SSE
  Inbox --> Permission
  Attachment --> Ticket
  Analytics --> Ticket
  Analytics --> SLA
```

## 工单状态机

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> SUBMITTED: submit
  DRAFT --> CANCELLED: cancel
  SUBMITTED --> ASSIGNED: assign
  SUBMITTED --> CANCELLED: cancel
  ASSIGNED --> IN_PROGRESS: start
  ASSIGNED --> CANCELLED: cancel
  IN_PROGRESS --> PENDING: wait
  IN_PROGRESS --> RESOLVED: resolve
  IN_PROGRESS --> CANCELLED: cancel
  PENDING --> IN_PROGRESS: resume
  PENDING --> CANCELLED: cancel
  RESOLVED --> CLOSED: close
  RESOLVED --> REOPENED: reopen
  CLOSED --> REOPENED: reopen
  REOPENED --> ASSIGNED: assign
  REOPENED --> CANCELLED: cancel
```

## 主要实体

```mermaid
erDiagram
  USERS ||--o{ TENANT_MEMBERSHIPS : joins
  TENANTS ||--o{ TENANT_MEMBERSHIPS : includes
  TENANT_MEMBERSHIPS ||--o{ MEMBERSHIP_ROLES : holds
  ROLES ||--o{ MEMBERSHIP_ROLES : assigned
  TENANTS ||--o{ TICKETS : owns
  TICKETS ||--o{ TICKET_ASSIGNMENTS : has
  TICKETS ||--o{ TICKET_STATUS_HISTORIES : records
  TICKETS ||--o{ TICKET_ATTACHMENTS : contains
  TICKETS ||--o{ TICKET_SLA_CYCLES : times
  SLA_POLICIES ||--o{ TICKET_SLA_CYCLES : fixes
  BUSINESS_CALENDARS ||--o{ SLA_POLICIES : sets_hours
  TICKET_SLA_CYCLES ||--o{ SLA_MILESTONES : records
  TICKETS ||--o{ NOTIFICATION_OUTBOX : emits
  NOTIFICATION_OUTBOX ||--o{ NOTIFICATIONS : delivers
```

## Outbox 及 SSE

```mermaid
sequenceDiagram
  participant C as 工单命令
  participant DB as MySQL
  participant J as 投递器
  participant U as 浏览器
  C->>DB: 同事务写工单、历史、审计及 Outbox
  J->>DB: 发现待处理事件，锁住租户及事件行
  J->>DB: 重新核对对象与接收人权限
  J->>DB: 写持久通知并提交事件状态
  U->>DB: 经应用 API 读取持久收件
  J-->>U: SSE 通道经应用层提示重新查询
```

## SLA 计时

```mermaid
flowchart TD
  A[提交或合法重开] --> B[固化策略与日历版本]
  B --> C[当前响应与解决周期]
  C --> D[按工作区间计算截止与检查时间]
  D --> E[人工操作或调度发现候选]
  E --> F[事务内重查工单和周期]
  F --> G[推进计时或暂停恢复]
  F --> H[里程碑与 Outbox 一起写入]
```

## 对象授权

```mermaid
flowchart LR
  R[请求] --> S[认证及 CSRF]
  S --> T[有效租户成员]
  T --> P[RBAC 权限]
  P --> O[请求者 处理人或组织范围]
  O --> Q[带 tenant 条件的 Mapper]
  Q --> D[MySQL 同租户复合外键]
```

[工程目录](../../README.md) · [领域规则](../../backend/src/main/java/com/casecircuit/ticket/domain/TicketWorkflow.java) · [完整 DDL 与历史说明](../phase-0/05-DATABASE-DESIGN.md)
