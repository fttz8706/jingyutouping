# 镜屿投屏 · 家庭投屏功能调研

2026 年 12 月 25 日 · 1.0.0 · iPhone / Mac Pro / Mac mini → Redmi 电视

**优先解决三件事。** 手机和两台 Mac 能稳定找到电视，视频短时断网后能接着看，音乐和画面不同步时能自己校准。若家里的长视频集中放在 Mac mini 上，下一项最有价值的功能是让电视直接读取它的共享文件夹。

## 成熟产品里值得借鉴的做法

| 官方产品资料 | 厂商公开的功能 | 镜屿投屏可以怎么用 |
| --- | --- | --- |
| [乐播投屏](https://www.lebo.cn/TvIntroduce.jsp) | 电视硬件和网络环境检测，提供[兼容设置](https://www.lebo.cn/UseHelp.jsp) | 找不到电视和播放卡顿分别给出排查步骤。 |
| [AirScreen](https://play.google.com/store/apps/details?id=com.ionitech.airscreen) | 多协议接收、硬件加速、后台服务 | 检查电视解码能力。验证待机唤醒后，再决定是否常驻。 |
| [AirPin PRO](https://play.google.com/store/apps/details?id=com.waxrain.airplaydmr3) | 读取 NAS 和 Samba 共享、续播、多屏 | 让 Redmi 直接播放 Mac mini 文件，手机可以退出遥控页。 |
| [Airflow](https://app.airflow.app/) | 音画同步调节、字幕、播放列表、进度记录和手机遥控 | 先做音画校准，再给本地影片加字幕和续播。 |
| [Infuse](https://support.firecore.com/hc/en-us/articles/215090977-Streaming-From-a-Mac-PC-or-NAS) | 浏览 Mac 和 NAS 共享，手动添加地址和收藏夹 | 首次设置稍复杂的功能放进设置页，日常直接打开收藏。 |
| [Reflector](https://www.airsquirrels.com/reflector/features/device-control) | 隐藏画面并保留连接 | 切到聊天、密码或工作资料前，一键遮住电视画面。 |
| [AirServer Connect](https://support.airserver.com/support/solutions/articles/43000563611) | 批准、隐藏、静音和断开指定会话 | 家庭场景先避免意外抢投，再简化换设备的步骤。 |
| [Web Video Cast](https://apps.apple.com/us/app/web-video-cast-browser-to-tv/id1400866497) | 将网页中的媒体交给电视播放，支持 MP4 和 HLS | 先支持自有文件和电视可访问的媒体直链，明确播放条件。 |
| [Apple TV 照片](https://support.apple.com/zh-cn/guide/tv/atvb653f56b0/tvos) | 调整每张照片的停留时间、随机和重复播放 | 给已有扫码相册增加节奏与顺序控制。 |

## 如何看这份调研

依据厂商帮助页、商店说明和[本项目源码](https://github.com/fttz8706/jingyutouping/tree/e07c76d32be544e9ab74d1716aa682302bf530f8)。表中产品有接收端、发送端和播放器，比较的是具体功能。尚未在同一台 Redmi 上横测，无法给出延迟或稳定性排名。下文版本号和测试目标均为建议。

---

# 先让投屏找得到、播得稳

建议 1.1 · 保持电视端单独安装，沿用现有首页和遥控器操作

## 01　电视能镜像，却找不到音乐输出

**现状。** 应用分别发布镜像和音频服务，但首页名称只跟随镜像服务的注册结果更新。音频注册失败时，首页仍可能显示已就绪。这是代码中可见的风险，尚未在目标机复现。见[注册回调](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/discovery/NsdServiceManager.kt#L69-L89)、[首页判断](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/ui/Harbor.kt#L131-L144)和 [Apple 的 Bonjour 说明](https://support.apple.com/zh-cn/guide/deployment/dep9151c4ace/web)。

**建议。** 分别显示“屏幕镜像已发布”“音乐接收重试中”。只重试失败的服务，保留正在播放的会话。待机唤醒和网络切换后复查。诊断页可让手机扫码测局域网连通性，明确区分电视发布成功、手机能访问电视和系统列表能发现电视。

## 02　视频卡了一下，就退回了首页

**现状。** [直投播放器](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/renderer/AirPlayVideoPlayer.kt#L50-L58)收到最终失败回调后，提示错误并调用与正常结束相同的处理逻辑。[Media3](https://developer.android.com/media/media3/exoplayer/listening-to-player-events) 提供错误原因和重新准备播放的接口。

| 故障场景 | 建议的电视端行为 |
| --- | --- |
| 直投点播网络超时 | 若会话仍有效，保留播放点，最多再试两次。用户停止、换片或断开时立即取消。 |
| 直播短时断流 | 优先回到可播放的直播位置，超时后提供手动重试。 |
| 链接过期、格式不支持 | 提示重新投送或换播放器。已明确失败的请求不反复重试。 |
| 镜像停住或连接已断 | 静态桌面不按低帧率判故障。确认断线后恢复电视可发现状态，引导发送端重选电视。 |

## 03　能听到声音，但嘴型对不上

**建议。** 增加“声音早了 / 声音晚了”校准页，用拍手片段和小步调节帮助判断，保留恢复默认按钮。当前[延迟参数](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/Prefs.kt#L103-L106)需要重启接收，写入的是[协议设置](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt#L425-L433)。先验证哪种播放模式和调节方向有效，再开放对应选项。逐渐变大的偏差需要另查播放时钟。

**画质策略。** 结合持续丢帧、解码耗时和音频缓冲变化，建议下次连接切换 720p 兼容模式。用户确认后再切换，避免当前会话被打断。

---

# 用 Mac mini 做家庭媒体库

建议 1.2 · 适合在电脑上保存电影、课程、家庭录像的使用习惯

**理想体验。** 晚上打开电视，直接选择“继续看”。iPhone 扫码选下一集后可以锁屏，Mac Pro 继续办公。播放期间，保存影片的 Mac mini 需要保持唤醒且网络可达。

## 从文件夹到大屏

1. **Mac mini 共享指定目录。** 在系统设置里只为专用账号开放“家庭视频”目录的只读访问，不共享整块磁盘。参考 [Apple 文件共享](https://support.apple.com/zh-hans/guide/mac-help/mh17131/mac)和 [Infuse 的设置流程](https://support.firecore.com/hc/en-us/articles/215090977-Streaming-From-a-Mac-PC-or-NAS)。
2. **电视直接读取。** 增加可选的 SMB 文件共享入口。先支持手填地址、收藏目录和测试连接，再考虑自动发现。首次验证从普通 MP4 开始，确认可以拖动到片中、断开后重新打开。
3. **iPhone 或 Mac 控制。** 复用扫码配对界面，创建独立的临时遥控会话。提供播放、暂停、前后跳转、音轨和下一集。退出时清除授权，网页不接收 Mac 账号密码。

## 第一版做多大

| 功能 | 优先交付 | 需要验证的边界 |
| --- | --- | --- |
| 断点续播 | 本机保存影片标识和进度，可从头播放、清除记录 | 文件替换后不误用旧进度。直播、临时地址和镜像不记进度。 |
| 连续播放 | 文件名按集数自然排序，队列可增删，自动下一集可关 | 切换影片时取消旧任务。来源离线时保留队列。 |
| 字幕与音轨 | 同名 SRT、内嵌字幕、语言选择、字号与背景 | 测试中文编码、长字幕换行、多声道与电视解码兼容性。 |
| 手机遥控 | 控制电视自主播放的内容，显示进度和当前片名 | 不控制 iPhone 或 Mac 桌面，不把临时相册配对当作永久权限。 |

现有 [Media3 播放器](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/renderer/AirPlayVideoPlayer.kt#L72-L87)可以承接[队列](https://developer.android.com/media/media3/exoplayer/playlists)、[外挂字幕](https://developer.android.com/media/media3/exoplayer/media-items)和[选轨](https://developer.android.com/media/media3/exoplayer/track-selection)。仍需要增加 SMB 读取与随机定位、凭据保护、字幕显示层和独立的播放会话。当前 [AirPlay 断开逻辑](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt#L810-L825)会停止直投视频，家庭媒体库要单独管理。

## 如果常看的是手机视频

优先做“扫码发短片”。先支持自录、可解码的 MP4 或 MOV，传完后电视播放。限制体积和时长，显示进度，失败可取消，退出即清理。单独测试 iPhone 的 HEVC、HDR 和竖屏方向。现有相册使用明文 HTTP，仅适合可信局域网。

---

# 四个日常场景与真机验收

建议分批交付 · 先测 1.0 基线，再比较每项改动带来的效果

## 不增加首页负担的四个功能

| 场景 | 使用方式 | 相对工作量与限制 |
| --- | --- | --- |
| 家庭照片 | [现有轮播](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/ui/PhotoScreen.kt#L134-L146)固定 5 秒。增加 3、5、10 秒，随机播放、旋转、单张移除和剩余容量提示。 | 小到中。仍保留容量限制和退出清空。优先改间隔及删除。 |
| Mac 临时隐私 | 遥控器一键遮住画面并静音，再按恢复。适合切换聊天窗口、输入密码。 | 中。遮挡期间仍在传输。敏感操作应先断开，或用 [Mac 单窗口共享](https://support.apple.com/zh-cn/guide/mac-help/mchld7e543a0/mac)，以系统选项为准。 |
| 睡前听音乐 | 1 分钟无操作后进入暗色封面，15、30、60 分钟后结束本次接收。 | 小到中。测试断开后手机是否外放。要停止音源，可先用 [iPhone 计时器](https://support.apple.com/zh-cn/guide/iphone/iph8241d6b2a/27/ios/27)的停止播放功能。 |
| 三台设备轮换 | 保持当前投屏优先，电视按“换设备”后回到等待页，提示下一台选择电视。 | 中。先复用[结束投屏](https://github.com/fttz8706/jingyutouping/blob/e07c76d/app/src/main/kotlin/io/github/jqssun/airplay/ui/MainScreen.kt#L414-L429)。指定设备审批、多屏同显另评估原生接收能力。 |

## 建议的发布前测试

| 测试 | 建议验收目标，尚未实测 |
| --- | --- |
| 发现与连接 | iPhone、Mac Pro、Mac mini 各做 10 轮冷启动连接。记录首次发现、首帧时间的中位数和最慢值，分别核对镜像和音乐列表。 |
| 持续播放 | 镜像、视频直投、音乐各连续 60 分钟。记录卡顿次数和时长，比较第 1、30、60 分钟的音画偏差，不出现持续恶化或退出。 |
| 网络恢复 | 待机唤醒、电视有线与无线切换、短时断网各做 5 轮。分别记录服务重新出现、重新连接和视频恢复的结果。 |
| 设备轮换 | iPhone → Mac Pro → Mac mini 循环 10 轮。检查残留音频、黑屏、旧遥控授权和旧照片。 |
| 评分依据 | 记录 Redmi 型号、系统版本、网络、播放模式和素材。用同一段自录视频对比改动前后，区分首次配对与再次连接。 |

**暂缓开发。** 多路同屏、强制 4K 镜像和跨网投屏都会增加适配或维护成本。部分视频应用本身限制[隔空播放](https://support.apple.com/zh-cn/102661)，不承诺受保护内容可播。优先完成[已有真机清单](https://github.com/fttz8706/jingyutouping/blob/e07c76d/docs/verification.md)，再根据实际故障调整顺序。
