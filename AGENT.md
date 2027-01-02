# 镜屿投屏 · Agent 接手指南

镜屿投屏是家庭局域网里的 Android TV 接收端。只需在电视安装 APK，iPhone 和 Mac 通过 AirPlay 或浏览器投送。项目为单模块 `:app`，使用 Kotlin、Jetpack Compose 和 Media3，最低支持 Android 7.0（API 24）。

## 接手先看

1. 运行 `git status --short --branch`，保留已有改动。2.5 在 `feature/2.5-subtitles-storage` 开发，基于已合入 `main` 的 `42d2185`，旧分支节点见 `archive/1.1` 至 `archive/2.4` 标签。2.2 预览 2 见[验收清单](docs/daily-use-verification.md)。用 `git merge-base --is-ancestor b54e4c3 HEAD` 确认包含 2.1 功能和交接清单（退出码 0）。
2. 从 [README](README.md) 区分 2.5、2.4、2.3 开发功能和 2.2 试用包。按编号查 [todo.md](todo.md)，H 表示上轮范围，V 表示真机验收，N 表示后续需求。开发前核对[明确排除和暂缓的范围](todo.md#明确排除和暂缓的范围)。
3. [2.1 验证记录](docs/home-experience-verification.md) 包含自动化结果。Redmi 电视、iPhone 和 Mac 的家庭网络联机验收仍待完成，尤其是 DLNA 兼容性。

## 从哪里读代码

以下路径相对 [Kotlin 源码目录](app/src/main/kotlin/io/github/jqssun/airplay)。`MainActivity.kt` 处理权限并绑定 `service/AirPlayService.kt`。`viewmodel/MainViewModel.kt` 的 `observeReceiver()` 汇总接收状态，`ui/MainScreen.kt` 据此切换投屏画面和待机首页。

| 改动方向 | 入口与职责 |
| --- | --- |
| 电视首页与设置 | `ui/Harbor.kt` 的 `Page`、`open()`、`back()` 管导航，`ui/TvFocus.kt` 管焦点，`Prefs.kt` 定义偏好。用遥控器检查初始焦点、方向键导航和返回后的焦点恢复。 |
| 投屏结束返回桌面 | `AirPlayService.endedCast` 标记一次投屏结束，`ui/Harbor.kt` 只在空闲首页允许倒数。`ui/HomeReturn.kt` 等最后一条连接断开，到期复查会话。遥控取消与返回系统桌面由 `MainActivity` 处理，后台接收仍按 `onStop` 的规则。 |
| 临时后台接收 | `MainActivity.onStop` 报告离开，配置重建不启动计时。`AirPlayService.backgroundWindow` 保存本次时长和首次离开确定的截止时间，`MainViewModel` 同步到 `Harbor.kt`。仅延续 AirPlay，不能延长工具授权。 |
| 常亮与静态画面保护 | `ui/ScreenProtection.kt` 统一管理前台窗口常亮、静止定时和暗屏。播放页用 `VideoScreenOn` 或 `ScreenOn`，镜像只采样输出帧计数。`MainActivity` 处理唤醒按键和窗口生命周期。保留音乐暗屏与镜像遮挡，退出只释放本次添加的常亮标记。 |
| AirPlay 接收 | `AirPlayService` 管启停和原生回调，`bridge/NativeBridge.kt` 对接 JNI，`discovery/NsdServiceManager.kt` 发布服务，`service/CastControl.kt` 管会话。服务已运行时，仍需检查局域网权限、IP 和广播状态。 |
| 镜像、直投与音乐 | 镜像解码和显示看 `renderer/VideoRenderer.kt`、`renderer/VideoPipeline.kt`，AirPlay 视频直投看 `renderer/AirPlayVideoPlayer.kt`，音乐遥控和定时看 `audio/`。 |
| 镜像预设 | `renderer/MirrorPreset.kt` 定义画质档和预设。`MainViewModel.selectMirrorPreset` 只保存选择，手动值留在原处。`AirPlayService` 通过 `mirrorSettings` 读取协商和流畅保护参数，兼容试用优先。`service/AudioPrefs.kt` 处理镜像与音乐共用的缓冲。 |
| 镜像音画测量 | N11 见[实验步骤](docs/mirror-sync-study.md)和 `tools/mirror_sync.py`。外录测量声音减画面的时差。不要把缓冲量当成实际偏差。电视手调见 `ui/CastActions.kt` 与 `renderer/MirrorTiming.kt`。 |
| 镜像实时画质保护 | N12 见[同片回放与实机步骤](docs/mirror-pacing-study.md)。`renderer/MirrorTiming.kt` 管会话内时序，`renderer/MirrorQuality.kt` 只建议下次档位。实验方案仅在测试中使用，实际帧率不能从接收端公告推断。 |
| 家庭媒体库 | `ui/LibraryScreen.kt` 管登录和选片，`library/SmbLibrary.kt` 只读访问 SMB 共享，`library/LibraryStore.kt` 保存收藏与进度。电视搜索见 `ui/MovieSearchPanel.kt` 和 `library/MovieSearch.kt`，仅筛选已加载的当前目录。 |
| 字幕样式 | `library/SubtitleStyle.kt` 定义选项，`LibraryStore.subtitleStyle` 读写当前档案并兼容原字号、背景。电视预览和保存见 `ui/SubtitleStyleOption.kt`，样式转换见 `ui/SubtitleRendering.kt`。外挂预览与实播共用 `SubtitleOverlay.kt`。内嵌文字由 Media3 绘制，片源定位优先。 |
| 进度备份与恢复 | `ui/ProgressBackupScreen.kt` 调系统选择器。`library/ProgressBackup.kt` 定义 JYPB v1、CRC32 和冲突预览。`LibraryStore.kt` 确认前复核当前档案和快照。只处理续播与看完，禁止序列化整个偏好文件。 |
| U 盘与移动硬盘 | `ui/StorageScreen.kt` 负责系统目录选择、子目录与失联退回。`library/StorageDirectory.kt` 用文档 ID 打开只读文件，向 `LibraryMovie.kt` 提供与 SMB 共用的 `MovieFiles`。保留来源隔离，应用不持久化目录授权。 |
| 媒体源预研 | N28 见[独立结果表](docs/media-source-study.md)。用 `bash tests/media-sources/run.sh` 复现 WebDAV 与 NFSv3 本机只读验证。未接入电视播放器，SMB 逻辑不变。 |
| 双语字幕 | `ui/DualSubtitles.kt` 分别加载两轨，按同一播放位置和各自的偏移查找对白。`MoviePlayback` 只在连续播放期间保留副轨语言和格式，切集重选新目录条目。`SecondarySubtitleOption.kt` 管遥控器操作，`SubtitleOverlay.kt` 负责避开控制条。手机仍只控制主轨。 |
| 外挂字幕 | `library/Catalog.kt` 匹配完整片名和语言，`SmbLibrary.kt` 只读当前目录授权文件。`SubtitleText.kt` 解析 SRT、ASS、SSA、WebVTT 纯文本，`Subtitles.kt` 处理编码、重叠与跳转。`ui/SubtitleSelection.kt` 管切轨，`LibraryMovie.kt` 独立读取和校时。字幕失败时保留视频与切换入口。 |
| 观看档案 | `ui/WatchProfileHost.kt` 和 `ui/WatchProfilePanel.kt` 管理选择。进入档案管理时 `ui/LibraryScreen.kt` 断开 SMB 并销毁旧会话。`library/WatchProfiles.kt` 以 UUID 分开存储，初始档案原地沿用旧数据。新增读写入口要传入当前档案，含 `LoginVault` 的凭据绑定。 |
| 排序与筛选 | `ui/MovieOrderPanel.kt` 暂存选项，`ui/MovieDirectoryView.kt` 按会话和目录保留选择与焦点。`library/MovieDirectory.kt` 供列表、海报、选集和搜索共用。推荐和连播继续使用原 `Catalog` 和 `MovieQueue.next`，手动队列优先。 |
| 影片详情 | `ui/LibraryScreen.kt` 将选片映射回本次目录。`ui/MovieDetails.kt` 仅在主动查看时读取，退出取消。`library/SmbLibrary.kt` 复核目录和文件版本，`library/MovieProbe.kt` 用 Media3 限量提取轨道。`ui/MovieDetailsPanel.kt` 保留返回和播放。 |
| 新增影片 | `ui/LibraryScreen.kt` 按顺序处理已授权目录，进入专区、刷新和播放前重读本目录。`library/NewMovieStore.kt` 只为完整目录记录版本摘要和发现时间，首次读取建立基线。`ui/NewMoviePanel.kt` 分别显示发现时间和 SMB 文件修改时间。 |
| 电视剧自动分组 | `library/EpisodeName.kt` 解析文件名，`SeriesIndex.kt` 在完整目录中按剧名和季集号分组。`Catalog.items` 保留原文件，`series.root` 只供列表和海报墙显示。推荐、遥控下一集和连播共用 `MovieQueue.next`，手动队列优先。分组不能直接播放或排队。 |
| 影视海报墙 | `library/PosterFile.kt` 只匹配本次目录列出的图片。`SmbLibrary.posterBytes` 核对会话与文件，`ui/PosterImages.kt` 限制并发、解码和缓存，`ui/PosterGrid.kt` 管四列焦点。列表和队列不取图，片名不外发。 |
| 记住 Mac 登录 | `ui/LoginOptions.kt` 处理保存、使用和忘记。`library/LoginVault.kt` 用 Android Keystore 加密，`LibraryStore` 将随机记录编号关联到确切收藏。每次复用先由用户核对原 Mac，`SmbLibrary` 在每次认证前检查授权和服务器标识。GUID 只能检测变化，不能用来自动登录。 |
| 跨目录继续观看 | `ui/LibraryShelves.kt` 的 `RecentBrowser` 默认只看本目录。用户主动查看收藏后，`library/FavoriteHistory.kt` 仅重读当前登录同一 IP 的收藏。选片先复查目录和文件，切目录清空临时队列。 |
| Mac 地址变更 | `ui/FavoriteAddressPicker.kt` 展示候选并核对新旧 IP。`LibraryContent` 在用户重新登录并读到原目录后调用 `LibraryStore.updateFavoriteAddress`。只改指定收藏，设备名和目录可读性均不能证明设备身份，不迁移播放数据。 |
| Mac 网络唤醒试用 | `ui/LibraryShelves.kt` 的收藏详情调用 `ui/MacWakeOption.kt`。只在用户确认后由 `library/MacWake.kt` 连接收藏地址的 TCP 445。端口响应不能证明唤醒或确认身份，仍需手动登录。见[真机对照表](docs/mac-wake-verification.md)。 |
| 电视片单 | `ui/PlaylistPanel.kt` 管保存、编辑和载入，`library/PlaylistStore.kt` 按主机 IP、目录和账号隔离片单。只用已授权目录的 `Entry.identity` 恢复顺序。载入时跳过失效项，保留原片单。 |
| 媒体库播放 | `ui/LibraryMovie.kt` 管单集播放，`ui/MovieSleepTimer.kt` 管跨集定时，`library/MovieRemote.kt` 管手机遥控。 |
| 书签与精确跳转 | `ui/MovieBookmarks.kt` 和 `ui/MovieTimeOption.kt` 共用 `ui/MovieControls.kt` 的 `seekToMoviePosition`。时间校验见 `library/MovieTime.kt`。书签由 `library/BookmarkStore.kt` 按 `Entry.identity` 独立存储。 |
| 投屏性能趋势 | `AirPlayService` 复用会话采样，`service/PerformanceTrend.kt` 保留最近 60 秒，`CastDiagnostics` 在结束时保存快照。`ui/PerformanceTrend.kt` 供实时和历史报告共用。曲线仅存内存，扫码仍用 `LocalChecks.kt` 的摘要。 |
| 网络与播放恢复 | `discovery/LinkRecovery.kt` 只把默认网络是否可用、是否变更传给诊断。`service/NetworkQuality.kt` 分别计时网络中断和直投再缓冲。`AirPlayVideoPlayer` 标识暂停、拖动与跳转。不要根据缓冲推断断网，测速仍由用户发起。 |
| 扫码工具与诊断 | [手机网页](app/src/main/assets) 由电视上的 NanoHTTPD 提供。工具选择看 `discovery/QuickGate.kt`，相册和单部短片看 `photo/`、`clip/`，投屏报告看 `service/CastDiagnostics.kt`。改接口时同步核对 HTML。 |
| 视频直链与 DLNA 试用 | 两者共用 `ui/NetworkVideo.kt` 和 `network/NetworkSession.kt`，独立于 AirPlay 直投。取流限制看 `network/VideoSource.kt`，DLNA 发现、控制与事件看 `network/Renderer*.kt`。 |

## 改动边界

- **会话隔离**　换设备或换片后，旧回调、计时器和遥控指令不能影响新会话。免打扰只暂停空闲接收，退出时按原状态恢复。
- **片尾与进度**　`library/EpisodeTimeline.kt` 区分手动定位、跳过片尾和自然播完。只有自然播完才新增已看标记。改动后同时检查电视和手机倒数、睡眠定时及 A–B 循环。
- **手机授权**　局域网 HTTP 工具各自授权。媒体库由电视先选片，手机只控制当前播放和已授权队列。切后台时立即撤销网页授权，参考 `ui/ShareReport.kt` 的 `WhileToolOpen` 和 `LeaveWhenHidden`。临时后台接收仅延续 AirPlay。
- **网络与隐私**　手机直链仅接受公网 HTTPS MP4（443 端口），禁用跳转。DLNA 额外允许控制端从自身私网 IPv4 提供 HTTP 视频。电视确认后才取流。日志和报告中不写入凭据、配对码、片名或完整链接。

## 构建与验证

准备 JDK 17、Android SDK Platform 37.0 和 Build Tools 36.0.0。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后，在仓库根目录执行以下命令。

```bash
./tools/prepare-native.sh          # 首次构建或缺少 jniLibs 时执行
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest   # 聚焦单个套件可追加 --tests '*HomeTvTest'
```

- **原生库**　`prepare-native.sh` 校验上游 APK 并提取预编译库。Gradle 直接打包 `app/src/main/jniLibs/`，不会编译 `app/src/main/cpp/`。预览版应用 ID 为 `home.jingyu.cast.preview`，需保留 [JNI 命名空间](NOTICE.md) `io.github.jqssun.airplay`。
- **按改动回归**　[代码与测试对照表](todo.md#代码入口) 列出各模块的用例。普通单测可能跳过 SMB 回环用例。装好 `impacket` 后运行 `python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest --rerun`，检查测试 XML 的 `skipped`。
- **集成验证**　先运行 `./gradlew :app:assembleRelease :app:lintRelease`，再按需运行 `bash tests/mirror.sh`、`bash tests/renderer.sh` 或手机网页测试。依赖和双浏览器命令见[完整回归步骤](todo.md#构建与回归)。

交接功能变更时，按 [todo.md 的记录方式](todo.md#更新交接记录) 保留任务编号，写明实际验证结果、未测项和下一步。用户操作有变化时同步更新 [README.md](README.md)。
