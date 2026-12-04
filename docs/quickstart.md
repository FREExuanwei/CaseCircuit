# 构建与运行

## 要求

需要 Java 25 和 Node.js 24（含 npm）。仓库附 Maven Wrapper。Windows 同源 launcher 需要 JDK 的 `keytool`；H2 浏览器剧本使用本机安装的 Microsoft Edge 和锁定的 Playwright 依赖。

## 构建

在仓库根目录的 Windows PowerShell 中执行：

```powershell
Push-Location backend
.\mvnw.cmd -B -ntp package
Pop-Location
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
```

后端产物为 `backend/target/casecircuit-api-0.2.0.jar`，前端产物在 `frontend/dist`。两者均由这份源码构建。其他平台可使用后端的 `./mvnw` 和 `npm`。

## Windows HTTPS 健康诊断

```powershell
node .\deploy\windows\casecircuit.mjs start --mode health
node .\deploy\windows\casecircuit.mjs status
node .\deploy\windows\casecircuit.mjs stop
```

默认访问 `https://127.0.0.1:8443`。运行时生成本实例的本机证书，`status` 给出可显式信任的证书路径。默认 launcher 提供静态页面、连接诊断和健康探针；此模式无需 MySQL。 [运行选项](deployment.md)

## H2 核心业务演示

先完成上面的前端构建。从仓库根目录准备测试类路径，然后运行现有的浏览器剧本。

```powershell
Push-Location backend
.\mvnw.cmd -B -ntp test-compile dependency:build-classpath "-Dmdep.includeScope=test" "-Dmdep.outputFile=target/phase2-test-classpath.txt"
Pop-Location
npm.cmd --prefix frontend run test:browser:tickets
npm.cmd --prefix frontend run test:browser:sla
npm.cmd --prefix frontend run test:browser:collaboration
```

这些是自动化 Edge 场景，启动各自的应用和隔离 H2，生成合成租户、成员与工单，覆盖分派、SLA 和通知。协作场景的扫描器属于测试装配。剧本结束后停止临时进程，并在本地忽略目录生成证据。交互操作的顺序见[用户指南](usage.md)。

## MySQL 运行配置

在独立数据库环境设置专用 schema 和最小权限账号，使用 TLS 与受控凭据注入。Liquibase 用独立迁移账号先行执行待批准的迁移。完整变量与代理配置见[部署配置](deployment.md)。
