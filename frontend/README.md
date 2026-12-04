# CaseCircuit Web

React、TypeScript、Vite、Ant Design、TanStack Query 和 Axios。语义主题在 [theme.tsx](src/app/theme.tsx) 和 [styles.css](src/app/styles.css)，客户端请求语义位于 [shared/api](src/shared/api)。

从 `frontend` 执行：

```powershell
npm.cmd ci
npm.cmd run dev
npm.cmd test
npm.cmd run typecheck
npm.cmd run build
```

Vite 开发端口为 5173，同源 `/api/v1` 默认代理到回环后端 8080。可用 [.env.example](.env.example) 所示的 `CASECIRCUIT_API_PROXY` 指定后端地址。生产构建写入 `dist`，由同源入口提供静态文件及 API 代理。 [启动与 H2](../docs/quickstart.md) · [用户指南](../docs/usage.md) · [质量摘要](../docs/quality.md)
