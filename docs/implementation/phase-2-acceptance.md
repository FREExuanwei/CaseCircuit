# CaseCircuit 阶段 2 验收报告

**更新日期**　2026-12-01（Asia/Shanghai）。阶段 2 已通过代码、隔离集成、本机 Edge 和真实 MySQL 9.7.2 的迁移与应用集成验收。真实加密备份、删除重建、恢复和恢复后回归仍未完成，阶段 2 尚未满足全部验收条件。 [真实 MySQL 验收](mysql-9.7.2-integration.md) · [备份与恢复验证](mysql-9.7.2-backup-recovery.md)

**阶段 3 启动决定**　用户确认阶段 2 核心业务可以结束。真实加密备份、完整性校验、恢复演练及恢复后回归延期至阶段 7，以下历史验收结果继续有效。 [项目路线](../phase-0/10-ROADMAP-AND-MILESTONES.md)

## 已实现的功能

- **身份与用户**　同源 Cookie/CSRF、邮箱登录、默认关闭的注册入口、账号资料、密码修改、退出和会话撤销。提供受控账号初始化和独立的平台治理。
- **组织与成员**　创建与修改组织、组织切换、邮箱绑定的邀请、兑换、撤回、启停成员、主动退出、原子转让所有权和组织启停。
- **租户与权限**　路径验证、逐请求成员校验、方法级授权、事务内重检、MyBatis 绑定及复合外键。预置 36 个权限码、五种组织角色及独立的平台角色。
- **前端**　登录、注册入口、个人中心、组织列表与概览、成员/邀请、角色详情、租户审计、平台账户与组织治理。沿用阶段 1.5 深蓝样式，提供深浅主题、响应式布局、加载、空态、错误恢复与敏感操作确认。

## 验证结果

| 检查 | 实际结果 |
| --- | --- |
| 后端 Maven 与打包 | 20 项测试，0 失败、0 错误、0 跳过。生成 `backend/target/casecircuit-api-0.2.0.jar`。 |
| 认证和租户 HTTP | 验证默认关闭注册、隔离测试注册、Argon2id 盐、CSRF 与 Origin、会话轮换、密码更改、多会话撤销、绝对超时与限流。验证双组织权限隔离、跨组织读写与邀请撤回拒绝、所有权、角色撤销、邀请单次消费和幂等重放。 |
| H2 迁移和完整性 | 15 个 changeset 生效，校验和重复迁移、回滚及重建通过。复合外键拒绝跨租户所有者引用。测试报告位于 `backend/target/surefire-reports/`。 |
| MySQL 9.7 SQL 静态审查 | Liquibase 5.0.4 以 `offline:mysql?version=9.7.2` 解析并生成 SQL。审查 InnoDB、UUID 列、检查、索引、复合约束和目标库边界。产物 `backend/target/phase2-mysql-9.7.2.sql`。生成 SQL 与静态审查不涉及运行数据库的解析器或事务实测。 |
| 前端自动化 | Vitest 12 项通过。覆盖 Phase 1 健康链路，新增登录成功/失败、会话失效、角色可见性、组织切换与访问刷新。TypeScript 检查通过。 |
| 前端生产构建 | Vite 构建通过。主 JS 约 700.64 kB，gzip 约 226.73 kB。有默认 500 kB 大包提醒。 |
| 真实浏览器 | Playwright 1.65.1 启动已安装 Edge 158.0.4370.45。两个独立浏览器会话使用生产预览和真实 Spring Boot/H2 API。在 1440×900 与 390×844 检查登录异常、创建两组织、跨组织加入及切换、刷新、角色赋予/撤销、浅色主题恢复、网络异常重试、退出和个人资料。脚本记录 7 个检查点以及 4 张截图。 |
| MySQL 实际集成 | 通过。9.7.2、Connector/J 26.10.0、TLS、`READ COMMITTED`、UTC、运行账号逐表最小权限和迁移历史拒绝均有实测。2 个合成组织、7 个账号、8 条成员关系通过跨租户、RBAC、复合外键、邀请并发与幂等验证。 [真实 MySQL 验收](mysql-9.7.2-integration.md) |
| MySQL 迁移 | 通过。15 项 Liquibase changeset 执行并校验，重复迁移无变更，空业务库回滚及重迁移通过，共 36 项权限。 |
| MySQL 服务与实时只读复核 | 通过。按授权启动 `MySQL` 一次，并确认仍为 `RUNNING`。两个专用账号均通过 TLS 连接 MySQL 9.7.2。实时授权、15 项迁移历史及 14 张表的数据摘要均与原始回执一致。 |
| MySQL 加密备份 | 本轮尝试中止。修正后的命令通过参数复核，原生客户端的隐藏提示未通过本机安全校验。未生成真实备份，真实文件的 DPAPI 解密、SHA-256 和 SQL 完整性未执行。 [备份验证](mysql-9.7.2-backup-recovery.md) |
| MySQL 删除、重建与恢复 | 已获条件性授权，未执行。缺少经过解密和完整性校验的真实备份。恢复后表结构、行数、复合外键、唯一约束、权限及应用行为均未验收。 [恢复验证](mysql-9.7.2-backup-recovery.md) |
| 本轮独立回归 | 通过。后端隔离测试 20 项，前端 Vitest 12 项，TypeScript 与生产构建通过。Edge 与独立 H2 在桌面和手机视口完成 7 个浏览器检查点。这些运行均发生在恢复前。 |

