# CaseCircuit

**From Request to Resolution.**

[English README](README.en.md) · [架构与数据模型](docs/implementation/current-architecture.md) · [最终验收](docs/implementation/phase-7-acceptance.md)

CaseCircuit 是企业级服务请求与工单协作平台（Multi-Tenant Enterprise Service Request & Workflow Platform）。员工可以提交服务请求，调度员负责分派，处理人员在同一工作台跟进，组织管理者能追踪工单历史、处理负载与服务时效。

![CaseCircuit 深色通知中心合成演示](docs/screenshots/notification-dark.png)

**交付版本为 `0.2.0-local`。** 计划内核心业务开发已结束。此版本适用于受限本机演示、个人学习和作品集展示，尚未达到完整生产部署条件。组织级 RBAC 和对象级授权覆盖工单工作流、SLA 日历、可靠通知及运营分析。

阶段 6 的真实 MySQL 9.7.2 TLS、主业务和 29 项 Liquibase 迁移历史验收保留。阶段 7 真实库 TLS 核验超时，随后确认本机 MySQL 服务处于停止状态。可靠性复验、真实加密备份、独立库恢复和恢复后回归均未执行。 [阶段 6 验收](docs/implementation/phase-6-acceptance.md) · [最终验收](docs/implementation/phase-7-acceptance.md)

后端采用 Java 25、Spring Boot 4.1.3、Spring Security、MyBatis-Plus 3.5.18.1 与 MyBatis XML。前端沿用 React 19.3.0、TypeScript 6.0.3、Vite 8.4.0 和 Ant Design 6.7.2。目标数据库为 **MySQL 9.7 LTS**，使用 Connector/J 26.10.0，迁移采用 Liquibase Community 5.0.4。官方迁移矩阵未明确列出本机 9.7.2 组合。 [真实 MySQL 执行状态](docs/implementation/mysql-9.7.2-integration.md)

## 启动与验收

从交付目录运行 `node .\deploy\windows\casecircuit.mjs start --mode health`，用同一脚本的 `status` 和 `stop` 检查与停止。此 Windows 同源 HTTPS 模式只需现有 Java 25 和 Node 24，运行 React 静态页面及健康诊断。默认地址是 `https://127.0.0.1:8443`。

核心业务学习使用开发工作区的 H2 合成数据和本机 Edge。按后端构建说明准备测试类路径后，可从 `frontend` 运行 `npm.cmd run test:browser:tickets`、`npm.cmd run test:browser:sla` 和 `npm.cmd run test:browser:collaboration`。附件在正式配置中默认禁用。 [本机启动与停止](docs/implementation/windows-native-deployment.md) · [用户操作](docs/implementation/user-guide.md)

从仓库根目录使用 Java 25 和 Node 24 构建。

```powershell
mvn -B -ntp -f backend/pom.xml package
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
```

## 业务与数据模型

工单从草稿、提交、分派进入处理状态，支持待办暂停、恢复、结案和符合条件的重开。SLA 依据版本化工作日历累计工作时间。组织角色和对象范围共同限制访问，数据库通过复合外键校验租户关系。业务和 Outbox 同事务落库，持久通知通过 SSE 提示客户端刷新。 [数据设计](docs/phase-0/05-DATABASE-DESIGN.md) · [MySQL 配置](docs/implementation/production-configuration.md)

## 验收与限制

本机交付历史记录为后端 67 项、前端 35 项测试通过，Windows HTTPS 启停和 73 个交付文件校验通过。阶段 6 在本机合成环境测得首页冷加载 JS 的 gzip 下载量下降 59.2%。阶段 7 H2 双进程验证与真实 MySQL 验收分开记录。Docker、Nginx 与 CI 只有配置及静态检查结果。生产附件扫描与存储权限未验收，正式上传及下载默认关闭。 [最终验收](docs/implementation/phase-7-acceptance.md) · [已知限制](docs/implementation/known-limitations.md)

## 许可证

项目自有代码及合成产品截图采用 [MIT License](LICENSE)。第三方组件遵循各自的许可证。 [第三方声明](THIRD-PARTY-NOTICES.md)

- [Windows 原生运行](docs/implementation/windows-native-deployment.md) · [部署手册](docs/implementation/deployment-guide.md) · [正式运行配置](docs/implementation/production-configuration.md)
- [发布前清单](docs/implementation/final-release-checklist.md) · [已知限制](docs/implementation/known-limitations.md) · [源码学习路线](docs/portfolio/source-code-learning-roadmap.md)
- [产品演示](docs/portfolio/product-demonstration-guide.md) · [中文简历](docs/portfolio/resume-project-cn.md) · [English résumé](docs/portfolio/resume-project-en.md) · [面试讲解](docs/portfolio/project-interview-guide.md)

### 产品截图

[深色通知中心](docs/screenshots/notification-dark.png) · [390 px 工单详情](docs/screenshots/ticket-mobile.png) · [浅色运营分析](docs/screenshots/analytics-light.png)

## 历史记录

- [阶段 6 验收](docs/implementation/phase-6-acceptance.md) · [本机 MySQL 迁移与权限](docs/implementation/phase-6-mysql-integration.md) · [开发者技术总结](docs/implementation/phase-6-developer-notes.md) · [阶段 7 发布前阻断项](docs/implementation/phase-7-release-blockers.md)

- [阶段 5 验收与集中待办](docs/implementation/phase-5-acceptance.md) · [阶段 5 开发者技术总结](docs/implementation/phase-5-developer-notes.md)

- [阶段 4 验收报告](docs/implementation/phase-4-acceptance.md) · [阶段 4 开发者技术总结](docs/implementation/phase-4-developer-notes.md)

- [阶段 3 验收报告与运行证据](docs/implementation/phase-3-acceptance.md)
- [工单领域设计](docs/implementation/ticket-domain-design.md) · [API 实施](docs/implementation/ticket-api-implementation.md) · [工单安全核验](docs/implementation/ticket-security-verification.md)

- [阶段 2 验收报告、目录和文件清单](docs/implementation/phase-2-acceptance.md)
- MySQL 9.7.2 预检
- MySQL 接入执行计划
- [真实 MySQL 集成验收](docs/implementation/mysql-9.7.2-integration.md)
- [MySQL 备份与恢复验证](docs/implementation/mysql-9.7.2-backup-recovery.md)
- [身份认证设计](docs/implementation/authentication-design.md)
- [租户隔离核验](docs/implementation/tenant-isolation-verification.md)
- [36 项权限的实现与暂缓状态](docs/implementation/rbac-verification.md)

- [后端启动与测试](backend/README.md)
- [前端启动与构建](frontend/README.md)
- [健康接口契约](docs/implementation/health-contract.md)
- [阶段 1 版本兼容记录](docs/implementation/compatibility.md)
- [阶段 1 验收报告](docs/implementation/phase-1-acceptance.md)

- [阶段 0 文档索引](docs/phase-0/README.md)
- [技术栈与版本](docs/phase-0/09-TECH-STACK-AND-VERSIONS.md)
- [开发路线与里程碑](docs/phase-0/10-ROADMAP-AND-MILESTONES.md)
