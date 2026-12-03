# 私有附件与扫描边界

附件上传是工单子资源。读写需当前租户成员、对象权限和附件权限。公开及内部附件使用不同可见性；待扫描或隔离元数据只向上传者及有管理权限的成员显示。每单最多十份计入配额的文件，每文件 10 MiB。上传返回 202 和状态地址，详情提供状态与上传进度。

接受 JPEG、PNG 和 UTF-8 纯文本。校验显示名、扩展名和声明类型，按实际内容验证；图片检查尺寸并解码重写，文本拒绝非法编码和禁止的控制字符。实际磁盘名使用随机 UUID，目录位于 `.runtime/attachments` 且不对 HTTP 公开。打开和清理限定受控目录及合法文件名形状，使用无跟随路径检查、独立新建和目录边界校验。下载从租户和附件 ID 定位，通过权限和状态复核，使用 `Content-Disposition: attachment`，由服务端验证存储内容完整性。

附件先预留元数据，再暂存并进入隔离队列。只有可信扫描器明确通过并完整读取已核验的内容，附件才可下载。版本化状态、有限重试、过期和可识别孤立文件清理补偿数据库与文件系统的独立提交。软移除在工单允许修改时由上传者或有权限的管理成员发起。清理限于可识别的项目文件。

阶段 6 将校验过的 SHA-256 和长度绑定到扫描器及下载实际读取的字节快照。应用每个实例最多同时保留八份快照，每份最多 10 MiB。扫描成功后再次核对磁盘文件，下载也会重新核对。存储资源忙返回可重试的 503，文件缺失或内容不符进入过期处理。

`AttachmentScanRunner` 每实例只接受一条扫描任务。`casecircuit.attachments.scanner.timeout-millis` 默认 10000，接受 50–60000 毫秒，低于两分钟的领取租约。超时会请求取消。持续阻塞的适配器会占用其独立工作线程，后续任务继续保持不可下载。缺少适配器、异常或未完整读取的通过结果都进入 `SCAN_UNAVAILABLE`。明确拒绝进入 `REJECTED`，随后由补偿任务清除字节。

**正式运行默认关闭。** `casecircuit.attachments.enabled`（环境变量 `CASECIRCUIT_ATTACHMENTS_ENABLED`）默认 `false`。应用同时要求显式开启及存在可用的扫描适配器。关闭时附件列表、上传、下载和移除均返回 `503 ATTACHMENTS_DISABLED`，附件维护任务不处理现有记录或字节。工单详情提示附件不可用。H2 测试配置显式开启，端到端合成扫描器仅在测试类路径。 [附件入口](../../backend/src/main/java/com/casecircuit/attachment/application/AttachmentAvailability.java)

**正式启用条件。** 当前主机有 Microsoft Defender 可执行文件和平台目录。官方返回码不足以证明对应文件已获得明确的通过判定，当前环境也缺少可核实的仅本地处理策略和正式运行身份。未发现 ClamAV 命令。`.runtime/attachments` 的 Windows ACL 存在额外继承的修改权限条目，正式 `live` 命名空间未创建。验证受支持的文件级结果、禁止第三方上传和正式账号的私有目录权限后，才可配置启用。 [阶段 7 安全审查](phase-7-final-security-audit.md) · [Defender 命令说明](https://learn.microsoft.com/en-us/defender-endpoint/command-line-arguments-microsoft-defender-antivirus) · [ClamD 协议](https://docs.clamav.net/manual/Usage/ClamdProtocol.html)
