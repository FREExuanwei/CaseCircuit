# 阶段 1 健康接口

`GET /api/v1/health` 为公开的应用级探针。默认值和前端使用值均为 `probe=readiness`。另外支持 `probe=liveness`。就绪和存活由 Spring Boot `ApplicationAvailability` 独立计算。前端只将符合当前就绪请求的有效响应显示为“API 可用”。

成功响应为 HTTP 200、`application/json`，例如以下合成数据。

```json
{
  "data": {
    "service": "casecircuit-api",
    "status": "UP",
    "probe": "readiness",
    "checkedAt": "2026-11-29T03:00:00Z"
  },
  "meta": {
    "requestId": "00000000-0000-4000-8000-000000000001"
  }
}
```

成功与错误响应都有 `X-Request-Id` 和 `Cache-Control: no-store`。请求 ID 由服务生成，对应 `meta.requestId` 或错误体的 `requestId`。探针观测范围为应用进程，不包含数据库结论。

| HTTP | 错误码 | 条件 |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | 不支持的 `probe`，字段错误随 `errors` 返回 |
| 406 | `NOT_ACCEPTABLE` | 请求的响应媒体类型不可用 |
| 503 | `DEPENDENCY_UNAVAILABLE` | 应用无法满足所请求的探针状态 |

错误体为 `application/problem+json`，使用阶段 0 的统一字段。Spring 停止监听时由 Vite 或浏览器网络层报告连接失败。前端不会把代理错误页或缺少必要字段的响应当作后端健康数据。

开发 profile 提供 OpenAPI 3.1 和 Swagger UI。默认 profile 验证文档路径受到保护。探针在隔离且无数据源的启动环境运行。
