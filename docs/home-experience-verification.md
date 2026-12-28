# 镜屿投屏 2.1.0-alpha1 · 家庭播放验证

[家庭播放指南](JingyuCast-Home.pdf)　·　[电视工具](home-2.1/tv-tools.png)　·　[手机工具](home-2.1/tools-choose.png)　·　[媒体库登录](home-2.1/library.png)　·　[本机试播](home-2.1/samples.png)

[电视字幕校时](home-2.1/movie-offset.png)　·　[电视片尾操作](home-2.1/movie-next.png)　·　[手机遥控](home-2.1/remote-mobile.png)　·　[手机片尾操作](home-2.1/remote-next.png)

本分支 `feature/2.1-home-experience` 基于 [2.0 预览 1，76ff314](https://github.com/fttz8706/jingyutouping/commit/76ff314de43df798f393c04960e4a6d813737e17)。建分支前刷新了远端引用。该提交包含当时 `main` 及所有已获取的 1.2 至 1.9 功能分支。应用 ID 仍为 `home.jingyu.cast.preview`，版本号 14，最低 API 24。与 1.1 稳定版使用独立的数据目录。

## 本次范围

本版落实了调研中的 12 项功能和一次性后台接收。保留原有电视选片及播放中的手机遥控。没有增加播放前扫码选片、镜像缩放或旋转、多视频连续发送。首页仍为原来的六个入口。

| 需求 | 主要实现 | 可观察的结果 |
| --- | --- | --- |
| 01 找设备、测网络和兼容试用 | [连接诊断](../app/src/main/kotlin/io/github/jqssun/airplay/discovery/LinkProbe.kt)、[首帧](../app/src/main/kotlin/io/github/jqssun/airplay/renderer/FirstFrames.kt) | 手动启动反向测试。试用仅改变下次镜像的协商上限。首帧按输入、解码、提交窗口分别计时。 |
| 02 本机体检与故障恢复 | [体检页](../app/src/main/kotlin/io/github/jqssun/airplay/ui/HealthCheck.kt)、[短片](../app/src/main/kotlin/io/github/jqssun/airplay/ui/ClipPlayback.kt) | 断网仍可用内置样片。短片读不到时长时允许交给电视检查。播放失败时可查看转码方法，符合条件时可改用同片其他音轨。共享错误分别提供刷新、重新登录或重试。 |
| 04 连播、倍速与循环 | [播放菜单](../app/src/main/kotlin/io/github/jqssun/airplay/ui/ViewingControls.kt)、[片尾提示](home-2.1/remote-next.png) | 自然播放结束才记已看。仅本集停止不更改自动连播。下一集倒数 8 秒，电视与已配对手机均可取消。A–B 两点至少相隔 1 秒，手动跳出后解除。 |
| 05 字幕与音轨 | [匹配及计时](../app/src/main/kotlin/io/github/jqssun/airplay/library/Viewing.kt)、[播放页](../app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt) | 只读选中的 SRT。首选语言按可用轨道重新匹配。仅当前外挂字幕可调 ±60 秒，步长 0.1 秒。播放中和暂停后均以影片进度为准。 |
| 07 自动查找共享与别名 | [服务发现](../app/src/main/kotlin/io/github/jqssun/airplay/discovery/ShareDiscovery.kt)、[收藏和记录](../app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt) | 仅列出声明了 SMB 的私网 IPv4 地址和 445 端口。选中地址后需重新填入共享和凭据。别名随该收藏移除。已看标记最多 100 条，按位置、账户及文件版本隔离。 |
| 09 照片预览和放大 | [手机草稿](home-2.1/album-draft.png)、[电视相册](../app/src/main/kotlin/io/github/jqssun/airplay/ui/PhotoScreen.kt) | 手机本地整理、封面前置、移动和移除。确认才上传。电视在相册内用已解码位图查看 2 倍细节。 |
| 10 访客投稿 | [相册服务](../app/src/main/kotlin/io/github/jqssun/airplay/photo/PhotoServer.kt) | 主人发放一次 10 分钟邀请。访客仅可提交和查看可用数量。最多待审 8 张，共用 40 张与内存额度。到期或撤销后丢弃未接收照片及尚在传输中的旧请求。 |
| 11 手机工具 | [入口服务](../app/src/main/kotlin/io/github/jqssun/airplay/discovery/QuickGate.kt) | 每次只选照片、单部短片、网络检查或视频直链中的一项。电视默认焦点为取消。每项独立授权，不授予共享目录或影片遥控权限。 |
| 12 视频直链 | [地址策略](../app/src/main/kotlin/io/github/jqssun/airplay/network/NetworkSession.kt)、[播放器数据源](../app/src/main/kotlin/io/github/jqssun/airplay/network/VideoSource.kt) | 仅公网 HTTPS MP4 直链，须有 `.mp4` 路径，默认 443 端口。每次只收一次，电视显示域名，30 秒内无人确认则取消。不携带登录态，不跟随跳转，不解析播放列表。 |
| 13 单次报告 | [报告服务](../app/src/main/kotlin/io/github/jqssun/airplay/discovery/OneTimeReport.kt)、[手机示例](home-2.1/tools-report.png) | 只导出所选摘要。二维码两分钟内只读一次，由用户主动复制。AirPlay 保留最近 5 次，本地保留最近 5 种问题，均不写入文件。 |
| 14 本地免打扰 | [接收服务](../app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt) | 关、仅下次、每次。只暂停空闲接收，已手动暂停的保持暂停，旧页面无权恢复新会话。 |
| 15 DLNA 接收 | [发现](../app/src/main/kotlin/io/github/jqssun/airplay/network/RendererDiscovery.kt)、[控制](../app/src/main/kotlin/io/github/jqssun/airplay/network/RendererServer.kt)、[事件](../app/src/main/kotlin/io/github/jqssun/airplay/network/RendererEvents.kt) | 专用页面内临时开启 DMR，电视批准一个来源后接收控制。退出页面即关闭，恢复原 AirPlay 设置。 |
| 临时后台接收 | [应用生命周期](../app/src/main/kotlin/io/github/jqssun/airplay/MainActivity.kt) | 用户在前台主动开启。计时从第一次离开开始，再次进入和离开不延长。30 分钟到期后停止空闲接收，使用中的会话可继续至断开。 |

## 构建与回归

### 安装包核对

| 项目 | 检查结果 |
| --- | --- |
| 构建与静态检查 | `:app:assembleRelease`、`:app:lintVitalRelease` 和 `:app:lintRelease` 均通过。完整检查为 0 个错误、48 条警告。其中 30 条与工作区已有的调试版报告一致，另 18 条为工具链或依赖更新提示。 |
| 覆盖升级 | 与 2.0.0-alpha1 的包名、签名证书和权限列表逐项比较，三项一致。版本号从 13 升至 14。目标 API 37，最低 API 24。没有在电视上实测覆盖安装或迁移数据。 |
| 签名与对齐 | APK v2、v3 签名校验通过，`zipalign -c -P 16 4` 通过。签名证书 SHA-256 指纹为 `00c265bf45c279b6387859782b5dc67a3fbc57559310601923512e7ea7c62f93`。这是签名证书的指纹，每个安装包的文件摘要另见发行目录 `SHA256SUMS`。 |
| 原生接收库 | 含 `arm64-v8a`、`armeabi-v7a`、`x86_64`。对比原生库文件内容、架构及每种架构的 23 个 JNI 入口，均通过。 |
| 内置资源 | 从 APK 取出 7 个网页和 3 个试播文件逐字节比较，均与仓库一致。检查 DEX 中的接收服务、播放界面和数据源，未包含项目测试类或测试运行器。 |

在发行目录运行 `sha256sum -c JingyuCast-2.1.0-alpha1.sha256` 可同时核对安装包、源码包和 PDF 指南。用 `unzip -p JingyuCast-2.1.0-alpha1.apk META-INF/version-control-info.textproto` 读取安装包的 `revision`，可与本分支的构建提交比对。

### 已验证的行为

| 检查 | 结果与范围 |
| --- | --- |
| Android 单元测试 | `:app:testDebugUnitTest --rerun` 共 25 个测试套件，181 个用例全部通过，0 失败、0 错误、0 跳过。测试集包含 API 24、27、34 的模拟环境。下方的遥控器、共享和媒体读取用例已计入此数。 |
| 遥控器与授权 | 6 项 Android 14 模拟电视用例通过。检查了方向键、返回焦点、字幕、片尾取消和默认拒绝。切后台时保留测试端口，原报告票据立即返回 HTTP 410。恢复到前台后再试仍为 410。 |
| SMB 只读共享 | 3 项依赖临时共享的用例都实际执行。检查中文目录、同名及多语言字幕、随机读取、断线重连后完整读取，以及通过共享播放数据源定位样片。 |
| 文件读取与音轨 | Media3 打开两段 20 秒的内置样片。音画片含 1 条音轨，双音轨片含 2 条音轨和 1 条内嵌字幕。验证外挂 SRT 第 1 秒的字幕。对两段内置样片及共享上的双音轨片都跳转到第 12 秒对应的定位点，再读到片尾。 |
| 手机网页 | Chromium 与 WebKit 分别运行相册、播放遥控、连接检测、短片和手机工具，共 10 组通过。检查了手机与桌面布局、断线恢复、播放倒数、双向检测额度和单次报告。 |
| 照片 | 50 次服务会话、10,000 次切图、清空时在途请求、容量回收和会话隔离通过。浏览器验证了发送前整理、封面顺序、访客提交、主人审核与撤销。 |
| 网络视频 | Media3 发出指定范围的分段读取请求，内存应答使用样片中的实际字节。检查片源选择、请求头、读取内容，以及对重定向、网页、HLS 和 DASH 的拒绝。没有访问外部片源。 |
| 短片容量上限 | Java 堆限制为 64 MiB。取消 50 次传输后，以 512 个分块上传单个 256 MiB 样本，核对文件摘要完全一致，退出后检查缓存为空。 |
| 镜像 | 8 种解码器启动场景、连续 10,000 次画面回调、窗口重建、遮挡、末帧补交和资源回收通过。检查了先收到输入、再出现解码输出和成功提交窗口的情况。 |
| DLNA | 由独立的 UPnP 控制端读设备和服务描述，确认后测试播放控制及事件通知。详细步骤和待测项见下方兼容性记录。 |

回归期间发现，切到后台后，界面停止出帧可能推迟手机工具的清理。现由系统停止事件直接取消当前工具任务，先撤销授权，再异步关闭端口。恢复到前台不会重跑已取消的旧任务。

### 验证环境与边界

- 用 JVM、Robolectric、模拟解码器和显示驱动验证控制流程。指南里的电视图来自 960 × 540 的 Android 14 模拟界面，接收状态、地址、影片和播放数据均为演示数据。手机图来自本地浏览器。浏览器的 WebKit 引擎不能代表真实 iOS Safari。
- 使用 Chromium 打印 PDF，检查各页的图片均已载入，共 4 页。网页版在 320、390、640 和 960 像素宽度下没有横向溢出。
- 局域网测试通过回环地址运行。SMB 使用按次创建的只读临时共享和仓库内的样片。播放遥控使用模拟进度。DLNA 控制端没有读取外部媒体，测试不向局域网广播。
- 环境未连接 Redmi 电视、iPhone 或 Mac。没有实测家用路由器的组播、真实首帧耗时、电视硬解码能力、音画同步、后台唤醒、功耗或第三方视频应用的投送成功率。公开发布前请完成下方设备清单。

### 可以复现的检查

在仓库根目录执行。构建环境为 JDK 17、Android SDK Platform 37.0、Build Tools 36.0.0。预先准备好原生依赖，Python 的两个测试依赖可装在同一个临时虚拟环境。浏览器脚本要求 Node.js 能载入 `playwright-core`，并设置 `CHROME` 或 `WEBKIT` 为对应的可执行文件路径。

```sh
./tools/prepare-native.sh
python3 -m venv build/test-python
. build/test-python/bin/activate
python3 -m pip install impacket==0.13.1 async-upnp-client==0.49.2
python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest --rerun :app:assembleRelease :app:lintRelease
bash tests/mirror.sh
bash tests/renderer.sh
for browser in chromium webkit; do
  for suite in album remote diagnostics clip tools; do
    JINGYU_BROWSER="$browser" bash "tests/$suite.sh"
  done
done
```

直接运行 `:app:testDebugUnitTest` 时，依赖 SMB 环境的用例可能跳过。临时服务只监听 `127.0.0.1` 的随机端口，测试完成后关闭并删除临时目录。`tests/renderer.sh` 使用独立的 UPnP 控制端解析设备和服务 XML，模拟的只有电视批准及播放器时钟。发布包用 `tools/sign.sh` 签名后，再执行 `python3 tests/check-apk.py`。私钥与测试服务的数据不进入源码包。

如需复测单片传输上限，在剩余磁盘空间超过 384 MiB 的环境执行 `JINGYU_STRESS=1 JINGYU_BROWSER=chromium bash tests/clip.sh`。测试在样片后追加 MP4 的空闲数据块以达到上限，检查传输和回收，不评价 256 MiB 影片在电视上的解码性能。

## DLNA 兼容性记录

| 环境 | 设备发现 | 取流和播放 | 遥控、状态与切换 |
| --- | --- | --- | --- |
| `async-upnp-client 0.49.2`，本机回环 | 从指定设备描述地址读取并识别 DMR。未走真实组播 | 提交含查询参数的测试 URI，电视确认前处于等待状态。播放器时钟为模拟值 | 暂停、继续、跳转、查询位置、音量、静音、停止、事件订阅和取消订阅均通过 |
| 模拟 SSDP 请求和本机 SOAP、GENA 请求 | 检查匹配目标、设备标识与描述 | 检查来源归属、过期请求和竞争来源 | 旧请求失效。订阅回调限制在请求来源的高端口，不向订阅者发送片名和地址 |
| Redmi 上的 UPnP AV 播放器及家庭常用视频 App | 待真机对照 | 待测普通 MP4 与平台片源 | 待测切换设备、切回 AirPlay、锁屏和网络变化 |

只试用 UPnP AV 媒体播放设备。协议采用 [OCF 的 MediaRenderer 设备与服务定义](https://openconnectivity.org/developer/specifications/upnp-resources/upnp/mediaserver1-and-mediarenderer1/)。三个服务分别处理传输、播放器音量与连接信息。DLNA 可使用由控制设备自己提供的局域网 HTTP 视频，也可使用符合限制的公网 HTTPS 视频。局域网地址必须与控制连接的来源 IPv4 相同，不接受第三方内网地址。播放器不开放媒体目录。手机应用是否支持该协议、能否提供电视可访问的片源，需逐个确认。

## 真机验收顺序

| 操作 | 检查和记录 |
| --- | --- |
| 升级与回退准备 | 先记录现有预览版、收藏与画质。用同签名包覆盖升级。若安装了 1.1，同时只运行一个接收器。用方向键遍历首页、设置、更多工具和连接诊断，再逐层返回。 |
| iPhone 和 Mac 各投三次 | 分别记录系统与电视版本、首次发现、首帧输入、解码、窗口提交，以及肉眼见到画面的时间。做一次遮挡、一次切后台、一次断线重连。音乐报告不应出现镜像计时。 |
| 测速与兼容试用 | 同一位置测两个方向后，电视改接网线再测。结束当前连接，试用兼容模式一次，下一次重新核对原画质和自动画质偏好。测速只用于比较。 |
| Mac 共享 | 对比公布 SMB 服务和未公布两种情形。选择同名不同地址的电脑后检查账号和密码为空。试播带中英文 SRT 的两集，调晚 0.5 秒、暂停、拖动、倍速、循环、切集，核对偏好保留和校时归零。 |
| 片尾处理 | 开启连播并用手机取消倒数，再试立即播放、本集播完停、断网和返回。刷新目录后替换文件，确认旧的续播和已看标记不会套到新版文件。 |
| 两部手机发照片 | 主人本地整理后再确认。访客投稿、主人拒绝一张、接收一张，验证已接收前电视不展示。到期、撤销、切后台后用旧链接重试。电视放大照片，平移后还原。 |
| 自检和短片 | 断网试播两段样片，检查提示音和两条音轨。再传普通短片、过长视频和不适用的编码，检查失败页和换片、转码说明。退出后检查缓存。 |
| 直链与 DLNA | 先用自有公开 MP4，再用发送端提供的局域网 MP4。确认前取消一次，再允许。检查进度、拖动、暂停、继续、静音、关闭手机和退出接收。记录每款应用和协议，区分发现失败、权限限制和解码失败。 |
| 免打扰、后台与报告 | 分别从手动暂停和运行状态进入本地播放。检查退出恢复、30 分钟后台到期、到期时有投屏和短暂返回。离开时检查手机授权立即结束。选第二条报告并在手机读取两次，只允许第一次读取成功。 |

更多实现背景见 [Android 局域网服务发现](https://developer.android.com/develop/connectivity/wifi/use-nsd)、[Media3 选轨](https://developer.android.com/media/media3/exoplayer/track-selection) 与 [Android 后台启动界面的限制](https://developer.android.com/guide/components/activities/secure-bal)。
