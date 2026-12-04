# CaseCircuit API

Java 25、Spring Boot、Spring Security、MyBatis-Plus、Liquibase 与 MySQL。各业务模块位于 `src/main/java/com/casecircuit`。

在 `backend` 目录使用 Maven Wrapper：

```powershell
.\mvnw.cmd -B -ntp package
java -jar .\target\casecircuit-api-0.2.0.jar
```

直接启动的默认入口为 `127.0.0.1:8080`，提供健康检查。运行真实业务需要显式配置 MySQL 或通过隔离 H2 测试类路径运行。回环开发的 `dev` profile 可查看 Swagger 和 OpenAPI。 [快速开始与 H2](../docs/quickstart.md) · [HTTP API](../docs/api.md) · [数据库及迁移](../docs/database.md)
