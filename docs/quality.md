# 测试与质量

以下数字来自 `0.2.0-local` 的历史本机验收：

| 范围 | 记录 |
| --- | --- |
| 自动化 | 后端 67 项，前端 35 项；TypeScript、Spring Boot 打包和 Vite 构建已通过 |
| MySQL | 阶段 6 的 MySQL 9.7.2 TLS、29 项迁移、核心工单与双租户联调已验证 |
| 安全 | 多租户、对象授权、RBAC 撤权、跨租户复合外键和附件禁用有对应验证 |
| 并发及恢复 | 验证提交编号、过期 ETag、幂等重放、事务回滚。隔离 H2 双进程验证 SLA 与 Outbox 追补 |
| 本机 HTTPS | Windows 上已验证健康模式、同源访问及受控启停 |
| 前端性能 | 阶段 6 本机 Edge 冷页面测试中，首页 JS gzip 传输量下降 59.2%；图表仍按需加载 |

性能数据源自本机合成小样本。CI 定义在 [GitHub Actions 工作流](../.github/workflows/ci.yml)，历史本机数字和工作流当前状态分别记录。继续复现测试可执行：

```powershell
Push-Location backend
.\mvnw.cmd -B -ntp test
Pop-Location
npm.cmd --prefix frontend test
npm.cmd --prefix frontend run typecheck
```

[H2 浏览器场景](quickstart.md#h2-核心业务演示) · [未完成的验收](limitations.md)
