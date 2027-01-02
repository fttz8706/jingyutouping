# N28 · WebDAV 与 NFS 只读验证

2027-01-02 在 Linux、JDK 17、Python 3.12 上验证。**优先在真实 WebDAV 服务器上验证 HTTPS 与跳转播放。NFS 暂缓接入电视端。** 本次只验证两组协议交互，电视端仍只提供原有的 SMB 共享入口。

## 复现

仓库根目录执行以下命令。需要 Bash、JDK 17、Python 3、curl 和 sha256sum。

```bash
bash tests/media-sources/run.sh
```

[脚本](../tests/media-sources/run.sh)首次从 Maven Central 下载 [6 个固定版本的 JAR](../tests/media-sources/jars.sha256)，每次校验 SHA-256。依赖和编译产物保存在 `build/n28/`。缓存齐全后可离线复跑。[Python 服务](../tests/media-sources/fixture.py)仅在 127.0.0.1 随机端口提供固定响应和[仓库样片](JingyuCast-Sync.mp4)。[Java 客户端](../tests/media-sources/MediaProbe.java)只访问这两个端口。使用虚构账号和身份，不需要家庭共享凭据、系统挂载或管理员权限。

每条路径先列出一份含空格和中文名的文件，按顺序从 0、271245、542418、129 字节处读取，分别与原片的 4096、4096、73、4096 字节比对。第一次读中段时服务端在发送响应前关闭连接，客户端重新列目录、核对身份、按原偏移重试一次。第二次断开发生在 271246 字节，服务端保持文件名与长度不变，修改版本信息。客户端必须拒绝继续。两个协议都输出 PASS 且脚本退出码为 0 才算通过。

## WebDAV 结果

| 项目 | 本次实测 | 接入前仍需确认 |
| --- | --- | --- |
| 依赖与协议 | OkHttp JVM 5.5.1，与项目 OkHttp 同版本。用 JDK XML 解析器读取 DAV 命名空间，禁用 DTD | 用 Android XML 解析器验证大小上限、多条目、多组属性及异常响应 |
| 认证和范围 | 回环 HTTP 使用测试用 Basic，匿名请求返回 401。禁用代理、跳转和客户端自动重试，文件地址限定为指定目录中的预期条目 | 用 HTTPS 实测证书、认证方式、账号切换、撤权及跨源链接拒绝 |
| 列目录 | [PROPFIND](https://www.rfc-editor.org/rfc/rfc4918.html#section-9.1) 携带 `Depth: 1`，207 响应中跳过目录自身，解析长度和强 ETag | 测试实际 NAS 返回的路径编码、无 ETag 和大目录 |
| 随机读 | [Range](https://www.rfc-editor.org/rfc/rfc9110.html#section-14) 四处字节一致，验证 206、Content-Range、长度与 ETag。文件末端以外返回 416 | 对忽略 Range、返回整片或压缩响应的设备验证拒绝策略 |
| 断线恢复 | 原偏移续读通过。旧 [If-Match](https://www.rfc-editor.org/rfc/rfc9110.html#section-13.1.1) 返回 412，重列后 ETag 变化时中止 | 验证传输中断、取消、超时和 Media3 连续拖动。缺少可靠版本信息时不自动续读 |

## NFS 结果

| 项目 | 本次实测 | 接入前仍需确认 |
| --- | --- | --- |
| 依赖与协议 | 使用 [EMC nfs-client 1.1.0](https://repo.maven.apache.org/maven2/com/emc/ecs/nfs-client/1.1.0/nfs-client-1.1.0.pom) 的 MOUNT 和 NFSv3 编解码器。测试代码自行收发单片段 [ONC RPC TCP](https://www.rfc-editor.org/rfc/rfc5531.html#section-11) 记录 | 未走完整客户端的端口发现及 Netty 传输路径。需评估依赖维护、许可证、Android 兼容性和多片段处理。未测 NFSv4 |
| 认证和范围 | 同一随机端口模拟 MOUNT v3 与 NFSv3。测试服务按 AUTH_SYS 的 UID/GID 选择是否接受，未匹配身份返回状态 13 | 需验证实际导出规则、保留端口限制和用户映射。模拟 UID/GID 检查不能证明真实用户身份 |
| 列目录 | [READDIRPLUS](https://www.rfc-editor.org/rfc/rfc1813.html#section-3.3.17) 单页返回普通文件、文件句柄、文件 ID、长度及时间 | 验证分页、缺失属性、符号链接、导出边界和目录刷新 |
| 随机读 | [READ](https://www.rfc-editor.org/rfc/rfc1813.html#section-3.3.6) 按偏移读取，四处字节一致。在文件末尾读到 0 字节和 EOF 标志 | 验证短读、多次连续读取、并发与大文件 |
| 断线恢复 | 重新 MOUNT 和列目录，核对句柄、ID、长度、修改时间后原位重读。过期句柄返回状态 70，同名同长度但修改时间变化时中止 | 需测试服务重启、句柄重分配、时间精度及权限变化。无法确认同一文件时返回目录 |

## 接入边界

现阶段保留 [SmbLibrary](../app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt) 的目录授权和 [MovieSource](../app/src/main/kotlin/io/github/jqssun/airplay/library/MovieSource.kt) 的读取恢复逻辑。先在测试设备用真实服务验证上述缺口，再评估共用的目录与随机读取接口。新来源需按观看档案、协议、服务器、共享根、账号和文件版本隔离收藏、进度、字幕及封面缓存。不得把 SMB 凭据或旧目录条目传给其他来源。

两次独立运行均通过，含一次全新目录下载依赖后运行。固定响应只覆盖表中列出的交互，尚无真实 NAS、Mac、Redmi 或 Android 播放兼容性结论。
