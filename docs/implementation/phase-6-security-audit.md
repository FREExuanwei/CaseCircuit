# 阶段 6 安全审查

审查日期为 2026-12-03。范围覆盖 CaseCircuit 后端源码、Mapper、前端业务源码、应用配置及锁定依赖。验证使用本机隔离测试、无害合成附件和公开漏洞资料库。生产反向代理、实际文件 ACL、真实扫描服务和全量第三方实现均需要后续独立验收。 [阶段 0 威胁模型](../phase-0/07-SECURITY-THREAT-MODEL.md)

## 附件与存储

旧实现校验文件后交给调用者同一个可继续变化的磁盘文件流，测试确认打开后发生本地变更时原来的校验无法约束随后读取的内容。阶段 6 改为先核对并固定字节快照。下载使用该快照，扫描后再次确认磁盘文件未变化。磁盘文件随后如果变化，下次下载仍会在输出前被拒绝。单实例八份、每份 10 MiB 的上限约束快照内存。 [存储验证测试](../../backend/src/test/java/com/casecircuit/attachment/infrastructure/AttachmentStorageTest.java)

扫描适配器原先在调度线程同步运行。本阶段以独立的单任务执行器限制等待和并发，并要求通过判定对应完整读取的字节。缺少扫描器、异常、超时、提前返回通过均维持不可下载。拒绝、完整读完后通过、超时和配置边界使用合成适配器验证。阶段 6 附件专项 7 项通过。 [附件设计](attachment-security-design.md) · [扫描专项测试](../../backend/src/test/java/com/casecircuit/attachment/infrastructure/AttachmentScanRunnerTest.java)

本机发现 Defender 程序和平台文件，服务状态的只读查询受到权限限制。当前证据不足以证明官方接口可在该主机提供可绑定到附件内容的明确通过判定和仅本机处理。ClamAV 命令未在已查路径中发现。未启动扫描、变更设置、下载测试威胁样本或送出附件。正式扫描和生产存储 ACL 继续列为发布前阻断项。 [Defender 命令与返回码](https://learn.microsoft.com/en-us/defender-endpoint/command-line-arguments-microsoft-defender-antivirus) · [ClamD 文件级结果协议](https://docs.clamav.net/manual/Usage/ClamdProtocol.html)

## 身份、租户和输入边界

| 检查范围 | 观察结果与适用边界 |
| --- | --- |
| 身份和会话 | MySQL 应用配置使用 `__Host-`、`Secure`、`HttpOnly`、`SameSite=Lax`，生产注册默认关闭。登录轮换会话 ID，账户状态、会话版本和绝对有效期由服务端验证。非安全方法核对 Origin 和 CSRF。登录与注册设有限流，Argon2 计算设并发上限。实际 TLS 入口和可信代理转发头需在部署环境复核。 |
| 工单、附件、通知和统计 | 租户从路径确定，授权取当前有效成员身份。工单及附件沿用对象级读写守卫，通知在投递和查询时重查对象关系及内部权限。统计查询在租户与权限范围内汇总。人工写入按账户、租户和对象加锁后重查权限。 |
| SSE | 新连接走正常会话与租户授权，发送刷新提示前复核会话、账号和成员权限。消息无工单 ID 或业务正文。已打开流的异步结束处理只接受服务端标记和已有并发结果。第 5 阶段隔离用例覆盖撤权、退出和资源释放。 |
| 输入输出和日志 | Mapper XML 未发现用户值字符串插值，查询参数绑定及排序允许列表继续生效。业务前端未发现直接将用户内容写入 HTML 的接口。请求 ID 由服务端生成，异常响应不输出 SQL 或堆栈。附件 MIME、文件名、长度与内容类型受限，下载设置 `nosniff` 和禁止缓存。 |
| 配置与凭据 | 检查项目配置占位方式和忽略规则。源码搜索未命中常见私钥格式及所查凭据模式。未读取本机秘密、历史导出或其他项目文件。实际数据库权限和 TLS 见数据库专项证据。 |

复查入口为 [身份安全配置](../../backend/src/main/java/com/casecircuit/common/infrastructure/SecurityConfiguration.java)、[工单授权](../../backend/src/main/java/com/casecircuit/ticket/application/TicketAccess.java)、[通知 Mapper](../../backend/src/main/resources/mapper/notification/NotificationMapper.xml)、[SSE 生命周期](../../backend/src/main/java/com/casecircuit/notification/web/NotificationStreams.java) 和 [附件授权](../../backend/src/main/java/com/casecircuit/ticket/application/AttachmentGate.java)。上述源码检查和已有回归覆盖不能代替生产环境渗透评估。

## 锁定依赖检查

通过项目 Maven 解析结果和 npm 锁文件构建依赖清单。OSV 在 2026-12-03 04:41 UTC 接收 129 个 Maven 和 224 个 npm 公共名称及精确版本，包括生产和测试依赖。查询覆盖结果分页。请求只含包名、生态和版本。命中两条公告，均对应编译依赖 `org.bouncycastle:bcprov-jdk18on:1.84`。此次 npm 清单的查询未返回公告。 [OSV 批量接口](https://google.github.io/osv.dev/post-v1-querybatch/)

| 公告 | 匹配版本与项目范围 |
| --- | --- |
| CVE-2026-8763，Critical 9.3 | `bcprov-jdk18on` 低于 1.85 的证书名称约束问题。检查的项目源码使用 Bouncy Castle 支撑 Spring Security 的 Argon2 密码哈希，未定位调用相关验证路径的项目代码。 [公告](https://github.com/advisories/GHSA-9pwp-9qqc-pr26) |
| CVE-2026-13506，High 8.7 | `bcprov-jdk18on` 低于 1.85 的 ASN.1 解析资源限制问题。检查的附件入口只处理 JPEG、PNG 和 UTF-8 文本，未定位向该解析接口传递附件的项目代码。 [公告](https://github.com/advisories/GHSA-qp49-qgx5-5m26) |

以上为包版本匹配和静态可达性判断。依赖版本保持锁定。发布前需审查升级至包含修复的兼容版本，并复验密码哈希和登录。漏洞资料库结果受收录范围和查询时点限制，未覆盖 IDE、浏览器、JDK、操作系统组件或数据库服务自身的全部漏洞。 [发布方版本及兼容性说明](https://www.bouncycastle.org/download/bouncy-castle-java/)