浏览器证据目录为 `.integration/phase-2-1796047058138`。包括 `checkpoints.json`、后端和预览日志以及深浅主题截图。测试网络异常由 Edge 拦截单个会话查询模拟，其余业务响应来自同源后端。浏览器结束后本次创建的回环服务进程均已结束。

## 目录与变更清单

```text
CaseCircuit/
├── README.md
├── backend/
│   ├── README.md, pom.xml
│   └── src/
│       ├── main/java/com/casecircuit/
│       │   ├── common/{governance,health,infrastructure,web}/
│       │   ├── identity/{application,persistence,web}/
│       │   ├── tenant/{application,persistence,web}/
│       │   ├── permission/{application,persistence}/
│       │   └── audit/application/
│       ├── main/resources/{application*.yml,db/changelog,mapper}/
│       └── test/{java/com/casecircuit,resources}/
├── frontend/
│   ├── README.md, package.json, package-lock.json
│   ├── e2e/phase-2.mjs
│   └── src/{app,features/{admin,health,identity,tenant},shared/api,test}/
└── docs/
    ├── phase-0/
    └── implementation/
```

| 部分 | 新增或修改 |
| --- | --- |
| 后端配置与通用支持 | 修改 `pom.xml`、`application.yml`、`SecurityConfiguration.java`、`ApiExceptionHandler.java`。新增 MySQL 与 migrate profile、`PhaseTwoConfiguration.java`、`UuidBinaryTypeHandler.java`、`Input.java`、`CommandReceipts.java`、`CursorPage.java`、`ApiFailure.java` 和平台治理控制器/服务。 |
| 后端业务 | 新增 `IdentityService`、`SessionPrincipal`、`AuthRateLimiter`、`AccountBootstrap`、`IdentityController`、`UserMapper`；`Organizations`、`TenantContext`、`TenantGovernance`、`OrganizationController`、`TenantWebConfiguration`、`TenantMapper`；`BuiltInRole`、`Roles`、`RoleMapper`、`AuditTrail`。 |
| SQL 与后端验证 | 新增 `db/changelog/phase-2.sql`、三个业务 Mapper XML、`application-phase2-test.yml`、`ClosedRegistrationHttpTest.java`、`PhaseTwoHttpTest.java`、`PhaseTwoMigrationTest.java` 和 `PhaseTwoBrowserApplication.java`。 |
| SPA | 修改 `App.tsx`、`Shell.tsx`、`styles.css`、`theme.tsx` 和 npm 清单与锁。新增 `IdentityPages.tsx`、`OrganizationPages.tsx`、`OrganizationAdmin.tsx`、`PlatformPages.tsx`、`workspace.ts`、`workspaceUi.tsx`、`PhaseTwoRoutes.test.tsx`、`e2e/phase-2.mjs`。 |
| 文档 | 更新根、前端与后端 README。阶段 0 的技术选型和 ADR 原文保留并补充 9.7 决策。新增本报告、`database-preflight.md`、`authentication-design.md`、`tenant-isolation-verification.md`、`rbac-verification.md`、`mysql-9.7.2-execution-plan.md`、`mysql-9.7.2-integration.md` 和 `mysql-9.7.2-backup-recovery.md`。 |

## 决策与剩余工作

- MySQL 目标从原 8.4 基线改为 **9.7 LTS**。Liquibase Community 5.0.4 用作唯一迁移工具。本机 9.7.2 已完成项目实际迁移与集成验证，厂商矩阵尚未明确验证该组合。
- 组织创建初始化编号游标。阶段 0 组织创建契约中涉及默认 SLA 的操作随阶段 4 的日历和策略接入。成员/账号停用与 Agent 撤销的活跃工单守卫随工单模型联动。用户主动退组、会话状态及注册策略查询是本期补充端点。
- 阶段 2 剩余数据库验收为真实加密备份、文件完整性、恢复和恢复后回归。本轮本机终端已释放凭据，未开启第二次凭据收集。

数据库环境与兼容性 · [认证设计](authentication-design.md) · [租户隔离](tenant-isolation-verification.md) · [RBAC 核验](rbac-verification.md)
