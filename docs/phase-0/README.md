# CaseCircuit 阶段 0 文档

**企业级服务请求与工单协作平台**  
Multi-Tenant Enterprise Service Request & Workflow Platform  
From Request to Resolution.

首个演示场景是企业内部 IT 服务台。请求者提交问题，调度员分派，处理人员反馈进展，组织管理员从真实工单数据核对 SLA 和人员负载。两家合成组织用于演示同一账号跨组织工作时的数据隔离。

系统采取 React + TypeScript SPA、Java 25 + Spring Boot 模块化单体、MySQL 8.4 LTS 与 Nginx 同源入口。产品路线为 23 周、每周约 8 小时，阶段 7 交付可以公开演示和实证讲解的作品。阶段 0 文件定义后续实现和验收口径。

| 文档 | 查阅内容 |
| --- | --- |
| [00 项目立项](00-PROJECT-CHARTER.md) | 产品目标、真实场景、成果证据 |
| [01 产品需求](01-PRODUCT-REQUIREMENTS.md) | 需求编号、功能与非功能、MVP、验收关联 |
| [02 角色与权限](02-ROLES-AND-PERMISSIONS.md) | 账号和成员关系、完整矩阵、对象范围和管理边界 |
| [03 业务流程](03-BUSINESS-WORKFLOWS.md) | 状态机、端到端流程、SLA 计时和调度 |
| [04 系统架构](04-SYSTEM-ARCHITECTURE.md) | 模块依赖、分层、事务、前端和运维 |
| [05 数据库设计](05-DATABASE-DESIGN.md) | ER 图、完整数据字典、索引、保留策略 |
| [06 API 规范](06-API-SPECIFICATION.md) | 接口目录、请求与响应、分页、并发错误约定 |
| [07 安全威胁模型](07-SECURITY-THREAT-MODEL.md) | 信任边界、威胁、防护与验收 |
| [08 测试与验收](08-TESTING-AND-ACCEPTANCE.md) | 分层验证、核心场景、环境与发布门槛 |
| [09 技术选型](09-TECH-STACK-AND-VERSIONS.md) | 版本、官方证据、兼容风险和候选组合 |
| [10 开发路线](10-ROADMAP-AND-MILESTONES.md) | 阶段 0–7、每周任务、交付和退出条件 |
| [11 风险与决策](11-RISKS-AND-DECISIONS.md) | 拟定决策、取舍、责任和待决项 |

需求范围以 01 为准，角色裁决以 02 为准，工单与 SLA 规则以 03 为准。05 和 06 分别定义这些规则在存储和 HTTP 层的约束，08 用编号关联功能与后续测试。涉及版本的实现决策以 09 的核验条件为准。
