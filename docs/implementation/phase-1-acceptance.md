# CaseCircuit 阶段 1 验收报告

验收日期为 2026-11-29（Asia/Shanghai）。阶段 1 实现前后端基础和应用健康链路。启动、实际 HTTP、前端路由、错误恢复及生产构建满足本阶段范围。

## 交付结构

```text
CaseCircuit/
├── .gitignore
├── README.md
├── backend/
│   ├── .mvn/
│   │   ├── central-settings.xml
│   │   └── wrapper/maven-wrapper.properties
│   ├── mvnw
│   ├── mvnw.cmd
│   ├── pom.xml
│   ├── README.md
│   └── src/
│       ├── main/java/com/casecircuit/
│       │   ├── CaseCircuitApplication.java
│       │   ├── common/{health,infrastructure,web}/
│       │   └── identity, tenant, permission, ticket, workflow,
│       │       sla, notification, analytics, audit, attachment/
│       ├── main/resources/{application.yml,application-dev.yml}
│       └── test/{java,resources}/
├── frontend/
│   ├── .env.example
│   ├── .npmrc
│   ├── index.html
│   ├── package.json
│   ├── package-lock.json
│   ├── tsconfig.json
│   ├── vite.config.ts
│   ├── README.md
│   └── src/{app,features/health,shared/api,test,main.tsx}
└── docs/
    ├── phase-0/
    └── implementation/
        ├── compatibility.md
        ├── health-contract.md
        └── phase-1-acceptance.md
```

业务模块使用包声明保留边界。现有应用逻辑在 `common/health/application`，领域值类型在 `common/health/domain`，Web 控制器和契约在 `common/health/web`、`common/web`。配置与适配在 `common/infrastructure`。数据访问由 MyBatis Starter 和 XML 在测试环境接通，后续业务 Mapper 可沿用相同映射约定。

## 实际结果

| 验收项目 | 结果与证据 |
| --- | --- |
| Maven Wrapper、依赖解析 | Wrapper 打印 3.9.16；详细依赖树生成到 `backend/target/dependency-tree.txt`，主要依赖见 [兼容记录](compatibility.md) |
| 后端编译、打包、单元测试 | Maven 编译 release 25，生成可运行 JAR。后端共 9 项测试，0 失败、0 错误、0 跳过 |
| Boot 启动、健康、异常和安全 | 真实 HTTP 验证就绪 200、正在拒绝流量时 503、未知探针 400、不支持的响应媒体类型 406、未开放路由 401、开发 OpenAPI 文档 |
| MyBatis XML | 测试专用 H2 内存数据源完成 Mapper 加载和参数绑定执行。应用 JAR 不含 H2、MySQL 驱动、Flyway 或 Liquibase |
| npm 依赖、类型、单元、路由、API | 固定版本安装与 TypeScript 检查通过。Vitest 7 项测试通过，覆盖两条路由、错误恢复、格式校验和探针语义 |
| Vite 构建 | 生产构建完成，开发与生产预览代理均收到真实后端响应。主 JS 资源约 537 kB，构建提示超过默认 500 kB 提醒阈值 |
| 真实浏览器 | Edge 158 上完成工作台导航、诊断、连接失败和手动恢复，浏览器请求序列为 **200 → 502 → 200**。核对恢复后请求 ID 更新，390px 视口横向无溢出 |
| 约束 | 真实 MySQL、迁移工具执行、Docker 启动、生产部署属于未执行项。阶段 0 业务文档内容保留 |

浏览器联调由回环端口中的 Vite 和打包后的 Spring Boot 提供服务。先打开工作台和诊断页核对成功响应，再停止本次启动的后端进程并重试，确认页面显示“无法连接 API”。在同一端口重新启动后端并再次点击“重新检查”，页面读取到新响应和请求 ID。该轮联调进程结束后已关闭。

## 环境和后续事项

- 本机检查得到 Windows 11（10.0.26300）、Java 25.0.1、Maven 3.9.16、Node.js 24.20.0、npm 11.19.0、Git 2.55.0.windows.5。Docker 与 Compose 在当前环境未检出可用命令。
- 经用户批准，依赖来自 Maven Central 和 npm 官方 registry。项目内 `.cache/` 保存依赖与 Wrapper 缓存，`.integration/` 保存临时浏览器日志和截图，缓存、构建目录和本地环境文件已配置忽略规则。
- 文件变更限于 CaseCircuit。本次使用临时 PowerShell 进程设置 Wrapper 缓存位置，使用本机回环地址运行测试。系统 PATH、JAVA_HOME、全局依赖、Windows 设置和其它项目均未变更。Git 仅执行版本查询。
- 阶段 0 路线原将 MySQL 8.4 与迁移工具冒烟列在阶段 1。按阶段 1 的运行边界，当前验证到 H2、XML 绑定与应用启动。MySQL 方言、迁移校验和失败恢复仍须在后续数据库里程碑确认。
- UI 主包体积优化、真实 MySQL、Docker/Testcontainers、Flyway/Liquibase 最终选择和本机推荐补丁上的独立复验尚待后续阶段。当前已验证的 Java 25.0.1、Node.js 24.20.0 构建组合可用于阶段 1。

复现命令见 [后端启动](../../backend/README.md) 和 [前端启动](../../frontend/README.md)。探针范围和响应示例见 [健康契约](health-contract.md)。
