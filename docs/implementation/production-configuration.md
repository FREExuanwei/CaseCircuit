# 正式运行配置

正式运行使用 Spring Boot `mysql` profile 和项目专用 MySQL schema。数据库连接和运行账号由部署环境注入。公开示例使用保留域名和变量，敏感信息通过项目运行目录之外的机密管理机制或受保护的配置树注入。 [Spring Boot 配置树](https://docs.spring.io/spring-boot/reference/features/external-config.html#features.external-config.files.configtree)

| 环境 | 入口与数据库 | 安全配置 |
| --- | --- | --- |
| 开发 | Vite 回环地址，`dev` profile 为开发诊断 | 仅使用明确的开发授权和专用资源 |
| 自动化测试 | 测试类路径 `phase2-test`，进程内隔离 H2 | 测试账号、扫描器及可控时钟属于测试装配 |
| Windows 本机演示 | HTTPS 回环入口，`health` 或专用 MySQL 运行模式 | 按启动实例生成证书，附件和自助注册关闭 |
| 正式运行 | HTTPS 同源入口和 `mysql` | 专用最小权限运行账号，TLS 验证主机身份，必要时在单独批准的迁移维护窗口使用迁移账号 |

`deploy/config/application-production.example.yml` 是无凭据外部配置示例。使用已有 `application-mysql.yml` 绑定的 `CASECIRCUIT_DB_URL`、`CASECIRCUIT_DB_USER`、`CASECIRCUIT_DB_PASSWORD` 和 `CASECIRCUIT_ORIGIN`。JDBC URL 指向专用库，采用 `sslMode=VERIFY_IDENTITY` 和受信任的签发链。连接 URL 中使用独立变量注入凭据。内嵌 Swagger、自助注册和附件默认关闭，数据库迁移默认关闭。初始治理账号属于独立的受控初始化流程。

Cookie 为带 `Secure`、`HttpOnly`、`SameSite=Lax` 的 `__Host-cc_session`，路径为 `/`。浏览器使用与前端一致的 HTTPS 来源，写入请求还需通过 Origin 和 CSRF 检查。代理重建转发头，后端在受信代理范围内读取这些头。

正式日志使用结构化输出及请求 ID。管理员核查日志和持久化目录的宿主访问权限，避免部署平台、反向代理、自动化和构建记录收入密码、Cookie、Token 或附件内容。正式扫描能力接入并验证前保持 `casecircuit.attachments.enabled=false`。

## 凭据轮换

1. 由授权管理员为专用运行和迁移账号分别生成新凭据，记录用途和权限范围。
2. 经受控秘密通道更新配置。写入机密存储时限制到相关部署身份及人员。
3. 按维护窗口重启或切换实例，核验 TLS、健康检查、最小权限和业务回归。
4. 吊销旧凭据，复核旧凭据访问失败，更新机密记录。测试与正式环境使用不同凭据。
