# CaseCircuit Web

阶段 1 SPA 包含工作台和连接诊断。应用使用 Ant Design 主题、React Router、TanStack Query 和 Axios。请求与响应错误处理集中在 `src/shared/api`，健康查询、校验与页面位于 `src/features/health`。

阶段 1.5 将深蓝配色设为默认主题。顶部可切换至浅色，偏好通过本机浏览器保存。两个主题共用语义色板、间距和组件层级。

阶段 2 从侧栏的“组织访问”进入登录、组织、成员和角色工作区。个人中心与平台治理在认证后的导航中显示。API 会话与组织权限由服务端核验。

## 视觉基础

- [主题配置](src/app/theme.tsx) 将同一组语义色映射到 CSS 变量与 Ant Design 的全局及组件 tokens。表格、筛选控件、弹层和统计组件可沿用该配置。
- [全局样式](src/app/styles.css) 定义字号层级、容器宽度、间距、圆角、键盘焦点和响应式断点。业务区块可复用 `cc-surface` 和 `cc-panel-heading`，图表区域沿用区块底色、分隔线与语义状态色。
- 工作台展示真实健康检查的服务名和时间。连接诊断在同一链路面板下补充请求 ID，并沿用原来的网络错误和重试行为。

## 开发与构建

使用 Node.js 24 LTS。从 `frontend` 打开 PowerShell。首次从 npm 官方 registry 安装项目锁定的依赖。

```powershell
npm.cmd ci --cache=../.cache/npm --ignore-scripts
npm.cmd --cache=../.cache/npm run dev
```

访问 `http://127.0.0.1:5173/`。Vite 将同源 `/api/v1` 转发到 `http://127.0.0.1:8080`。后端端口有变化时，复制 [.env.example](.env.example) 为 `.env.local` 并调整 `CASECIRCUIT_API_PROXY`，然后重启 Vite。生产部署由同源入口处理相同路径。

```powershell
npm.cmd --cache=../.cache/npm run typecheck
npm.cmd --cache=../.cache/npm test
npm.cmd --cache=../.cache/npm run build
npm.cmd --cache=../.cache/npm run preview
```

预览地址为 `http://127.0.0.1:4173/`。进入 `/health` 可查看后端请求 ID。停止后端后点“重新检查”可观察连接错误。重启后端并再次检查会发出新请求。具体见 [阶段 1 验收报告](../docs/implementation/phase-1-acceptance.md)。

## 阶段 2 浏览器验收

按 [后端验证说明](../backend/README.md#验证) 生成测试类路径，构建前端后运行脚本。脚本使用项目锁定的 Playwright、已安装的 Microsoft Edge、环回 Vite 生产预览和隔离 H2，并将截图与检查点保存到 `../.integration/`。

```powershell
npm.cmd run build
npm.cmd run test:browser
```

[阶段 2 验收报告](../docs/implementation/phase-2-acceptance.md)
