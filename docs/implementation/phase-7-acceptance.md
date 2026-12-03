# CaseCircuit 阶段 7 最终验收

2026-12-03。**`0.2.0-local` 正式结束计划内核心业务开发。** 本版本用于受限本机演示、个人学习及作品集展示。阶段 6 的真实 MySQL 验收结论保留；阶段 7 完成安全加固、隔离回归、Windows 原生 HTTPS 和本机交付。最后一次真实库核验超时，完整生产部署条件尚未满足。

## 最终交付分级

| 层级 | 判定 | 证据与缺口 |
| --- | --- | --- |
| A 开发及本机演示 | 可交付受限本机演示，未达到完整 A 级 | 阶段 6 真实库主链路和阶段 7 隔离业务、原生匿名 HTTPS 已通过。新版真实库连接未通过，可靠性用例未进入 |
| B 公开源码 | 未达到 | 完整 A 级和项目许可证尚未满足。源码公开发布尚无当前授权 |
| C 正式生产 | 未达到 | 未取得本轮真实备份恢复、实际目标环境、正式附件运行权限和真实库新增可靠性证据 |

## 数据库

- **既有真实结果**：阶段 6 本机 TLS 与 MySQL 9.7.2 已核对，`casecircuit_test` 最后已验证迁移历史 **29 项**。本次未调整现有专用账号权限。
- **阶段 7 真实 TLS 复验超时**：经明确批准重开本机终端一次，收到两个专用账号的隐藏输入回执。17:02（UTC+08:00），应用在 TLS 会话核验处报告 `CommunicationsException`，浏览器驱动等待连接回执超时。随后只读查到 `MySQL` 服务为 **STOPPED**，本机 3306 无监听。服务停止的原因未确认。本轮未再次连接、重开终端或启动服务。
- **未执行**：真实库可靠性用例、快照备份、真实 DPAPI 校验、独立恢复和恢复后回归。未创建恢复库或账号，未修改、清空或重建原库。阶段 7 测试进程退出回执为 0 个活动进程。Windows 原生 HTTPS 与既有构建成果沿用此前通过记录。
- **备份工具已验证**：MySQL 9.7.2 客户端版本与参数、受限 SQL 导入边界和合成 DPAPI CurrentUser 往返通过。附件文件不在数据库快照范围。真实恢复库通过应用读取仍需单独批准限定运行账号。

[真实迁移历史](phase-6-mysql-integration.md) · [可靠性专项](phase-7-reliability-verification.md) · [备份恢复手册](mysql-backup-restore-guide.md) · [备份历史](mysql-9.7.2-backup-recovery.md)



## 安全、架构与原生运行

| 范围 | 判定 |
| --- | --- |
| Bouncy Castle | 最小项目级修复至 `org.bouncycastle:bcprov-jdk18on:1.85`。原 1.84 的两项公告复查消失。用原版本生成的合成 Argon2 哈希完成认证兼容验证 |
| 附件 | 正式环境配置默认关闭，开启同时需要真实扫描器。隔离 HTTP 回归和 Edge 核对授权用户仍不能上传、下载，工单正常。无可验证扫描器，生产 ACL 未验收，原文件权限保持原状 |
| Windows 原生 | 打包 JAR 与 React 产物在同源 HTTPS 回环通过匿名就绪、深链接、静态缓存及鉴权。项目脚本确认 Node 与 Java 身份并停止两个进程。实际运行模式为 `health` |
| Docker / Nginx | 配置模板和静态审查已完成。本机未识别 Docker 与 Nginx 可执行文件，未运行容器部署 |
| CI | 已准备 GitHub Actions 工作流。未创建 Git 仓库或推送，远程 CI 未执行 |
| 前端 | Vitest **35** 项、TypeScript 检查、Vite 构建通过。入口 299.42 kB，gzip 94.65 kB；运营图表按需 526.14 kB，gzip 179.52 kB，保留唯一 500 kB 提醒 |
| 后端 | **67** 项通过，零失败，Spring Boot 0.2.0 执行 JAR 打包成功。覆盖新版认证、附件禁用和恢复 SQL 边界 |
| 敏感信息 | 运行包使用文件允许列表，不打包运行日志、备份、私有附件、密码文件或未审查目录。项目仓库未初始化。公开源码包未生成 |

[安全审查](phase-7-final-security-audit.md) · [本机原生部署](windows-native-deployment.md) · [部署配置](deployment-guide.md) · [前端实测](phase-6-frontend-optimization.md)

## 隔离 Edge、截图及交付

Edge 158.0.4370.45 已在隔离 H2 验证两租户及角色会话、SLA 工作日历、提交分派、SSE 推送、离线补领、暂停恢复、结案重开，以及 390 px 附件禁用和浅色运营分析。专项的实际执行与剩余项见可靠性记录。原阶段 6 的真实库截图及验收记录保留。

隔离 H2 双 JVM 中，实际终止应用进程后验证了未提交通知回滚、SLA 和 Outbox 重启补偿及两类候选竞争。SSE 已订阅状态与权限撤销的完整专项仍有上述未通过的隔离用例和未执行的 MySQL 用例。 [可靠性测试结果](phase-7-reliability-verification.md)

[深色通知](../screenshots/notification-dark.png) · [移动端工单](../screenshots/ticket-mobile.png) · [浅色分析](../screenshots/analytics-light.png)

截图来自本阶段的本机隔离合成场景，移动端明确显示附件功能关闭。

交付目录为 `delivery/CaseCircuit-0.2.0-local`。交付标识为 `0.2.0-local`，保留已验收的 0.2.0 JAR 和 React 生产产物，以及 Windows 运行脚本、安全配置、部署模板、指南、截图与 SHA-256 文件清单。Windows 启停沿用此前通过的健康模式记录，业务演示沿用开发工作区的 H2 入口。

[用户指南](user-guide.md) · [管理员指南](administrator-guide.md) · [开发者笔记](phase-7-developer-notes.md) · [仓库架构图](current-architecture.md) · [发布清单](final-release-checklist.md)

## 项目历程

| 阶段 | 记录 |
| --- | --- |
| 0–1 | 产品与架构设计、技术栈和健康/接口工程底座 |
| 2 | 身份、组织和多租户权限，15 项真实 MySQL 基线 |
| 3–5 | 工单、SLA、Outbox、附件和运营分析 |
| 6 | MySQL 9.7.2 增量迁移和真实浏览器联调、前端性能与附件安全 |
| 7 | 最终安全修复、隔离回归、Windows 本机运行及交付。真实库备份、恢复与最终生产条件仍有限制 |

作品集中提供分时长项目讲解、双语简历、演示和面试问答。[中文简历](../portfolio/resume-project-cn.md) · [英文简历](../portfolio/resume-project-en.md) · [源码学习路线](../portfolio/source-code-learning-roadmap.md) · [项目讲解](../portfolio/project-interview-guide.md)
