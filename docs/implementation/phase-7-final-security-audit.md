# 阶段 7 最终安全审查

审查日期为 2026-12-03。范围覆盖 CaseCircuit 的依赖修复、附件开关与本机存储权限、正式运行配置样例以及源码发布的敏感信息检查。真实 MySQL、备份恢复和浏览器结果另行记录。 [阶段 6 基线](phase-6-security-audit.md) · [阶段 7 可靠性验证](phase-7-reliability-verification.md)

## Bouncy Castle 修复

`org.bouncycastle:bcprov-jdk18on` 是后端在编译范围直接声明的依赖。应用已审查的调用路径是 Spring Security 的 Argon2 密码哈希，未发现应用调用受公告影响的 X.509 或 ASN.1 路径。修复仅将项目 POM 中的版本从 `1.84` 替换为 `1.85`。两个公告的首个修复版本均为 `1.85`。Maven Central 的该 JAR 保留 Argon2 所需的轻量 API，无新增依赖。Spring Boot 依赖管理继续用于其他坐标。 [项目 POM](../../backend/pom.xml) · [发行方说明](https://www.bouncycastle.org/resources/new-release-bouncy-castle-java-1-85/) · [Maven Central](https://central.sonatype.com/artifact/org.bouncycastle/bcprov-jdk18on/1.85) · [CVE-2026-8763](https://github.com/advisories/GHSA-9pwp-9qqc-pr26) · [CVE-2026-13506](https://github.com/advisories/GHSA-qp49-qgx5-5m26)

OSV 版本复查在 2026-12-03 05:12 UTC 进行。`1.84` 对应阶段 6 的两条公告，`1.85` 未命中这两条。查询仅提交公开依赖坐标及版本。重新解析的 Maven 清单相比阶段 6 仅变化这一坐标。历史密码回归使用由 `1.84` 生成的合成 Argon2id 哈希，应用加载补丁后从 H2 读取该哈希并通过正常登录接口。附件专项的两项 HTTP 隔离测试通过。该结果覆盖项目实际密码参数及兼容路径，公告分支未执行复现。 [OSV 接口](https://google.github.io/osv.dev/post-v1-querybatch/)

## 附件与文件权限

正式运行默认关闭附件。即使设置 `CASECIRCUIT_ATTACHMENTS_ENABLED=true`，缺少可信扫描适配器时仍关闭。附件 API 统一拒绝读写，工单其他业务可继续运行。关闭状态下维护任务不改变已有附件。H2 专项证实列表、上传和既有可下载附件的下载请求均返回 `503 ATTACHMENTS_DISABLED`，拒绝上传后记录数不变，工单详情仍返回 `200`。隔离测试仍可明确开启并使用仅在测试类路径的合成扫描器。前端以 API 响应为准，展示附件不可用，并隐藏上传、下载和移除控件。 [附件设计](attachment-security-design.md) · [生产示例](../../deploy/config/application-production.example.yml)

只读检查确认本机存在 Defender 工具和三个平台目录，未发现 `clamscan` 或 `clamdscan`。尚未获得可验证的文件级干净判定和仅本地处理证据。`.runtime` 与 `.runtime/attachments` 的 ACL 继承未关闭，均包含三个已脱敏主体的继承 `Modify` 条目。正式 `live` 存储目录不存在，无法验证其运行账号最小权限。应用构建的前端输出独立于 `.runtime`，附件不作为前端静态资源发布。此次检查未改 ACL 或扫描设置。正式扫描与运行账号存储权限仍是启用附件的阻断项。 · [Defender 结果说明](https://learn.microsoft.com/en-us/defender-endpoint/command-line-arguments-microsoft-defender-antivirus)

## 运行与发布边界

- 正式配置样例使用专用 MySQL 连接和环境变量引用，示例文件没有凭据。默认注册、公开 API 调试文档和附件入口均关闭。HTTP 会话使用 `__Host-`、`Secure`、`HttpOnly` 与 `SameSite=Lax`。TLS、代理转发和凭据轮换仍需按实际部署验证。 [生产配置样例](../../deploy/config/application-production.example.yml)
- 对后端及前端源码、浏览器用例、文档、脚本和部署文件做常见私钥及令牌格式搜索，未命中所查模式。`.runtime`、`.integration`、`.cache`、`delivery`、日志、私有环境文件及构建输出受忽略规则约束。发布包内容仍应按项目发布范围核对。 [忽略规则](../../.gitignore)
- 本轮没有实施外部扫描、攻击复现、系统安全设置变更、凭据重置或 Git 推送。资料库仅覆盖已收录和已查询的公告，源码检索也只覆盖所列目录与模式。正式上线前其余核验以发布阻断记录为准。 [发布阻断项](phase-7-release-blockers.md)
