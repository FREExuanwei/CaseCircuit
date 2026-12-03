# 阶段 2 身份认证

## 会话与 API

沿用阶段 0 ADR-03 的同源服务端会话。SPA 发往同一来源的 `/api/v1`，会话保存在单 JVM。生产 Cookie 为 `__Host-cc_session`，带 `Secure`、`HttpOnly`、`SameSite=Lax`、`Path=/`，没有 `Domain`。闲置期限 30 分钟，绝对期限 8 小时，服务重启后需重新登录。H2 联调通过测试 classpath 使用不同名称的回环 HTTP Cookie。

| 入口 | 行为 |
| --- | --- |
| `GET /auth/csrf` | 获取会话绑定的 CSRF 头名和 token，供当前写请求使用。Spring 使用带遮掩的 token。 |
| `GET /auth/registration`、`POST /auth/register` | 查询公开注册开关和按配置注册普通账户。默认关闭。 |
| `POST /auth/login` | 以规范化邮箱登录。成功时轮换会话 ID 和旧 CSRF token。 |
| `GET /auth/session`、`GET /users/me` | 返回当前会话的用户投影与自我账户信息。账户启用状态和会话版本在请求中重新核对。 |
| `PATCH /users/me` | 只接受显示名称修改。未知 JSON 字段返回 400。 |
| `POST /users/me/change-password` | 验证旧密码、写入新哈希并增加会话版本。当前会话随后销毁，其他旧会话下次请求失败。 |
| `POST /auth/logout` | 销毁当前会话，受同一 Origin 和 CSRF 规则保护。 |

认证失败返回统一 `401 AUTH_REQUIRED`。不符合 Origin 或 CSRF 要求的写请求返回 `403 CSRF_INVALID`。所有响应使用 `no-store`，错误体和结构化日志可通过请求 ID 关联。退出、角色变化和组织切换后，前端清理相应查询状态并按端点权限重新读取。浏览器持久化仅使用主题偏好。

## 密码、限流和账户初始化

- 使用 Spring Security Argon2id，参数为 19,456 KiB、2 次迭代、并行度 1、16 字节随机盐和 32 字节哈希。密码 12–128 个 Unicode 码点、UTF-8 至多 512 字节。哈希参数随编码储存，登录可用条件更新升级较旧参数。目标运行环境的耗时与资源基准留待负载验收。
- 认证检查对未知邮箱使用哑哈希。登录每分钟最多 8 次/账号、40 次/IP；注册 4 次/邮箱、12 次/IP。单 JVM 全部认证桶合计 240 次/分钟，最多同时计算 4 个密码哈希。限流返回 429 和 `Retry-After`。可信反代须覆盖 `X-Forwarded-For`，后端的 MySQL 运行 profile 只接受来自本机反代的地址信息。
- 正式开通使用 `mysql,bootstrap` 和受控的本地环境变量。该运维 profile 可以显式引导平台管理员；注册 API 只创建普通账户，拒绝客户端提供权限属性。邀请绑定已认证账户的邮箱，使用一次性摘要和 48 小时有效期。
- 用户 DTO、会话响应和组织成员目录均不含密码哈希、会话版本或一次性邀请码。创建邀请仅在该操作的响应中显示令牌。登录日志记录结果和必要的内部 ID。审计记录由独立权限保护。

## 与阶段 0 契约的扩展

API 增加 `GET /auth/registration`、`GET /auth/session` 和 `POST /tenants/{tenantId}/me/leave`。它们支持默认关闭注册的界面、会话恢复和主动退出。邮箱恢复、SSO、MFA 与对外演示注册政策仍按阶段 0 的后续范围处理。

[阶段 0 API](../phase-0/06-API-SPECIFICATION.md) · [安全威胁模型](../phase-0/07-SECURITY-THREAT-MODEL.md) · [Spring Security 会话](https://docs.spring.io/spring-security/reference/7.1/servlet/authentication/session-management.html) · [Spring Security CSRF](https://docs.spring.io/spring-security/reference/7.1/servlet/exploits/csrf.html)
