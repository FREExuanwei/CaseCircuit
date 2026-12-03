# CaseCircuit API

阶段 2 增加身份认证、组织与成员、角色授权和平台治理。在阶段 1 的健康与 Web 契约基础上，`identity`、`tenant`、`permission` 和 `audit` 模块提供业务能力。

## 在 Windows 本地运行

使用 Java 25。从 `backend` 目录打开 PowerShell。Maven Wrapper 固定 3.9.16，下面的 Maven 分发、依赖和产物均落在项目内。`MAVEN_USER_HOME` 仅在当前 PowerShell 进程内设置。

```powershell
$env:MAVEN_USER_HOME = [System.IO.Path]::GetFullPath('../.cache/maven')
.\mvnw.cmd -B -ntp -s .mvn/central-settings.xml -gs .mvn/central-settings.xml "-Dmaven.repo.local=$env:MAVEN_USER_HOME/repository" package
java -jar .\target\casecircuit-api-0.2.0.jar
```

应用绑定 `127.0.0.1:8080`。需要改变端口时，在启动参数增加 `--server.port=<端口>` 并同步更新前端代理目标。

- `GET /api/v1/health` 使用真实 Spring 就绪状态。
- `GET /api/v1/health?probe=liveness` 读取存活状态。
- 使用 `--spring.profiles.active=dev` 启动时，`/v3/api-docs` 和 `/swagger-ui.html` 可在后端回环地址访问。
- 默认 profile 提供应用健康诊断，测试 classpath 提供隔离 H2。生产 JAR 含 Connector/J 与 Liquibase，H2 保持测试依赖。
- `mysql` profile 从本机进程的 `CASECIRCUIT_DB_URL`、`CASECIRCUIT_DB_USER`、`CASECIRCUIT_DB_PASSWORD` 和 `CASECIRCUIT_ORIGIN` 读取连接参数，Cookie 要求同源 TLS。仅在批准迁移时额外使用 `migrate` profile 和独立的 `CASECIRCUIT_MIGRATION_USER`、`CASECIRCUIT_MIGRATION_PASSWORD`。 实际数据库操作计划

## 验证

上面的 `package` 会运行单元测试、HTTP 集成、MyBatis XML 和隔离迁移测试。只跑测试时改用 `test`。测试报告位于 `target/surefire-reports/`。依赖缓存后可增加 `-o`。

从本目录生成真实浏览器验收使用的测试类路径，然后转到 `frontend` 的浏览器验收命令。

```powershell
$env:MAVEN_USER_HOME = [System.IO.Path]::GetFullPath('../.cache/maven')
.\mvnw.cmd -B -ntp -s .mvn/central-settings.xml -gs .mvn/central-settings.xml "-Dmaven.repo.local=$env:MAVEN_USER_HOME/repository" test-compile dependency:build-classpath "-Dmdep.includeScope=test" "-Dmdep.outputFile=target/phase2-test-classpath.txt"
```

[阶段 2 验收](../docs/implementation/phase-2-acceptance.md) · [健康接口](../docs/implementation/health-contract.md) · [阶段 1 版本兼容性](../docs/implementation/compatibility.md)
