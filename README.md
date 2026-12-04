# CaseCircuit

**From Request to Resolution.**

Multi-Tenant Enterprise Service Request & Workflow Platform

![Java 25](https://img.shields.io/badge/Java-25-214b77?style=flat-square)
![Spring Boot 4.1.3](https://img.shields.io/badge/Spring%20Boot-4.1.3-28604b?style=flat-square)
![React 19](https://img.shields.io/badge/React-19-214b77?style=flat-square)
![TypeScript 6](https://img.shields.io/badge/TypeScript-6-214b77?style=flat-square)
![MySQL 9.7 LTS](https://img.shields.io/badge/MySQL-9.7%20LTS-28604b?style=flat-square)
[![MIT License](https://img.shields.io/badge/License-MIT-4a5366?style=flat-square)](LICENSE)

[English](README.en.md) · [快速开始](docs/quickstart.md) · [架构与技术文档](docs/README.md) · [用户指南](docs/usage.md)

CaseCircuit 是一个多租户企业级服务请求与工单协作平台。请求者提交工单，调度员分派，处理人员按 SLA 跟进，组织管理者通过审计和运营分析了解响应与处理情况。深浅主题与响应式布局支持桌面和移动端。

<img src="docs/screenshots/notification-dark.png" width="940" alt="深色通知中心，包含一条合成工单分派通知"/>

## 核心功能

| 场景 | 能力 |
| --- | --- |
| 组织协作 | 登录、组织成员管理、RBAC 和对象级访问控制 |
| 工单处理 | 草稿、提交、分派、转交、回复、暂停与恢复、解决、结案与重开 |
| 服务时效 | 版本化 SLA 策略与工作日历，首次响应、解决时限、超时检测及任务追补 |
| 通知 | 同事务 Outbox、持久收件箱、SSE 实时更新与断线补领 |
| 运营与附件 | 运营趋势、时效与工作量分析，私有附件模块默认禁用 |

## 系统架构

```mermaid
flowchart LR
    UI["React + TypeScript"] -->|"HTTPS / JSON + SSE"| SEC["Spring Security"]
    subgraph APP["Spring Boot modular monolith"]
        SEC --> CORE["Identity, tenant, tickets, SLA, analytics"]
        SEC --> SSE["Notification inbox and SSE"]
        CORE --> SQL["MyBatis-Plus + MyBatis XML"]
        CORE --> OUT["Transactional outbox"]
        OUT --> SSE
        OUT --> SQL
        SSE --> SQL
        CORE --> FILES["Private attachments: disabled by default"]
    end
    SQL --> MYSQL[("MySQL")]
    LIQ["Liquibase: separate migration role"] --> MYSQL
```

图中为应用组件和依赖。Windows 本机 HTTPS 健康模式已验收，Docker Compose 与 Nginx 是独立的部署模板。 [架构设计](docs/architecture.md) · [数据库设计](docs/database.md) · [API](docs/api.md)

## 技术亮点

- **租户与对象隔离**。会话先核验当前组织成员及 RBAC，再判断请求者、处理人和组织范围。SQL 带租户条件，复合外键约束跨表关联。
- **并发工单与事务**。9 个状态、16 条转换覆盖服务流程。ETag 防止分派或编辑覆盖新版，幂等键承担安全重试。工单、历史、SLA 和 Outbox 由事务协调提交。
- **工作时间计量**。日历保留时区规则、班次与例外日期，SLA 周期绑定已发布的版本。等待请求者可暂停解决计时，重开有独立周期。
- **可靠通知与分析**。Outbox 持久化待发事件，收件唯一约束去重。SSE 提示刷新持久状态。服务器按租户做 SQL 聚合，React 分割路由和分析图表代码。

## 快速开始

安装 Java 25 和 Node.js 24，并在 Windows PowerShell 中从仓库根目录执行。Maven Wrapper 随源码提供。

```powershell
Push-Location backend
.\mvnw.cmd -B -ntp package
Pop-Location
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
node .\deploy\windows\casecircuit.mjs start --mode health
```

| 运行方式 | 用途 |
| --- | --- |
| Windows HTTPS 健康模式 | 已构建页面和健康检查，`status` 查看状态，`stop` 停止本次实例 |
| H2 核心业务演示 | 用开发测试类路径、合成数据及本机 Edge 运行工单、SLA 和通知剧本 |
| MySQL 运行配置 | 单独配置专用数据库、TLS 与最小权限账号，使用独立迁移账号管理 Liquibase |

[完整启动命令](docs/quickstart.md) · [MySQL 与容器配置](docs/deployment.md)

## 产品截图

<table>
<tr>
<td valign="top"><strong>浅色运营分析</strong><br/><img src="docs/screenshots/analytics-light.png" width="620" alt="浅色运营分析，合成数据"/></td>
<td valign="top"><strong>移动端工单 · 390 px</strong><br/><img src="docs/screenshots/ticket-mobile.png" width="220" alt="390 px 工单详情，附件功能关闭"/></td>
</tr>
</table>

截图使用隔离环境的合成数据。

## 质量与已知限制

记录的历史本机验收包括后端 67 项、前端 35 项、真实 MySQL 9.7.2 业务联调与 29 项迁移，以及 Windows HTTPS 启停。在本机 Edge 的阶段 6 冷加载对比中，首页 JS gzip 下载量下降 59.2%。这些数字不代表当前 CI 运行结果或生产容量。 [质量与测试](docs/quality.md)

`0.2.0-local` 面向学习、作品集和受限本机演示。生产部署、阶段 7 真实 MySQL 可靠性复验、真实加密备份和恢复尚未通过验收。正式附件扫描和存储权限待验证，上传和下载默认禁用。容器模板目前有静态检查证据。 [已知限制](docs/limitations.md)

## 许可证

项目自有源码及合成截图采用 [MIT License](LICENSE)，版权归 FREExuanwei（2026）。第三方组件继续遵循其各自的许可证。 [第三方声明](THIRD-PARTY-NOTICES.md)
