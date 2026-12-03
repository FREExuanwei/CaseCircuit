# CaseCircuit MySQL 加密备份与独立恢复

源库为 `127.0.0.1:3306/casecircuit_test`，目标为新建的 `casecircuit_restore_test`。迁移账号对源库开启 InnoDB 一致性只读快照。原生 MySQL 维护会话负责确认对象覆盖、建独立库、导入和对账。已有运行账号的授权保持原状。 本机执行脚本 · [备份与恢复验证器](../../backend/src/test/java/com/casecircuit/PhaseSevenBackup.java)

## 本机执行条件

- 使用已验证的 MySQL 9.7.2 实例、Connector/J 26.10.0 和既有迁移账号。终止本项目的应用及测试写入进程后再开始快照。维护账号用于查验全库对象并写入新恢复库。
- 在 `backend` 目录编译测试源码并保留阶段 6 已验证的运行类路径。仅在现有本机隐藏凭据会话内执行 `scripts/database/Invoke-PhaseSevenBackupRestore.ps1`，传入项目 `.integration` 下的新运行目录和内存中的迁移账号 SecureString。维护密码通过已有的 `mysql.exe --password` 原生隐藏提示输入一次。
- 源库清单须为阶段 6 验证过的 28 张 InnoDB 表和 29 项 Liquibase 记录。维护会话核对视图、触发器、例程及事件是否存在。出现任何额外对象、目标库重名、无法核实的权限或会记录恢复 SQL 的原始日志配置时停止。 [MySQL 权限回显](https://dev.mysql.com/doc/refman/9.7/en/show-grants.html) · [例程元数据权限](https://dev.mysql.com/doc/refman/9.7/en/stored-routines-privileges.html)

## 备份与完整性校验

本机 `mysql.exe`、`mysqldump.exe` 均报 9.7.2，后者离线说明包含 `--single-transaction` 和 `--no-tablespaces`。前轮直接向 `mysqldump` 输送已输入密码的验证曾中止。本轮使用已验证的 JDBC 认证读取完整的项目逻辑快照，覆盖表定义、业务行、索引、约束和 Liquibase 历史。入库数据使用十六进制值，文件大小上限 16 MiB，行数上限 50,000。达到上限时中止本次输出。

快照和恢复计划在子进程与调用进程之间经内存管道传输。输出文件 `casecircuit_test.logical.json.dpapi` 采用 Windows DPAPI CurrentUser。程序从磁盘回读密文，比较密文摘要，解密并比较原始与回读解密后的 SHA-256。`backup-manifest.json` 保存每表行数、结构与业务摘要、两种文件摘要和对象计数。备份内容无明文落盘。DPAPI 解密依赖原 Windows 用户和可用的对应保护密钥，跨用户或跨机器恢复需要单独设计。

数据库快照覆盖附件元数据。实际附件字节存放于私有卷中，本轮未纳入快照。需要恢复附件内容时，应在同一停写窗口单独保存并核验私有卷文件清单、摘要和元数据映射。

## 独立恢复与对账

恢复前对解密内容逐表检查 `CREATE TABLE` 和引用。接受的声明均来自项目既定表清单，拒绝限定到其他库的引用及非预期 SQL。维护会话确认目标库不存在，创建后核对当前库名和外键检查状态。导入先建立表和业务行，再在新库验证并补齐原有外键。对账包含 28 张表的完整定义和数据摘要，以及原有 29 项 changeset 的 ID、路径和校验和。恢复后再次对源库取得快照，比较完整摘要。过程回执包括 `restore-attempt.json` 和 `restore-verified.json`。

真实执行失败时保留密文、阶段回执和现场状态。以实际创建的表与已完成回执为依据诊断，后续清理恢复库需要额外授权。恢复库应用回归需要单独获准的限定运行账号。维护会话按计划通过只读 SQL 对账验证恢复结果。

## 本轮证据

脚本语法、MySQL 工具离线版本与参数、两个 Java SQL 边界用例和 DPAPI 合成内存样本通过。2026-12-03 本轮在应用 TLS 核验时遇到通信异常，随后确认 MySQL 服务停止。备份流程在进入维护认证及快照前停止。真实密文、完整性校验、独立库恢复及恢复后回归未执行。没有创建恢复库或账号，原库未被修改。 [既往阶段记录](mysql-9.7.2-backup-recovery.md)
