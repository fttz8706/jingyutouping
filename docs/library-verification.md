# 1.2.0-alpha1 家庭媒体库验证记录

预览版沿用 1.1 的 AirPlay 接收器，另起一个仅在媒体库页面存在的播放器。预览应用 ID 为 `home.jingyu.cast.preview`，独立于 `home.jingyu.cast`。两个应用的设置、配对和进度分开。请勿同时开启两个接收器。

[家庭媒体库操作指南](JingyuCast-Library.pdf) · [测试视频](JingyuCast-Sync.mp4) · [1.1 投屏验收清单](verification.md)

## 发行包检查

`JingyuCast-1.2.0-alpha1.apk` 的版本代码为 3，支持 Android 7.0 及以上系统，有电视启动入口。发布编译、lintVital、v2 与 v3 签名、zipalign、三套架构的原生库及各 23 个 JNI 入口检查通过。相册回归覆盖浏览器上传、配对、翻页、清空、50 次服务开关及 10,000 次翻页状态变更。

本次签名包的 SHA-256 为 `ea2a463c5bc0fe60a3e4a24b768d18de87ae73348a5644bb916c3b561aa39930`。

## 自动化验证范围

2026-12-25 在开发机运行 `./gradlew :app:testDebugUnitTest`，23 项全部通过，无跳过。包含 2 项连接本机临时 SMB 服务的集成测试。一次测试过程中服务退出，客户端报告读取失败。重新启动服务后用同一份视频复验，连接空闲 22 秒后可继续读取，文件内容一致。

| 测试 | 覆盖内容 |
| --- | --- |
| LibraryTest | 私有 IPv4 与目录校验、拒绝绝对路径和跨目录输入、剧集自然排序、超限目录停用连播、文件变更和账户切换隔离进度 |
| LibraryLoopbackTest | 通过临时只读 SMB 共享列出中文目录，验证非视频过滤、片尾和向后跳转、空闲 22 秒后整片逐字节比对。用变化的修改时间验证过期条目被拒绝 |
| LibraryMediaTest | Media3 字节范围、缓冲和关闭，读取中断与文件正常结束的区分，重新打开后的收藏和 100 条进度上限。另用 MP4 提取器通过 SMB 读取 20 秒测试片，检查音视频轨道、时长、跳转后读至片尾 |
| TvSmokeTest | 在 Robolectric 的 Android 14 电视配置中用方向键进入家庭媒体库，验证地址、目录、账户校验和返回后的焦点，以及 1.1 的启动、校准、画质、诊断和会话释放 |
| StabilityTest | 复查 1.1 的设备发现、重试、过期任务取消和异常输入等逻辑 |

只读共享测试在开发机回环地址执行。第一次使用的 Go SMB 测试服务未完成与客户端的会话协商。保留客户端签名要求，改用另一个本机 SMB2 服务后完成读取。该结果不能推断 macOS 的 SMB 共享或其他 NAS 均能兼容。

## 本地复现

1. 按 README 准备 JDK、SDK 和原生依赖。运行 `./gradlew :app:testDebugUnitTest`。没有测试服务时会跳过两项回环 SMB 用例，其他测试无需局域网设备。
2. 要复现这两项测试，单独准备一个仅绑定 `127.0.0.1` 的 SMB2 或 SMB3 临时只读共享，名称为 `Share`。共享内只放 `家庭录像` 目录，复制两份 `docs/JingyuCast-Sync.mp4` 到此目录，命名为 `第2集.mp4` 与 `第10集.mp4`，并放入一个普通的 `说明.txt`。
3. 将本地测试服务的端口、专用测试账户、临时密码分别放入环境变量 `JINGYU_FIXTURE_PORT`、`JINGYU_FIXTURE_USER`、`JINGYU_FIXTURE_PASSWORD`。请使用一次性测试数据，不要填写真实 Mac 账户。执行 `./gradlew :app:testDebugUnitTest --rerun`。报告位于 `app/build/reports/tests/testDebugUnitTest/`。结束后关闭测试服务，移除临时环境变量。
4. 发布包运行 `./gradlew :app:assembleRelease`、`./tools/sign.sh`、`python3 tests/check-apk.py`。另按 README 设置 Chromium 环境并运行 `bash tests/album.sh`。测试服务、测试凭据和签名私钥不进 APK。

## Redmi 电视与 Mac 的待测项目

当前没有 Redmi 电视、Mac mini、Mac Pro、iPhone 可供联机。回环测试没有做电视端视频解码、音频输出或实际 Wi-Fi 性能测量。

- 在 Mac mini 和 Mac Pro 各共享一段自录 MP4，验证中文名称、专用只读账户、错误密码提示、收藏和退出后的重新登录。
- 在电视进入同一部影片，播放超过 15 秒后返回，再打开并选继续观看。确认进度与选片前一致，再验从头播放、播完清除和更换同名文件。
- 左右跳转、暂停 1 分钟再继续、开启和关闭自动连播各一次，用遥控器向下切换到下一集。检查最后一集结束后返回目录。
- 模拟 Mac 休眠和断开网络，确认不会自动跳到下一集。恢复后手动重试或刷新目录，并记录进度。
- 影片播放时测试切换至 iPhone 镜像、应用切到后台、重新进入。检查无双重音频、旧画面或遗留会话。保持同一段影片连续播放 60 分钟，检查丢帧、口型同步和内存表现。
- 首批只验证从共享目录到电视的播放路径。后续再验外挂字幕与音轨切换、手动队列及使用独立临时配对的手机遥控。
