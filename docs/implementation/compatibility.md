# 阶段 1 版本兼容记录

核验日期为 2026-11-29（Asia/Shanghai）。采用阶段 0 批准的依赖版本。证据来自 Context7、官方版本和包元数据，以及 Maven 解析、npm 锁定安装、测试和运行结果。

## 后端

| 依赖或工具 | 实际解析版本 | 验证 |
| --- | --- | --- |
| Java / Maven | Oracle JDK **25.0.1** LTS、Maven **3.9.16**、Maven Wrapper **3.3.4** | Boot 4.1.3 官方兼容 Java 17–27。已在本机 JDK 编译 release 25、测试和运行。计划中的 Temurin 25.0.5+8 仍是环境推荐基线。 [Boot 要求](https://docs.spring.io/spring-boot/4.1/system-requirements.html) · [Maven Wrapper](https://maven.apache.org/tools/wrapper/) |
| Spring | Spring Boot **4.1.3**、Spring MVC **7.0.11**、Spring Security **7.1.3**、Actuator **4.1.3** | Boot BOM 对齐。真实 HTTP 验证了启动、公开探针和安全拒绝。 [BOM](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html) |
| 验证 | Jakarta Validation **3.1.1**、Hibernate Validator **9.1.6.Final** | 真实请求验证未知探针的 400 与错误字段。 [BOM](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html) |
| MyBatis | MyBatis‑Plus Boot 4 Starter **3.5.18.1**、MyBatis **3.5.19**、MyBatis‑Spring **4.1.0** | 官方构建基线为 Boot 4.1.0。本次用 Boot 4.1.3 加载 SqlSessionFactory，解析项目指定路径的 Mapper XML，并对 H2 执行参数绑定查询。 [MP 构建](https://raw.githubusercontent.com/baomidou/mybatis-plus/v3.5.18.1/build.gradle) |
| OpenAPI | springdoc **3.2.1**、Swagger UI **5.35.1**、输出 OpenAPI **3.1** | 官方矩阵覆盖 Boot 4.1，HTTP 测试验证开发 profile 的契约输出，默认配置受保护。 [springdoc](https://springdoc.org/) |
| 测试 | Spring Boot Test **4.1.3**、JUnit Jupiter **6.0.3**、Mockito **5.23.0**、H2 **2.4.240** | 均由 Boot 版本管理。H2 只在测试范围，JUnit 使用隔离内存连接；Mockito agent 只用于测试 JVM。 [BOM](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html) · [H2 内存连接](https://h2database.com/html/features.html#in_memory_databases) |

Maven 的详细依赖树写入 `backend/target/dependency-tree.txt`。完整解析中出现由 BOM 管理的传递版本和重复节点，没有 `omitted for conflict` 条目。本次 HTTP 和 XML 结果只确认已执行的技术路径。Flyway、Liquibase、MySQL Connector/J 与真实 MySQL 迁移兼容性留待数据库里程碑。

## 前端

| 依赖或工具 | 实际解析版本 | 验证 |
| --- | --- | --- |
| Node.js / npm | Node.js **24.20.0 LTS**、npm **11.19.0** | 现有版本通过项目及依赖的 engines 约束、锁定安装、测试和生产构建。Node 24.22.3 保留为阶段 0 推荐补丁。 [Node 发行](https://nodejs.org/en/blog/release/v24.20.0) · [Vite 8 要求](https://vite.dev/blog/announcing-vite8) |
| React / Vite / TypeScript | React、React DOM **19.3.0**、Vite **8.4.0**、React 插件 **6.3.0**、TypeScript **6.0.3** | 已完成类型检查、组件测试、生产构建与浏览器渲染。 [React 版本](https://react.dev/versions) · [Vite 发布](https://github.com/vitejs/vite/releases/tag/v8.4.0) · [TypeScript 发布](https://github.com/microsoft/TypeScript/releases) |
| Ant Design | **6.7.2** | Ant Design 6 官方支持 React 19。主题、按钮和路由页面完成组件测试与浏览器验证。 [版本记录](https://ant.design/changelog/) · [兼容性说明](https://ant.design/docs/react/migration-v6/) |
| 路由、请求与图表 | React Router **8.5.3**、TanStack React Query **5.108.4**、Axios **1.21.1**、ECharts **6.1.0** | 路由、查询和 Axios 完成联调。ECharts 作为已锁定依赖，图表由阶段 5 接入。 [React Router](https://github.com/remix-run/react-router/releases/tag/react-router%408.5.3) · [TanStack Query](https://github.com/TanStack/query/releases) · [Axios](https://github.com/axios/axios/releases/tag/v1.21.1) · [ECharts](https://github.com/apache/echarts/releases/tag/6.1.0) |
| 测试和类型 | Vitest **5.1.2**、React Testing Library **16.3.3**、DOM Testing Library **10.4.2**、jsdom **29.1.1**、React 类型 **19.2.7**、React DOM 类型 **19.2.3** | 依赖锁定并执行测试。浏览器联调使用本机 Edge。 [Vitest](https://github.com/vitest-dev/vitest/releases/tag/v5.1.2) · [React Testing Library](https://github.com/testing-library/react-testing-library/releases/tag/v16.3.3) |

直接依赖均使用发布版的精确版本，npm 传递依赖由 [package-lock.json](../../frontend/package-lock.json) 锁定。Java 和 Node 的实际补丁差异已通过本阶段构建验证，阶段 0 的推荐补丁照原文保留。
