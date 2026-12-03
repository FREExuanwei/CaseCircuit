# 技术栈与精确版本

**官方资料核验日期**　2026-11-27（Asia/Shanghai）

**后续决策，2026-11-30**　CaseCircuit 的目标数据库调整为 **MySQL 9.7 LTS**，当前本机 **9.7.2** 为优先验证候选。保留 Connector/J **26.10.0** 和 Spring Boot **4.1.3**。阶段 2 保留 Liquibase Community **5.0.4** 单一迁移实现，真实 9.7.2 集成及恢复待授权和执行。表格中的 8.4 组合保留为阶段 0 的历史基线。 [版本调整 ADR](11-RISKS-AND-DECISIONS.md#adr-11--mysql-97-lts) · 官方兼容性和只读预检

阶段 0 以 Context7 定位官方项目文档，用发布记录、兼容矩阵、依赖表和包元数据核对版本。下表列设计候选及 BOM 结果。支持矩阵直接列出的范围称为“官方支持”，由依赖约束推得的结论称为“资料相容”。阶段 1 在隔离环境验证解析、启动及引擎行为后冻结依赖。版本选择使用正式发行版。

## Java 与数据库

| 技术 | 推荐版本与首期职责 | 官方支持、兼容性与替代 |
| --- | --- | --- |
| Java | **Eclipse Temurin JDK 25.0.5+8 LTS**，开发、CI 与运行，编译 release 25 | Oracle 发布 25.0.5 更新，Adoptium 提供 Temurin 构建。Boot 4.1.3 官方声明兼容 Java 17–27。Java 21 LTS 可用作 JDK 专属构建问题的诊断基线。 [Oracle](https://www.oracle.com/java/technologies/javase/25-0-5-relnotes.html) · [Adoptium](https://adoptium.net/en-GB/news/2026/10/eclipse-temurin-17021-21013-2505-2701-available) · [Boot 系统要求](https://docs.spring.io/spring-boot/4.1/system-requirements.html) |
| Spring Boot | **4.1.3 GA**，模块化单体及官方 BOM | 4.1.3 已正式发布，4.2.0 已提供稳定版，本项目保留已研究的 4.1 线；备选 4.0.10，切换前复核维护状态和依赖。 [4.1.3 公告](https://spring.io/blog/2026/11/20/spring-boot-4-1-3-available-now/) · [稳定版本列表](https://docs.spring.io/spring-boot/) · [4.0.10 要求](https://docs.spring.io/spring-boot/4.0/system-requirements.html) |
| MVC / Security / Validation / Actuator | **Spring Framework/MVC 7.0.11、Spring Security 7.1.3、Jakarta Validation 3.1.1、Hibernate Validator 9.1.6.Final、Boot Actuator 4.1.3**，HTTP、授权、验证与探针 | 全部沿用 Boot 4.1.3 管理版本。MVC 匹配同步 JDBC 事务，Security 提供会话和 SPA CSRF 机制。 [Boot BOM 版本表](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html) · [Security 7.1](https://docs.spring.io/spring-security/reference/7.1/servlet/exploits/csrf.html) |
| MyBatis-Plus / MyBatis XML | **3.5.18.1**，`mybatis-plus-spring-boot4-starter`，CRUD 与复杂租户 SQL | 官方提供 Boot 4 专用 Starter，3.5.18.1 标签的构建基线是 Boot 4.1.0，存在同一 4.1 系列证据。Boot 4.1.3 精确组合仍需验证；备用为上游 `mybatis-spring-boot-starter` **4.1.0**。XML 跟随所选 Starter 解析 MyBatis 版本。 [MP 安装](https://baomidou.com/en/getting-started/install/) · [3.5.18.1 构建](https://raw.githubusercontent.com/baomidou/mybatis-plus/v3.5.18.1/build.gradle) · [原生 Starter](https://github.com/mybatis/spring-boot-starter/releases) |
| Apache Maven | **3.9.16**，由 Wrapper 锁定 | Maven 官方列为维护中的 GA 版本之一，Boot 4.1.3 的 Maven 下限为 3.6.3。3.10 维护线是插件问题候选。 [版本历史](https://maven.apache.org/docs/history) · [3.9.16 说明](https://maven.apache.org/docs/3.9.16/release-notes.html) |
| OpenAPI / Swagger UI | **OAS 3.1.2**（规范目标，生成选择 3.1 模式）；**springdoc-openapi 3.2.1**，Swagger UI 随 Starter | 官方矩阵列 Boot 4.1.x 对应 springdoc 3.1.x–3.2.x，说明 3.2.1 可运行于 Boot 4.1。Boot 4.0.x 配 3.0.x，按官方维护补丁复核；可用静态 OAS 3.1 契约过渡。 [springdoc 兼容矩阵](https://springdoc.org/) · [OAS 3.1.2](https://spec.openapis.org/oas/v3.1.2.html) |
| MySQL / JDBC | **MySQL Community 8.4.13 LTS、Connector/J 26.10.0**（BOM），核心持久化 | Oracle 发布 8.4.13，Connector/J 26.10 明确支持 MySQL 8.4 及以上。数据库使用 InnoDB 与 UTC，复合引用目标使用唯一键。MySQL 8.0 于 2026-04 达到 EOL。 [MySQL 8.4](https://dev.mysql.com/doc/relnotes/mysql/8.4/en/) · [Connector/J](https://dev.mysql.com/doc/connector-j/en/connector-j-versions.html) · [8.0 EOL](https://dev.mysql.com/doc/relnotes/mysql/8.0/en/) |
| Flyway | **12.4.0**（BOM），首选的迁移候选 | Boot Starter 配 `org.flywaydb:flyway-mysql` 同版模块和 Connector/J。Redgate 驱动页列 Verified Versions 5.7、8.0、9.4，支持矩阵也未列 8.4。12.4.0 代码的最低版本保护不足以确认 8.4 的官方支持。阶段 1 实测前标记为**有证据缺口**。 [MySQL 驱动](https://documentation.red-gate.com/flyway/reference/database-driver-reference/mysql) · [支持矩阵](https://documentation.red-gate.com/flyway/getting-started-with-flyway/system-requirements/supported-databases-and-versions) · [12.4.0 源码](https://github.com/flyway/flyway/blob/flyway-12.4.0/flyway-database/flyway-mysql/src/main/java/org/flywaydb/database/mysql/MySQLDatabase.java) |
| Liquibase | **Community 5.0.4**（BOM），Flyway 遇阻时的迁移备选 | 官方 Community 支持页明确列 MySQL 8.4，Boot BOM 管理同一版本。切换时重验 SQL changelog、复合键、约束和失败恢复。 [MySQL 支持](https://docs.liquibase.com/community/integration-guide-5-0/what-support-does-liquibase-have-for-mysql) · [5.0.4 发行](https://github.com/liquibase/liquibase/releases/tag/v5.0.4) |
| Redis | **Redis Open Source 8.2.9**，第二版分布式限流或缓存候选 | 8.2 是扩展维护线，8.2.9 为发布补丁。引入前重新核对补丁和许可，检查租户键、TTL 与限流一致性。MVP 使用有界的单实例会话和限流，MySQL 保证关键幂等与数据一致性。 [版本策略](https://redis.io/docs/latest/operate/oss_and_stack/install/version-mgmt/) · [8.2 发布](https://redis.io/docs/latest/operate/oss_and_stack/stack-with-enterprise/release-notes/redisce/redisos-8.2-release-notes/) |

采用 Spring Boot parent 或等价 Boot BOM，使用其 MVC、Security、Validation、Actuator、Flyway 和测试 Starter。MyBatis-Plus 依同版 BOM 或独立版本固定，同时只使用一个 MyBatis Starter。仅在有版本和测试证据时覆盖 Spring BOM。

## React 前端

| 技术 | 推荐版本 / 范围 | 理由与官方证据 |
| --- | --- | --- |
| Node.js | **24.22.3 LTS**，阶段 1 | 前端构建和测试共用 LTS，符合 Vite、Router 和 Vitest 的 Node 24 引擎条件。候选是经全套验证的最新 22 LTS 维护补丁。 [Node 发布](https://nodejs.org/en/blog/release/v24.22.3) |
| React / React DOM | **19.3.0 / 19.3.0**，首期 | 官方 19 系列发布，提供组件和用户交互。两包装同版本，类型包按 peer 与阶段 1 锁文件确定。 [React 版本](https://react.dev/versions) |
| TypeScript | **6.0.3**，首期 | 稳定补丁，独立运行类型检查。7.0 是原生编译器候选，升级前跑工具链与类型回归。 [TypeScript 6.0](https://devblogs.microsoft.com/typescript/announcing-typescript-6-0/) · [Microsoft 发行](https://github.com/microsoft/TypeScript/releases) |
| Vite / React 插件 | **8.4.0 / @vitejs/plugin-react 6.3.0**，首期 | SPA 构建、开发代理和热更新。Vite 8 基线 Node 20.19+ 或 22.12+，还需核验精确包的 peer。 [Vite 8](https://vite.dev/blog/announcing-vite8) · [Vite 8.4.0](https://github.com/vitejs/vite/releases/tag/v8.4.0) · [插件更新日志](https://github.com/vitejs/vite-plugin-react/blob/main/packages/plugin-react/CHANGELOG.md) |
| Ant Design | **6.7.2**，首期 | 表格、表单与反馈组件。官方 6.x 要求 React 18+，React 19 无需 v5 补丁。 [变更日志](https://ant.design/changelog/) · [v6 迁移要求](https://ant.design/docs/react/migration-v6/) |
| React Router | **8.5.3** Library Mode，首期 | SPA 路由、租户路径和返回 URL；包元数据定义 React peer 与 Node engines。 [发布](https://github.com/remix-run/react-router/releases/tag/react-router%408.5.3) · [包元数据](https://github.com/remix-run/react-router/blob/react-router%408.5.3/packages/react-router/package.json) |
| TanStack React Query | **5.108.4**，首期 | 管服务端缓存、异步命令和通知轮询，租户查询按工作区隔离。5.x 支持 React 18+，具体以适配器 peer 为准。 [发布](https://github.com/TanStack/query/releases) · [安装说明](https://github.com/TanStack/query/blob/main/docs/framework/react/installation.md) |
| Axios | **1.21.1**，首期 | 同源请求、取消、统一错误，CSRF 内存 token 由同源客户端注入。可用原生 Fetch 薄封装代替。 [Axios 发布](https://github.com/axios/axios/releases/tag/v1.21.1) |
| Apache ECharts | **6.1.0**，阶段 5 | 原生模块按需加载趋势和类别图，保留可访问的数据表格。 [ECharts 发布](https://github.com/apache/echarts/releases/tag/6.1.0) |
| Zustand | **5.1.0**，第二版候选 | React 18+ 的客户端状态库，出现需要跨路由保留的 UI 状态时使用。首期由 URL 和组件本地状态处理。 [Zustand 发布](https://github.com/pmndrs/zustand/releases/tag/v5.1.0) |

## 测试、部署与维护

| 工具 | 推荐版本及首期位置 | 官方证据与取舍 |
| --- | --- | --- |
| JUnit / Mockito / Boot Test | **JUnit Jupiter 6.0.3、Mockito 5.23.0、Boot Test 4.1.3**，单元、切片、集成 | Boot BOM 将 Jupiter/Platform 统一为 6.0.3，沿用 Jupiter 测试模型。JUnit 5 为原始候选。JDK 25 下校验 Mockito、Byte Buddy 及显式 agent。 [Boot BOM](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html) · [JUnit 升级](https://github.com/junit-team/junit-framework/wiki/Upgrading-to-JUnit-6.0) · [Mockito 文档](https://javadoc.io/doc/org.mockito/mockito-core/5.23.0/org.mockito/org/mockito/Mockito.html) |
| Testcontainers | **2.0.5**（BOM），数据库集成 | 对应 2.x 的 `testcontainers-mysql` 模块。阶段 1 验证 Docker Engine API 协商和独立运行权限。 [Boot BOM](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html) · [MySQL 模块](https://java.testcontainers.org/modules/databases/mysql/) |
| Vitest / RTL / DOM Library | **Vitest 5.1.2、React Testing Library 16.3.3、DOM Testing Library 10.4.2**，组件测试 | Vitest 5 支持 Vite 8，Node 24 满足引擎要求；RTL 16 支持 React 和 React DOM 19，DOM Library 是直接 peer。 [Vitest 包](https://github.com/vitest-dev/vitest/blob/v5.1.2/packages/vitest/package.json) · [RTL 包](https://github.com/testing-library/react-testing-library/blob/v16.3.3/package.json) · [DOM Testing Library](https://github.com/testing-library/dom-testing-library/releases/tag/v10.4.2) |
| Playwright | **1.65.1**，真实 E2E | 锁定工具和随版本分发的浏览器，CI 记录实际版本和 trace，验证 Chromium 及 Firefox。 [发行](https://github.com/microsoft/playwright/releases/tag/v1.65.1) · [CI](https://playwright.dev/docs/ci) |
| Docker Engine / Docker Compose | **29.10.1 / 5.8.0**，隔离测试和演示 | 用 Compose Specification 管理多进程、服务拓扑和独立卷。阶段 1 验证当前或受权容器运行时的 API 与 runner。 [Engine](https://docs.docker.com/engine/release-notes/29/#29101) · [Compose](https://github.com/docker/compose/releases/tag/v5.8.0) |
| Nginx | **1.30.8** 稳定线，演示入口 | TLS、同源入口、静态与代理；发布时查当期维护补丁和镜像 digest。 [Nginx 下载记录](https://nginx.org/download/) |
| ClamAV | **1.4.7 LTS**，阶段 5 | 负责文件扫描与签名，接到独立的扫描端口；接入时复核补丁、镜像和可用签名。 [支持状态](https://docs.clamav.net/faq/faq-eol.html) · [版本与 FLEVEL](https://docs.clamav.net/appendix/FunctionalityLevels.html) |
| GitHub Actions | 托管服务；**checkout 7.0.1、setup-java 6.3.0、setup-node 7.1.0**，阶段 6–7 | 工作流依赖锁定或用完整提交 SHA；设置最小权限。托管 Linux runner 实现时冻结镜像标签和工具版本。 [安全使用](https://docs.github.com/en/actions/reference/security/secure-use) · [checkout](https://github.com/actions/checkout/releases/tag/v7.0.1) · [setup-java](https://github.com/actions/setup-java/releases/tag/v6.3.0) · [setup-node](https://github.com/actions/setup-node/releases/tag/v7.1.0) |

## 阶段 1 版本验证顺序

1. 记录实际 Java、Maven、Spring Security、MyBatis、springdoc、JUnit、Flyway 和 JDBC 依赖树。验证 MyBatis namespace/XML、事务、分页、Spring Security 过滤链及 OpenAPI 文档入口。
2. 在可丢弃的独立 MySQL 8.4.13 上运行迁移、校验、重建和历史版本升级；核对 UTC、Connector/J 认证、DDL/DML 账号及约束。Testcontainers 和 CI 样本固定相同镜像版本和 digest。真实 MySQL 检查与本机环境变更依后续授权。
3. MyBatis-Plus 启动或 XML 绑定失败时优先在 Boot 4.1.3 上切原生 Starter 4.1.0。确认问题出自 Boot 4.1 时，验证 Boot 4.0.10、对应 springdoc 3.0.x 及其 BOM 整组替代。Flyway 验证失败或支持缺口无法满足发布要求时，改用 Liquibase 5.0.4。
4. 通过 `npm ci`、生产构建、显式类型检查、组件测试和最小浏览器联调核对 peer、Node engines、锁文件及两端契约。应用集成实测由该阶段记录。

以上版本为阶段 0 设计基线。安全修补、传递依赖和镜像 digest 在工程冻结时依据官方发布、锁文件和验收证据更新。
