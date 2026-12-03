# Windows 本机部署

本方案在回环地址提供同源 HTTPS。项目级 Node 启动器提供 React 静态文件，Spring Boot 可执行 JAR 在独立回环端口处理 API。使用已有 Java 25、同目录的 keytool 和 Node 24，无需修改系统环境。

## 产物

| 路径 | 用途 |
| --- | --- |
| `backend/target/casecircuit-api-0.2.0.jar` | 可执行后端包 |
| `frontend/dist/` | React 生产构建 |
| `deploy/windows/casecircuit.mjs` | 启动、状态和停止 |
| `.runtime/windows-native/<实例名>/` | 启动日志、后端日志、公开证书与进程回执 |

从源码构建时，分别在后端目录运行 `mvn.cmd -B -ntp verify`，在前端目录运行 `npm.cmd run build`。已有交付产物可直接使用。启动器以脚本的项目位置定位产物。

## 启动

健康模式启动交付产物并开放匿名健康检查。所有业务操作仍需具备和验证正式 MySQL 运行配置。

```powershell
node .\deploy\windows\casecircuit.mjs start --mode health
node .\deploy\windows\casecircuit.mjs status
node .\deploy\windows\casecircuit.mjs stop
```

MySQL 模式使用现有安全会话注入的 `CASECIRCUIT_DB_URL`、`CASECIRCUIT_DB_USER` 和 `CASECIRCUIT_DB_PASSWORD`。JDBC URL 使用专用项目库和明确的 TLS `sslMode`，账号需具有运行所需的最小权限。运行脚本禁用迁移、注册与附件，固定浏览器来源为所选回环 HTTPS 地址。执行人员需在该模式授权范围内运行。

```powershell
node .\deploy\windows\casecircuit.mjs start --mode mysql --port 8443 --api-port 18080
```

`--port` 默认 8443，`--api-port` 默认 18080。两者均监听 `127.0.0.1`。`--instance` 默认 `default`。采用其他实例名时，状态和停止命令使用相同实例名。

## 状态与证书

`status` 输出 JSON。已启动且可用的实例同时满足 `status=running`、`health=UP`、`processVerified=true` 和 `backendVerified=true`。`origin` 是浏览器使用的地址。`certificate` 是本次启动生成的公开 PEM 路径，无需修改系统信任库。自动化测试可在当前连接时显式信任该文件。

```powershell
$deployment = node .\deploy\windows\casecircuit.mjs status | ConvertFrom-Json
curl.exe --fail --cacert $deployment.certificate ($deployment.origin + '/api/v1/health')
```

回环证书有效期两天。证书用于本机演示，生产证书的域名与签发机构按实际部署配置。临时 PKCS#12 使用进程内随机口令，加载后移除，运行目录保留公开证书。

## 停止与故障定位

停止命令核对读取到的监督进程和 Java 子进程 PID、可执行路径、启动时间，并通过本次证书与实例标识核对回环服务。核对通过后向该监督进程写入唯一实例的停止请求，由监督进程关闭 HTTP 连接并终止其 Java 子进程。适用于本机演示启停，涉及在途写入的正式维护需先排空请求并实施部署平台的停机流程。

- 端口冲突时查看指定实例的 `launcher.log` 和 `backend.log`，选择另一组本机端口。
- 进程身份不匹配时保留进程和回执，用状态和日志核对实际运行情况。
- JDBC 配置错误时核实专用库、专用账号和 TLS 选项。日志位置由状态输出给出。
- 连接诊断可用而业务接口需要授权时，核对启动模式和有效业务账号。
