# CaseCircuit 部署指南

Windows 本机演示使用已构建的 Spring Boot JAR 和 React 静态产物，可通过同源回环 HTTPS 操作。Docker 与 Nginx 文件供后续受控运行。 [Windows 本机部署](windows-native-deployment.md) · [正式运行配置](production-configuration.md)

## 容器清单

| 文件 | 用途 |
| --- | --- |
| `deploy/docker/backend.Dockerfile` | 复制已验证 JAR，非 root Java 运行，健康检查覆盖内部 HTTP readiness |
| `deploy/docker/frontend.Dockerfile` | 复制静态构建与 Nginx 配置，非 root 运行 |
| `deploy/docker/nginx.conf` | HTTPS、单页深链接、健康转发、SSE 流式代理、哈希资源缓存 |
| `deploy/docker/compose.yaml` | 仅发布回环入口，注入凭据文件和证书 |
| `deploy/config/.env.example` | 可公开的部署变量说明 |
| `.dockerignore` | 限定镜像构建上下文为运行产物和容器模板 |

具备授权的主机需要 Docker Engine、Compose v2、可访问的专用 MySQL 账号与可信证书。为镜像核对维护版及镜像摘要后可用 `CASECIRCUIT_JAVA_IMAGE`、`CASECIRCUIT_NGINX_IMAGE` 固定镜像。将秘密文件放在受访问控制的目录，通过 Compose secrets 只读挂载。配置文件引用密码和证书的本机路径。文件的宿主权限须保证指定容器用户可读并限制其他访问。

```powershell
docker compose --env-file .runtime/container.env -f deploy/docker/compose.yaml config --quiet
docker compose --env-file .runtime/container.env -f deploy/docker/compose.yaml up --build -d
docker compose --env-file .runtime/container.env -f deploy/docker/compose.yaml ps
```

以上为部署主机上的操作。首次启动前使用独立迁移账号完成审批过的 Liquibase 迁移，随后以运行账号启动。Compose 默认使用 `172.30.77.0/24`，后端仅信任固定代理 IP `172.30.77.10` 转发的客户端地址。与部署主机网段重叠时同步修改网段、Nginx 固定 IP 和后端信任规则。后端网络需要到达指定 MySQL 服务，以及验证数据库证书所需的信任材料。

正式域名须同步配置 Nginx 的 `server_name` 和主机允许列表、TLS SAN 及 `CASECIRCUIT_ORIGIN`，并由部署方配置入口网络。保留同源 `/api/v1/` 路由及 SSE 所需的无缓冲转发。代理关闭访问日志以减少记录潜在业务参数，后端使用结构化日志及请求 ID。

模板仅有回环入口。默认关闭附件，未来启用时使用应用专用私有卷，确保卷权限、可信扫描器、健康探测与隔离状态完成部署验收。数据库属于独立持久化服务，镜像和构建上下文不保存数据库数据、备份、真实账号及私钥。

## 持续集成

`.github/workflows/ci.yml` 提供 Maven 回归和打包、npm 锁定安装、Vitest、TypeScript、Vite 构建及依赖检查。合并请求的依赖审查需要仓库启用依赖图。GitHub 工作流没有部署目标，当前记录以本机执行和文件静态检查为依据。启用远程工作流前核对 Actions 版本、镜像摘要和工作流实际运行结果。

## 本机核验

Windows 已使用生产静态构建与可执行 JAR，通过显式信任本次 PEM 的同源 HTTPS 验证健康检查、登录深链接、哈希缓存、未认证业务拒绝及两个项目进程停止。MySQL 模式另按授权验收。Compose、外部配置及工作流通过现有解析器的 YAML 解析和静态断言。当前主机未找到 Docker 和 Nginx，容器实际启动与 Nginx 语法检查留给受控部署环境。
