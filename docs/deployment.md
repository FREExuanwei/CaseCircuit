# 运行与部署

## Windows 同源入口

完成[构建](quickstart.md)后，从仓库根目录用 launcher 管理项目实例。

```powershell
node .\deploy\windows\casecircuit.mjs start --mode health
node .\deploy\windows\casecircuit.mjs status
node .\deploy\windows\casecircuit.mjs stop
```

默认同源地址是 `https://127.0.0.1:8443`，后端回环端口为 18080。可以在 `start` 加 `--port`、`--api-port` 以及 `--instance`。给 `status`、`stop` 使用相同的实例名。状态包含进程身份、健康探针及公开的本机证书路径，可用 `curl.exe --cacert <certificate> https://127.0.0.1:8443/api/v1/health` 显式信任该证书。停止只作用于确认身份的项目进程。若端口占用，换用该环境的空闲回环端口后再启动。

## MySQL 运行配置

`mysql` profile 使用项目专用 MySQL schema 和最小权限运行账号。JDBC URL 推荐 `sslMode=VERIFY_IDENTITY` 和受信任签发链。使用本机安全方式注入 `CASECIRCUIT_DB_URL`、`CASECIRCUIT_DB_USER`、`CASECIRCUIT_DB_PASSWORD` 和同源 `CASECIRCUIT_ORIGIN`。公开环境示例使用保留域名和秘密文件路径。 [配置示例](../deploy/config/application-production.example.yml) · [Compose 变量模板](../deploy/config/.env.example)

在经过授权的维护窗口，使用 `migrate` profile 和单独迁移身份执行 Liquibase。迁移账号分别由 `CASECIRCUIT_MIGRATION_USER` 与 `CASECIRCUIT_MIGRATION_PASSWORD` 注入。运行模式默认关闭迁移、注册及附件。在 Windows 上选择 `start --mode mysql` 前应准备上述配置和数据库连接。TLS、业务及生产凭据需要在实际目标主机分别验收。 [安全规则](security.md)

## Compose 与 Nginx

[Compose 模板](../deploy/docker/compose.yaml) 使用预先构建的 JAR 与 React 静态文件。准备受保护的变量、凭据文件和证书，部署前先用 `docker compose --env-file <config> -f deploy/docker/compose.yaml config --quiet` 核对。部署主机需要 Docker Engine、Compose v2、目标 MySQL TLS 信任及安全的入口配置。

[Nginx 模板](../deploy/docker/nginx.conf) 提供 HTTPS、SPA 深链接、静态资源缓存及无缓冲 SSE。使后端只信任选定的反向代理，并保持浏览器来源与应用允许来源一致。公开域名需单独配置证书、网络与回退。当前模板只有静态配置检查证据。 [验收范围](quality.md)
