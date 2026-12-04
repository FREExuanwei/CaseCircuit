# 身份认证与多租户安全

- **会话与写请求**。Spring Security 使用服务端会话。HTTPS 部署中的会话 Cookie 为 `Secure`、`HttpOnly`、`SameSite=Lax`，业务写请求还需通过 Origin 和 CSRF 检查。密码使用 Argon2 哈希；登录失败受限流约束。
- **成员与动作**。先核对有效用户和组织成员关系，再应用组织内角色与权限。平台治理权限单独判断。服务端计算工单本人、处理人或组织可见范围，前端可见性只用于提示。
- **数据约束**。查询带租户范围，关联目标用复合外键校验。状态修改及后台投递在事务内重查成员、状态和权限，通知读取也复核对象访问。
- **运行边界**。MySQL 运行账号与迁移账号分离，连接使用 TLS。生产注册、附件上传和下载默认关闭。对附件启用另有可信扫描、私有存储和授权门禁。

[Spring Security 配置](../backend/src/main/java/com/casecircuit/common/infrastructure/SecurityConfiguration.java) · [数据库](database.md) · [附件边界](attachments.md) · [部署配置](deployment.md)
