# 镜屿投屏开发交接与待办

**更新于 2027-01-01 · 2.5 字幕与存储开发中 · 试用基线 2.2.0-alpha2 · Android TV 接收端**

[接手顺序](#接手顺序) · [已开发功能](#已开发功能) · [验收与阻塞](#验收与阻塞) · [后续开发清单](#后续开发清单) · [代码入口](#代码入口) · [构建与回归](#构建与回归) · [更新交接记录](#更新交接记录)

## 接手顺序

**当前分支为 `feature/2.5-subtitles-storage`**，从 2.4 的 `42d2185` 切出。N25 [外挂 ASS、SSA、WebVTT](README.md#25-外挂字幕)、N26 [双语字幕](README.md#25-双语字幕)和 N27 [字幕样式](README.md#25-字幕样式)待真机验证。N28 已完成[两种媒体源的只读预研](docs/media-source-study.md)。N29 [U 盘与移动硬盘播放](README.md#25-u-盘与移动硬盘播放)待真机验证。N30 [进度备份与恢复](README.md#25-进度备份与恢复)待真机验证。下一项为 2.6 [网络视频与手机遥控](#网络视频与手机遥控)的 N31 HLS 点播直链预研。

**2.4 原开发分支为 `feature/2.4-home-cinema`**，从 2.3 的 `201884b` 切出。N19 [影视海报墙](README.md#24-影视海报墙)、N20 [电视剧自动分组](README.md#24-电视剧自动分组)、N21 [新增影片](README.md#24-新增影片)、N22 [影片详情](README.md#24-影片详情)、N23 [排序与筛选](README.md#24-排序与筛选)和 N24 [多用户观看档案](README.md#24-多用户观看档案)待真机验证。

**2.3 原开发分支为 `feature/2.3-cast-experience`**，从 2.2 的 `2d3ad9c` 切出。N11 已有[外录测量工具与实验步骤](docs/mirror-sync-study.md)，需要电视和发送端的数据才可判断自动补偿是否可行。手调行为保持不变。N12 的[同片对照](docs/mirror-pacing-study.md)没有显示稳定收益，保留原有追帧策略。N13 已接入实时和历史报告，曲线只在电视查看。N14 分开记录默认网络变化和直投再缓冲。N15 可在投屏结束后倒计时返回电视桌面，默认关闭。N16 已接入分场景常亮和静态画面保护。N17 可选择[电影、办公、游戏预设](README.md#23-镜像预设)并恢复自定义。N18 支持[四档临时后台接收](README.md#23-临时后台接收)。现有 2.2 试用包不含 N13–N17，临时接收仍固定 30 分钟。

**2.2 原开发分支为 `feature/2.2-daily-use`**，从本地 `feature/2.1-home-experience` 的 `b54e4c3` 切出，保留 2.1 的交接清单。

`main` 已快进到 2.4 的 `42d2185`。1.2 至 2.4 的功能分支已清理，原主分支与各阶段远端节点保存在 `archive/1.1` 至 `archive/2.4` 标签中，2.5 继续独立开发。

| 工作 | 可核对的进度 | 还差什么 |
| --- | --- | --- |
| 2.1 约定范围 | 上轮 15 项中明确排除 3 项，保留的 **12/12 已有首版**，另完成 1 项临时后台接收 | 已实现范围见 H 清单。DLNA 仍是试用功能 |
| 自动化验证 | Android **181/181**，双浏览器 **10/10**，镜像模拟与 DLNA 回环通过 | 结果对应 2.1 的构建，后续提交按影响范围重测 |
| 真机验收 | **0/9 组有完整实测记录** | V01–V09 缺 Redmi、iPhone、Mac 与真实家庭网络的验证，未测不计失败 |
| 后续增量 | **0/38 已完成**，2 项待开发、2 项待扩展、4 项待预研、1 项已预研、29 项待真机 | N01 记住 Mac 登录、N02 跨目录继续观看、N03 Mac 地址变更、N04 视频定时、N05 跳过片头片尾、N06 电视搜索、N07 永久播放列表、N08 影片书签、N09 精确时间跳转已有首版。N10 已有网络唤醒试用入口，仍需验证实际唤醒效果。N11 等待真实外录，尚未实现自动校准。N12 完成离线对照，待核对发送端协商与实际弱网表现。N13 投屏性能趋势图、N14 网络质量持续监测、N15 自动返回桌面、N16 常亮与画面保护、N17 镜像预设、N18 临时后台接收时长、N19 影视海报墙、N20 电视剧自动分组、N21 新增影片专区、N22 影片详情页、N23 排序与筛选、N24 多用户观看档案、N25 外挂字幕、N26 双语字幕、N27 字幕样式自定义、N29 外接存储播放和 N30 进度备份与恢复待真机。见[交接日志](#交接日志) |
| 发布 | [2.2 预览 2](docs/daily-use-verification.md) 的 APK 和源码包已在本地校验 | 未合并到 `main`，未发布 GitHub Release，实际覆盖升级待真机验证 |

1. 先看 [2.5 外接存储](README.md#25-u-盘与移动硬盘播放)、[2.5 字幕样式](README.md#25-字幕样式)、[2.5 双语字幕](README.md#25-双语字幕)、[2.5 外挂字幕](README.md#25-外挂字幕)、[2.4 海报墙](README.md#24-影视海报墙)、[2.2 变更](README.md#22-开发中)、[2.1 使用说明](README.md#21-家庭播放)、[四页指南](docs/JingyuCast-Home.pdf) 和 [验证记录](docs/home-experience-verification.md)。日常场景为 iPhone、Mac Pro、Mac mini 在家庭局域网向 Redmi 电视投送。手机侧沿用系统投屏和浏览器。
2. 核对工作树和远端，再决定开发起点。以下命令只检查分支和更新远端引用，不切换分支。

```sh
git status --short --branch
git fetch --no-tags origin
git log -1 --oneline HEAD
git merge-base --is-ancestor b54e4c3 HEAD
git merge-base --is-ancestor de203cb HEAD
git merge-base --is-ancestor 2d3ad9c HEAD
git merge-base --is-ancestor 201884b HEAD
git merge-base --is-ancestor 42d2185 HEAD
git rev-list --left-right --count HEAD...origin/feature/2.5-subtitles-storage
```

3. 开始 2.2 时，`main` 为 `ad342e7`，远端 2.1 为 `de203cb`，本地 2.1 多一条交接提交 `b54e4c3`。五个祖先检查均应返回 0。最后一行分别统计本地和远端独有的提交。若远端有后续提交，先比较差异，保留本地工作。
4. 按用户指定的编号接手。有设备先跑 V01、V02、V08，并补验 N04 定时、N05 跳过片尾与连播的交互、N06 输入法和焦点、N07 重登后的片单顺序和失效项，以及 N08 和 N09 跳转后暂停、字幕与 A–B 循环的表现。N10 按[真机对照表](docs/mac-wake-verification.md)分别验证 Mac mini 和 Mac Pro。N03 在 Redmi 测试 Mac 换 IP、同名异机和取消更新。N02 用同名影片核对跨目录续播、撤权和切换账号。N01 在 Redmi 上核对重启后使用、密码失效、忘记和同名异机。2.2 的 10 项已有首版，已打包 2.2 预览 2，按[试用清单](docs/daily-use-verification.md)做真机验收。2.3 补验 N11 外录对照和 N12 发送端协商。N13 在电视上核对曲线、长时负载与遥控器返回路径。N14 核对切网、失联和直投恢复。N15 验证电视桌面跳转、倒数取消和临时接收。N16 核对暂停暗屏、遥控唤醒、遮挡与退出后的系统休眠。N17 实测画质协商、音画校准和兼容试用后恢复。N18 用遥控器核对四档时长、首次离开计时、到期不打断投屏和工具授权撤销。2.4 补验 N19 本地封面、快速滚动、返回焦点和断线。N20 核对多季、重名剧、版本选择、特别篇与返回焦点。N21 验证冷启动基线、增删改名、断网与切换账号。N22 验证遥控器长按、轨道信息、超大文件和取消读取。N23 核对大目录的筛选速度、焦点恢复与队列连播。N24 用同一个 Mac 账户切换档案，核对旧记录、登录、断开和删除。N25 按[试播步骤](README.md#25-外挂字幕)核对多格式字幕、时间轴和切轨。N26 验证双轨校时、快进回退、倍速、长句和缺轨换集。N27 检查样式预览、保存与放弃、档案隔离、双语长句和内嵌字幕定位。N28 仅有本机协议验证，真实服务器及电视验证范围见[报告](docs/media-source-study.md)。N29 检查电视文件选择器、拒绝授权、断开重挂和同名卷。N30 检查备份文件的创建、打开、取消、冲突选择和重新匹配。暂无设备时从 N31 接手，用自有 HLS 清单预研每级请求的来源限制。
5. 交接时更新本文件的数字、单项和证据。开发、真机验收、推送分支和正式发版分别记录。2.2 预览 2 已在本地打包，尚未对外发版。下文 2.1 的安装包、测试统计和校验值仅对应当时的构建。

原工作区另有未跟踪的 `docs/product-research-2.0.md` 和 `docs/JingyuCast-Roadmap.pdf`。这两份早期调研包含后来明确排除的候选项。本文件已收录接手所需的范围和状态，新克隆无需依赖这两份文件。

### 明确排除和暂缓的范围

| 上轮编号 | 用户明确排除 | 需要保留的已有能力 |
| --- | --- | --- |
| H03 | 播放前扫码选片、手机浏览共享目录 | 电视先打开影片，已配对手机可控制当前播放及电视已选队列。N06 是电视端搜索 |
| H06 | 镜像画面放大和旋转 | 相册照片的旋转、放大、平移，已有视频画面适配及镜像遮挡 |
| H08 | 连续发送多个视频或手机批量上传队列 | 单部短片分块续传、媒体库连播。N34 只控制已提交的这一部 |

以上三项不进入后续待办统计。除非用户明确改变范围，不通过新入口间接实现。**另行暂缓**多路同屏、强制 4K/60 帧、通用 Google Cast 或 Miracast 接收、手机耳机回听、逐设备 AirPlay 白名单、录屏、跨网控制、开机自启和永久后台接收。不承诺受保护内容可播放。

## 已开发功能

### 历史基线

下表便于定位引入功能的版本和回归记录。旧版文档描述当时行为，同一功能以当前代码和 2.1 说明为准。

| 版本和代表提交 | 已具备的能力 | 证据 |
| --- | --- | --- |
| 1.0–1.1 · `ad342e7` | AirPlay 镜像、视频直投、音乐、局域网相册，增强设备发现、直投重试、连接诊断和音画校准 | [基础验收](docs/verification.md) |
| 1.2 · `264f371` | SMB 只读浏览、断点续播、自然顺序连播、字幕音轨、手动队列、手机遥控、断线续读 | [媒体库](docs/library-verification.md) |
| 1.3 · `286b872` | 相册轮播间隔、随机、循环、旋转和移除 | [相册](docs/album-verification.md) |
| 1.4 · `ac3f4c0` | 音乐暗屏、唤醒、15/30/60 分钟结束本次音乐接收 | [音乐](docs/music-verification.md) |
| 1.5 · `5904afa` | 防抢投、换设备、镜像遮挡并静音、显示验证码前确认、局域网诊断 | [设备](docs/devices-verification.md) |
| 1.6 · `f924a6d` | 手机发送单部短片、分块续传、文件检查、电视独立播放、退出清缓存 | [短片](docs/clip-verification.md) |
| 1.7 · `8230903` | 多目录收藏、当前目录继续观看、已授权队列选集 | [收藏与队列](docs/hub-verification.md) |
| 1.8 · `1f31bb1` | 镜像追帧保护、手动延后画面 0–80 毫秒、断开后的自动画质调整 | [镜像](docs/mirror-verification.md) |
| 1.9 · `3234687` | 最近投屏报告、资源采样、播放缓冲停滞恢复 | [报告](docs/reports-verification.md) |
| 2.0 · `76ff314` | 接收启动、窗口重建和静止画面恢复、遥控焦点、低内存与空闲资源优化 | [电视优化](docs/optimization-verification.md) |

### 2.1 已交付清单

H 编号沿用上一轮调研，H16 是额外完成的临时接收。勾选表示已有可运行实现和对应的本地验证，真机签收单列在 V 清单。具体实现和截图见 [2.1 逐项记录](docs/home-experience-verification.md#本次范围)。

- [x] **H01 连接诊断**　投屏指南直达「找不到电视」。默认只读，反向测速由手机主动触发。分别记录首个输入、解码输出、可见窗口提交。下次镜像可单次试用 720p、30 帧、H.264。
- [x] **H02 离线体检与错误恢复**　两段 20 秒样片检查音画、字幕和双音轨。短片预读时长，电视复检，失败时可查看转换方法。共享按错误分别提供重试、刷新或登录。
- [x] **H04 媒体库播放**　本集播完停、可取消的 8 秒倒数、0.75/1/1.25/1.5/2 倍速、A–B 循环。电视和播放中的手机遥控均可操作。队列可在电视调序。
- [x] **H05 字幕与音轨**　多语言同名 SRT、语言偏好和手动选轨。仅当前外挂字幕可校时 ±60 秒，步长 0.1 秒，切片或换字幕归零。
- [x] **H07 Mac 共享与收藏**　发现主动公布的 SMB 服务，选中填地址，凭据重新输入。支持收藏别名、已看标记、推荐下一集。
- [x] **H09 照片预览**　手机本地整理、移除、排序和选封面，确认后发送。电视可查看照片的 2 倍细节并平移。
- [x] **H10 访客投稿**　主人发放 10 分钟邀请，访客只投稿，主人审核后上屏。待审最多 8 张，和已接收照片共用总额度。撤销或过期清理未接收内容。
- [x] **H11 手机工具**　一个入口选择照片、单部短片、网络检测或视频直链，一次一项。电视默认焦点在取消，各任务独立授权。
- [x] **H12 网络视频直链**　支持无需登录、无需重定向的公网 HTTPS MP4 直链。电视展示来源，30 秒内确认。未开放网页解析、播放列表或直播。
- [x] **H13 单次诊断摘要**　选择一条报告后两分钟内只读一次。最近 5 次 AirPlay 报告和最近 5 种本地问题保存在内存中，摘要不含片名、账号、地址或验证码。
- [x] **H14 本地免打扰**　可选关闭、仅下次或每次。只暂停空闲 AirPlay 接收，保留本地所需网页，退出后尊重原有手动暂停状态。
- [x] **H15 DLNA 接收（试用）**　只在专用页面提供 UPnP AV 媒体播放设备。已实现发现、来源确认、播放、暂停、定位、停止、播放器音量、静音和事件通知。常用 App 仍待 V08 实测。
- [x] **H16 临时后台接收**　主动开启，首次离开后计时 30 分钟，短暂返回不续期。到期不打断活跃投屏，也不延长网页或媒体库授权。

## 验收与阻塞

### 已验证到哪一步

以下是 `de203cb` 的[回归结果和已知边界](docs/home-experience-verification.md#构建与回归)。本次交接复核了留存的测试 XML、Lint 报告、APK 内的提交号和三份文件摘要。未重跑应用测试，未连接用户设备。

| 检查 | 已有结果 | 尚不能据此确认 |
| --- | --- | --- |
| Android 与电视 UI | 25 个套件，181 个用例，0 失败、0 错误、0 跳过。包含 API 24、27、34 模拟环境、方向键和生命周期测试 | Redmi 固件焦点、电视遥控键值、系统后台限制 |
| SMB 与播放器 | 3 个依赖临时共享的用例实际执行。覆盖只读目录、重连、字幕、双音轨和样片定位到第 12 秒 | 休眠 Mac、真实 NAS 性能和硬解码能力 |
| 手机网页 | Chromium、WebKit 各跑相册、遥控、诊断、短片、工具，共 10 组通过 | iPhone 相机和 Safari 的真实授权、锁屏、切后台 |
| 容量与清理 | 相册 50 次会话、1 万次切图。短片 50 次取消后完整传输单个 256 MiB 样本，512 块摘要一致 | 电视低内存长期运行和大型视频解码 |
| 镜像、直链、DLNA | 模拟解码与显示回调通过。直链分段读取用本地样片应答。独立 UPnP 控制端已验证本机回环控制与事件 | 家庭路由器组播、公网取流、真实画面及商业 App 成功率 |
| 发布构建 | Release 构建和 Lint 通过，0 错误、48 警告。30 条与已有报告相同，18 条是工具链或依赖更新提示 | 依赖更新或新设备的兼容性仍需单独验证 |

### 真机验收清单

**当前阻塞**为缺少目标电视、发送端及同一家庭网络的实测记录。可继续做独立功能和模拟回归。下列 9 组对应 [原验收表](docs/home-experience-verification.md#真机验收顺序)，按组更新，部分通过时保留未勾选并写明剩余场景。

- [ ] **V01 安装与升级**　记录旧版设置、收藏和配对。用同签名 2.1 覆盖 2.0，检查数据、六个入口、焦点与返回。与 1.1 共存时仅运行一个接收器。
- [ ] **V02 AirPlay 实际连接**　iPhone、Mac Pro、Mac mini 各投三次。记录发现率、首帧三个阶段与人眼可见时间。切人、遮挡、锁屏、重连时检查残帧和声音。单独核对音乐输出。
- [ ] **V03 网络与兼容试用**　Wi-Fi 与电视有线接入分别做双向测试。试用一次兼容模式，下一次确认恢复原画质和自动策略。网页可达、系统可发现、视频能播放分别记结果。
- [ ] **V04 Mac 共享**　验证自动发现与手填、同名不同地址、重新登录、休眠后断线续读。中英文字幕调晚 0.5 秒，暂停、拖动、倍速、循环、切集后核对偏好与校时。
- [ ] **V05 片尾与记录**　分别从手机、电视取消下一集，验证立即播放、本集播完停、断网和返回。换掉同名文件后不沿用旧进度和已看标记。
- [ ] **V06 相册与访客**　两部手机分别扮演主人和访客。确认未审核照片不上屏，撤销、过期、切后台后旧链接无效。检查容量回收与照片细节还原。
- [ ] **V07 本地样片与短片**　离线试播音画、双音轨、字幕。传普通视频、竖拍 HEVC、过长或不兼容文件，检查方向、提示、换音轨、取消和退出清理。
- [ ] **V08 直链与 DLNA**　依次测试自有公开 MP4、由控制端提供的局域网视频、一款已知支持 UPnP AV 的播放器及家庭常用 App。逐款记录发现、批准前取消、首帧、定位、音量、停止、切回 AirPlay。补全 [兼容表](docs/home-experience-verification.md#dlna-兼容性记录)。
- [ ] **V09 免打扰、后台与报告**　分别从运行、手动暂停进入本地播放。检查计时中重入、到期时空闲和正在投屏两种状态、后台耗电和唤醒。2.2 核对 30 分钟，2.3 按 N18 核对四档。确认手机授权随离开结束，报告仅第一次可读。

实测记录至少保留日期、构建提交、设备与系统、发送 App 版本、网络接法、样片类型、步骤、预期、实际、成功次数/总次数、证据路径。若失败，附最短复现路径和下次验证条件。不要附账号、真实片名、私网地址、配对码或完整媒体链接。

## 后续开发清单

N01–N38 与上轮 38 条建议一一对应。**按新增目标计数**，已有相邻能力写在条目里，不折算成完工百分比。分组、优先级及验收标准供排期参考，尚未定版。版本号可调整，编号保持不变。

| 建议版本 | 候选范围 | 待开发 | 待扩展 | 待预研 | 已预研 | 待真机 | 已完成 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 2.2 | [日常使用](#日常使用) N01–N10 | 0 | 0 | 0 | 0 | 10 | 0/10 |
| 2.3 | [投屏与电视体验](#投屏与电视体验) N11–N18 | 0 | 0 | 0 | 0 | 8 | 0/8 |
| 2.4 | [家庭影视中心](#家庭影视中心) N19–N24 | 0 | 0 | 0 | 0 | 6 | 0/6 |
| 2.5 | [字幕与存储](#字幕与存储) N25–N30 | 0 | 0 | 0 | 1 | 5 | 0/6 |
| 2.6 | [网络视频与手机遥控](#网络视频与手机遥控) N31–N36 | 2 | 2 | 2 | 0 | 0 | 0/6 |
| 2.7 | [DLNA 兼容与共存](#dlna-兼容与共存) N37–N38 | 0 | 0 | 2 | 0 | 0 | 0/2 |
| 合计 | 6 个候选版本 | 2 | 2 | 4 | 1 | 29 | **0/38** |

- **待开发**表示还没有该项用户操作。**待扩展**表示已经有可复用的部分实现。**待预研**表示要先确认设备、协议或资源是否允许，再决定实现范围。**已预研**表示已有验证结果，产品接入仍待评估。
- **P1** 优先解决高频操作和恢复问题。**P2** 改善易用性。**P3** 按设备、素材和使用频率评估。P1 不表示已获准修改产品默认行为。
- **3.0** 是建议的稳定化节点，按届时选入的范围做全量回归、真机复测、升级与发布核对。它不占第 39 项，也不要求先做完全部候选。

### 首批工作怎么拆

首批 6 项 P1 的入口与注意事项见下表。每行给出能先验证的一小步，实际范围按用户选择确定。

| 涉及事项 | 第一步 | 容易漏掉的关系 |
| --- | --- | --- |
| N04 视频定时 | 用 [MovieSleepTest](app/src/test/kotlin/io/github/jqssun/airplay/MovieSleepTest.kt) 验证时钟和切集，用 [HomeTvTest](app/src/test/kotlin/io/github/jqssun/airplay/HomeTvTest.kt) 验证遥控器和到期退出 | [MoviePlayback](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieSleepTimer.kt) 持有跨集定时。`ViewingControls` 随单集重建。到期优先于手动、自动和手机选集 |
| N05 跳过片头片尾 | 查看 [EpisodeTimeline](app/src/main/kotlin/io/github/jqssun/airplay/library/EpisodeTimeline.kt)、[电视设置](app/src/main/kotlin/io/github/jqssun/airplay/ui/SkipOptions.kt) 和[时间轴测试](app/src/test/kotlin/io/github/jqssun/airplay/EpisodeTimelineTest.kt) | 跳过片尾只清续播点，不新增已看标记。自然播完和跳尾共用连播判断，保留定时到期和本集播完停的优先级 |
| N01、N02、N03 共享登录与续播 | 同机换 IP 要手动核对、重新登录。同名异机不复用凭据。换账号不显示原账号的进度。文件大小或修改时间变化时忽略旧进度 | 设备身份、读取权限、影片标识是三次独立判断。N02 只使用本次登录。设备名称、服务器 GUID 和可读目录均不能作为自动登录的身份依据 |
| N33 直链恢复 | 从 `NetworkVideo.kt` 中 `NetworkPlayer` 的 `onPlayerError` 回调入手，先用本地应答模拟一次断流和过期链接 | 只在当前授权请求内恢复。与 N31、N32 的清单和直播支持分开交付 |

### 日常使用

入口在「家庭媒体库」。登录与身份见 [LibraryScreen.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[ShareDiscovery.kt](app/src/main/kotlin/io/github/jqssun/airplay/discovery/ShareDiscovery.kt)、[Catalog.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/Catalog.kt) 和 [LibraryStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt)。播放与遥控见 [LibraryMovie.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt)、[ViewingControls.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/ViewingControls.kt)、[MovieRemote.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieRemote.kt)。

- [ ] **N01 记住 Mac 登录凭据** · `待真机` · P1\
  手动登录并列出已收藏目录后可主动保存或替换登录。Android Keystore 管理 AES-GCM 密钥，账户、密码和 SMB 服务器标识只以密文存放在本机免备份目录。每次复用由用户在原 Mac 核对 IP 并主动确认，默认手动登录。连接前检查授权，每次 SMB 认证前核对同一连接的服务器标识。缺失、变更或读取密钥失败时停止使用。见[使用说明与限制](README.md#22-开发中)。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `ee7bd07`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 用测试专用只读账号验证 Redmi 重启后的密钥与保存记录。改密码后验证无自动重试，手动登录成功才可替换。用另一台同名 Mac 验证不能按名称复用。测试「忘记登录」、移除收藏、改址与密钥不可用。核对网页、日志与备份均无凭据，验收记录不要附敏感信息。
- [ ] **N02 跨目录继续观看** · `待真机` · P1\
  「继续观看」默认只看本目录。选「查看收藏进度」后，使用本次登录逐个读取同一 IP 的收藏，按最近观看时间汇总未看完的影片。跳过离线或无权目录，选片时重新检查收藏、读取权限、文件版本和进度。切目录会清空临时队列。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `4d56bb5`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 用同一 Mac 的两个收藏播放同名影片，再核对进度、目录、字幕和队列。换账号、替换文件、移除收藏或撤权后刷新，确认不再显示原记录。检查等待时返回、切后台、单条删除和全局清除。其他 Mac 需单独登录。
- [ ] **N03 Mac 地址变更恢复** · `待真机` · P1\
  在收藏详情或原收藏连接失败页选择「更新 Mac 地址」。按私网 IPv4 区分候选，也可手动输入。用户在原 Mac 核对新地址并确认后，需要重新登录。成功列出原路径才替换这一条收藏，保留顺序、别名和默认位置。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `eaf32e8`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 分别试同机换 IP 和另一台同名 Mac。核对确认前不提交凭据，取消、切后台、电视 IP 变化或读取失败不改收藏，成功后重开仍是新地址。设备名和目录可读性不足以确认身份，不迁移进度、已看、书签、片单或跳过设置。
- [ ] **N04 视频睡眠定时** · `待真机` · P1\
  电视播放设置提供 15/30/45/60/90 分钟、重设和取消。暂停、重试和切集保留截止时间，退出播放清除。到期走现有播放器退出流程，保存有效进度并取消待播倒数，不关电视，不修改长期连播设置。
  - 2026-12-29 · Codex · `feature/2.2-daily-use` · 已推送 `662dd86`。见[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 真机补验时，播放一部长片并在中段暂停到期，确认重开时可续播。再试切集、重设、手动退出后重开，以及在片尾倒数时到期，确认不再连播、已看标记保留。
- [ ] **N05 按目录跳过片头片尾** · `待真机` · P1\
  默认关闭。按主机 IP、目录和账号保存 0–999 秒的片头和片尾设置，最多 100 条。支持本集取消、目录重置和跳片头后 5 秒内撤销。续播、手动定位和 A–B 循环优先，扣除片头片尾后至少保留 10 秒内容。
  - 2026-12-29 · Codex · `feature/2.2-daily-use` · 已推送 `3f3df36`。见[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 真机补验时，保存片头和片尾秒数后重新登录，试短片、续播、手动拖回、本集取消和目录重置。用 2 倍速在 1 秒片尾前暂停再恢复，核对电视和手机的倒数文案。对比自然播完与跳过片尾的已看标记，确认 A–B 循环、本集播完停和定时到期优先。
- [ ] **N06 电视端影片搜索** · `待真机` · P2\
  只搜索电视已加载的当前目录。片名、集号和拼音首字母可用空格组合，集号按完整数字段匹配。API 29 起有系统转换支持时可简繁互搜。清空并返回后恢复原焦点。目录截断时保留提示和连播限制，手机不获取搜索接口或目录。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `0e76a0e`。见[搜索代码和用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 真机补验时，滚动到第二屏再打开搜索。用遥控器、输入法测试连续改词、无结果、选中播放、右键入队和清空返回。核对原焦点和默认连播顺序，换账号后检查搜索词已清空。
- [ ] **N07 永久播放列表** · `待真机` · P2\
  电视端「我的片单」支持保存当前队列、命名、重命名、调序、移除单项和删除整单。换目录或断开会清空临时队列。重新登录后只匹配本账号已读取的当前目录，按原顺序载入可用项。缺失或同名但大小、修改时间有变的项目保留原位，载入时跳过。全部不可用时不允许载入。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `f99cfe5`。见[片单代码和用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 真机补验时，保存并调序后重启电视，用原账号和其他账号分别登录。移走一部影片，同名替换另一部，核对载入顺序、确认替换、移除缺失项与连播。还原原文件并刷新，检查未移除项能否恢复。删除片单后核对队列、观看进度和共享文件。
- [ ] **N08 影片书签** · `待真机` · P2\
  电视播放设置支持添加当前位置、跳转、重命名和删除书签。按毫秒保存和排序，同一位置不重复添加。重新打开相同影片可用，换账号或文件版本后隔离。删除书签不影响续播进度和已看标记。跳转不改变播放或暂停状态，目标在 A 之前或达到 B 时解除 A–B 循环。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `a8fe9f1`。见[书签代码和用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 真机补验时，在播放和暂停状态分别添加书签，测试重名、长列表、输入法、重开后跳转与删除。检查字幕、进度、片头片尾、A–B 终点和定时到期。换账号、换同名文件复测隔离，并核对删除书签后仍能续播。
- [ ] **N09 精确时间跳转** · `待真机` · P2\
  电视播放设置支持按时、分、秒预览并确认跳转。小时不按 24 取模，分秒限 0–59，至少填写一项。时长未知、目标达到片尾或播放器不支持定位时不跳转。输入法完成键只移动焦点。与书签共用跳转逻辑，保留播放或暂停状态，跳出 A–B 循环前提示。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `fac8d7a`。见[时间跳转代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 真机补验时，分别在播放和暂停时打开面板，用遥控器和输入法操作。验证返回、取消、非法数字、片尾边界、缓冲后重试。跳到循环区间内、B 点和区间外，核对字幕校时、电视进度与手机遥控进度。
- [ ] **N10 Mac 网络唤醒** · `待真机` · P2\
  用户在电视收藏目录中确认后，尝试访问该收藏地址的共享端口，依赖 macOS 和网络自身的唤醒能力。最多 4 次、总预算 12 秒，响应即停，超时提示手动唤醒。取消或切后台终止等待。只检查连通性，不广播、不提交凭据、不自动登录。
  - 2026-12-30 · Codex · `feature/2.2-daily-use` · 已推送 `49eee30`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 按[真机对照表](docs/mac-wake-verification.md)记录 Mac mini 和 Mac Pro 的能源开关、网络接法、清醒基线、睡眠后电视尝试及手动唤醒对照。端口响应不计作唤醒证据。

### 投屏与电视体验

从 [AirPlayService.kt](app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt)、[MirrorQuality.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/MirrorQuality.kt)、[MirrorTiming.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/MirrorTiming.kt)、[CastDiagnostics.kt](app/src/main/kotlin/io/github/jqssun/airplay/service/CastDiagnostics.kt)、[MainActivity.kt](app/src/main/kotlin/io/github/jqssun/airplay/MainActivity.kt) 和 [Harbor.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/Harbor.kt) 进入。先保留同机旧版基线，再测延迟、掉帧、内存、发热与功耗。

- [ ] **N11 镜像自动音画校准** · `待真机` · P3\
  先用同步样片和外部观测比较实际误差与应用能取到的时序。缓冲量不能直接当作音画误差。若估计可靠，再做可取消的建议或校准，保留手调和一键还原，换设备归零。
  - 2026-12-30 · Codex · `feature/2.3-cast-experience` · 已添加[外录测量与对照步骤](docs/mirror-sync-study.md)。本次仅测量，自动补偿仍待评估。用 Redmi 对照本地播放和镜像，记录不同手调档位的偏差、缓冲与丢帧，换发送端后重新测量。
- [ ] **N12 镜像实时画质保护** · `待真机` · P2\
  已有会话内追帧及断开后调档。先列出无需重连能改变的解码、渲染参数，单独验证发送端协商限制。同片弱网对比卡顿、延迟和恢复，避免来回振荡，若无法稳定改善，保留原策略。
  - 2026-12-30 · Codex · `feature/2.3-cast-experience` · 已推送 `49844a1`。[28 组对照](docs/mirror-pacing-study.md)显示实验方案减少了成批积压时的目标倒退，但增加追帧、延长恢复时间，某些场景还会改变下次连接建议。电视沿用原策略。
  - 用固定档位检查空闲接收端公告，再对照真实 Mac 和 iPhone 的接收尺寸、帧率、卡顿与恢复。实验方案仅存在于回放工具。见[实机步骤](docs/mirror-pacing-study.md#复现与实机验证)。
- [ ] **N13 投屏性能趋势图** · `待真机` · P2\
  实时报告和最近 5 份 AirPlay 报告可看最近 60 秒。镜像显示输入帧率、区间丢帧与音画缓冲，音乐显示音频缓冲，直投显示区间等待时长。每份最多保留 31 个播放采样和 7 个资源采样。仅在内存保存，低内存清掉曲线并保留汇总。退出图表停止绘制，服务销毁清空报告。
  - 2026-12-30 · Codex · `feature/2.3-cast-experience` · 已推送 `2c08b95`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 用含 N13 的开发包在 Redmi 上投屏超过一分钟。先静止，再滚动和旋转，遮挡后恢复。对照直投暂停与真实缓冲，换发送端再查看两份报告。核对低内存、待机和退出后的占用，并与 2.2 预览 2 比较负载。
- [ ] **N14 网络质量持续监测** · `待真机` · P2\
  实时、历史和扫码摘要分开统计默认网络变更、失联与恢复，以及 AirPlay 视频直投开始播放后的短暂缓冲、持续缓冲和恢复播放。连续等待满 4 秒只计一次持续缓冲。无网络故障证据时保留「原因未知」。复用现有回调，不自动测速或上传。
  - 2026-12-30 · Codex · `feature/2.3-cast-experience` · 已推送 `450cc14`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 用 Redmi 电视分别验证 Wi-Fi 与网线无缝切换、同网换地址、短暂断开后重连、网络先恢复但视频仍在等待。对照首播、暂停、拖动、快进和片源卡顿。观察时长含网络复查延迟。换设备、重启服务后核对旧报告与新会话隔离，扫码核对摘要不含地址。
- [ ] **N15 投屏结束自动返回桌面** · `待真机` · P2\
  在「设置 → 更多工具 → 投屏结束返回桌面」选关闭、15 秒、30 秒或 60 秒，默认关闭。AirPlay 结束且最后一条连接断开后，只在前台首页倒数。操作遥控器、打开工具或本地播放、接到配对或直投请求、重新连接、失去焦点或重启接收服务时取消。兼容试用结束、应用待生效设置和音乐睡眠定时可能触发服务重启。到期再次检查空闲状态，后台接收沿用原有策略。
  - 2026-12-31 · Codex · `feature/2.3-cast-experience` · 已推送 `0c39479`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - Redmi 真机上用 iPhone 和 Mac 覆盖镜像、音乐、直投结束，核对 3 个时长、关闭与重启保留。测试倒数最后一秒按确认、返回、重连、切换设备、上传、配对与待机。检查系统桌面是否可打开，以及临时接收开关两种状态下能否重新发现电视。
- [ ] **N16 常亮策略与静态画面保护** · `待真机` · P2\
  「设置 → 更多工具 → 常亮与画面保护」可分别切换镜像与 AirPlay 视频、本地与网络视频、照片轮播和音乐。静态保护可关或选 5、10、15 分钟，默认 5 分钟。视频暂停、照片不再切换或镜像停止出帧后，超时暗屏并交还系统休眠。音乐仍可独立使用 1 分钟暗屏。空闲首页、仅连接、后台和画中画不要求常亮。镜像采样解码输出帧数，不读像素，持续发送相同内容仍会计作新帧。
  - 2026-12-31 · Codex · `feature/2.3-cast-experience` · 已推送 `00ca87f`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 用 Redmi 核对系统休眠时间短于及长于保护时间时的行为。实测视频播放、暂停和恢复，照片单张和轮播，音乐暗屏，镜像静止、遮挡后按确认、重连、后台、画中画和退出。检查首次按键不穿透、隐藏画面不泄露、系统常亮设置不变。
- [ ] **N17 电影、办公、游戏使用预设** · `待真机` · P2\
  首页「画质 → 使用预设」展示[各场景参数](README.md#23-镜像预设)。只持久化预设标识，恢复自定义后启用原手动设置。音画校准值和本次会话的画面微调独立。切换前检查连接、配对和待播放请求。兼容试用临时覆盖视频协商参数，镜像与音乐共用自动音频缓冲。
  - 2026-12-31 · Codex · `feature/2.3-cast-experience` · 已推送 `305b064`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 电视用 iPhone、Mac 对照三种预设下的实际分辨率、帧率、缓冲与音画表现。验证电影模式断开后调档，办公和游戏模式保留上限，兼容试用结束、应用重启和恢复自定义后与保存值一致。记录游戏操作延时，未经实测不承诺改善。
- [ ] **N18 自定义后台接收时长** · `待真机` · P2\
  在「设置 → 更多工具 → 离开后保留接收」选择[15、30、60 或 120 分钟](README.md#23-临时后台接收)，默认关闭。首次离开时确定截止时间，重入不续期。计时后换档要先关闭。取消或到期不打断现有投屏。相册、媒体库和网页授权仍随离开结束。
  - 2026-12-31 · Codex · `feature/2.3-cast-experience` · 已推送 `5415f4e`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - Redmi 真机用 iPhone 和 Mac 核对四档时间、返回桌面后发现电视、待机唤醒与耗电。分别测试手动离开、自动返回、重入、关闭、空闲到期、投屏中到期和最后断开，确认相册、媒体库和旧网页链接均不能继续使用。

### 家庭影视中心

从 [SmbLibrary.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt)、[Catalog.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/Catalog.kt)、[LibraryShelves.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryShelves.kt)、[LibraryStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt)、[TvBitmap.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/TvBitmap.kt) 进入。目录浏览沿用只读和有界读取，海报、分组及搜索都要能处理不完整列表。

- [ ] **N19 影视海报墙** · `待真机` · P2\
  在家庭媒体库的影片列表和[四列海报墙](README.md#24-影视海报墙)间切换，记住视图偏好。目录顺序与连播不变，海报墙用菜单键排队。仅按需读取当前登录和目录已列出的封面，缺图、坏图、离线和低内存时显示占位。片名不外发。
  - 2026-12-31 · Codex · `feature/2.4-home-cinema` · 已推送 `0ad33a2`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 实测 Mac 共享的同名、单片通用封面、多片与大目录。核对快速滚动不串图、切换账号和目录不复用旧图、搜索与播放返回焦点、遥控器菜单键、断线占位和刷新恢复。记录低内存时的响应和峰值。
- [ ] **N20 电视剧自动分组** · `待真机` · P2\
  同一完整目录内按剧名和季集号[自动分组](README.md#24-电视剧自动分组)。原文件、搜索和手动队列保持独立。不明文件仍可单独打开。自动下一集只走同剧唯一版本的正片，特别篇和同集多版本需手动选择。
  - 2026-12-31 · Codex · `feature/2.4-home-cinema` · 已推送 `a4b0fe8`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 和 Mac 上用两季、重名翻拍、特别篇、双清晰度样本测试。核对第 2/10 集、跨季首集、队列优先、电视和手机下一集、遥控器焦点。补测不完整目录和刷新后增删剧集。
- [ ] **N21 新增影片专区** · `待真机` · P2\
  [新增影片](README.md#24-新增影片)只显示当前账号在本目录近 30 天首次发现的最多 100 个文件版本，单列文件修改时间。第一次完整读取建立基线，目录不完整时不更新。进入、刷新和选片时复查共享。
  - 2026-12-31 · Codex · `feature/2.4-home-cinema` · 已推送 `c9e9607`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 和 Mac 上先建基线，再添加修改日期很早的影片，重启电视并复查。验证删除、改名、替换、重复刷新、时区、超限目录、切换账号、网络断开和撤权后的显示与播放。
- [ ] **N22 影片详情页** · `待真机` · P2\
  [影片详情](README.md#24-影片详情)可从列表、海报墙、搜索结果或队列打开。短按确认仍播放，长按松开或按信息键查看。只对所选影片读取轨道，显示大小、时长、分辨率、编码、音轨和内外字幕。载入或缺失时仍能试播或返回原位置。
  - 2027-01-01 · Codex · `feature/2.4-home-cinema` · 已推送 `f4b7c0a`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 上用 Mac 共享的 MP4、MOV、MKV 和 WebM 核对轨道、长按与短按、分页和返回焦点。检查快速滚动无视频读取，测试大索引、断网、换片、撤权、退后台和读取中播放。
- [ ] **N23 排序与筛选** · `待真机` · P2\
  [排序与筛选](README.md#24-排序与筛选)按名称、修改时间、大小双向排序，可筛选已看或有续播进度的未完成影片。列表、海报墙、选集和搜索共用本目录的视图。清除筛选保留排序并尝试恢复原焦点。自动下一集优先遵循手动队列，队列外沿用原文件名和自然季集顺序，可能播放筛选范围之外的影片。
  - 2027-01-01 · Codex · `feature/2.4-home-cinema` · 已推送 `522855a`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 与 Mac 上核对大目录切换速度、修改时间、大小、同名版本和播放后进度变化。试无匹配、清除筛选、海报与选集返回、手动队列和筛选外下一集。
- [ ] **N24 多用户观看档案** · `待真机` · P3\
  [多用户观看档案](README.md#24-多用户观看档案)在电视本地分别保存进度、已看、片单、书签、偏好、新增影片、收藏与登录。默认档案沿用旧记录。进入档案管理会断开共享，取消也需重新连接。档案没有密码保护，任何能操作电视的人都可切换。
  - 2027-01-01 · Codex · `feature/2.4-home-cinema` · 已推送 `02cc1e4`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 上覆盖升级，检查原收藏、登录和续播。用同一 Mac 账户在两个档案里分别保存片单和书签，切换、取消、重启后核对焦点、队列和登录。切出后删除非默认档案，再用同名重建，检查旧记录不会重现。

### 字幕与存储

从 [Subtitles.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/Subtitles.kt)、[Catalog.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/Catalog.kt)、[SmbLibrary.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt)、[MovieSource.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieSource.kt) 和 [LibraryMovie.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt) 进入。外挂字幕由 [SubtitleText.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/SubtitleText.kt) 解析并独立显示，影片数据流仍由 MovieSource 负责。切换或关闭的顺序见 [SubtitleSelection.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/SubtitleSelection.kt)。

- [ ] **N25 外挂 ASS、SSA、WebVTT** · `待真机` · P2\
  [外挂字幕](README.md#25-外挂字幕)支持 SRT、ASS、SSA 和 WebVTT（`.vtt`），按完整片名和语言匹配。仅显示对白文本，沿用电视字号、背景和校时，不渲染脚本样式和绘图。重叠时较晚开始的字幕优先，结束后恢复仍有效的前一句。坏字幕不阻断视频，可换轨或关闭。
  - 2027-01-01 · Codex · `feature/2.5-subtitles-storage` · 已推送 `759bc92`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 和 Mac 上将测试片与四份字幕放入同一共享目录，核对详情文件名、语言偏好、第 6 秒和第 8 秒的切换、跳转后字幕、校时和换集归零。另用含内嵌字幕的影片验证损坏外挂、快速换轨、关闭与断网。
- [ ] **N26 双语字幕** · `待真机` · P2\
  [双语字幕](README.md#25-双语字幕)支持两份同格式或混合格式的外挂文件，独立切换、关闭、校时，同文只显示一次。副轨默认关闭，连播按语言标签和格式重新匹配，退出播放后清空。选内嵌时副轨暂停显示。手机切轨和校时仍只操作主轨。
  - 2027-01-01 · Codex · `feature/2.5-subtitles-storage` · 已推送 `6051fbf` 和测试修正 `e67f05a`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 与 Mac 上用中文 ASS 和英文 WebVTT 样例核对第 6、8 秒与单轨校时。再试两份 SRT、单轨缺失或损坏、长句大字号、内嵌切换、暂停后倍速恢复、跳转、切集、关闭后重进和控制条避让。
- [ ] **N27 字幕样式自定义** · `待真机` · P2\
  [字幕样式](README.md#25-字幕样式)支持预览字号、文字颜色、黑色描边、背景不透明度和垂直位置。确认后按观看档案保存，返回放弃修改。保留旧版字号、背景快捷键。内嵌文字按片源定位，图像字幕不改样式。
  - 2027-01-01 · Codex · `feature/2.5-subtitles-storage` · 已推送 `e8b17d6` 和测试修正 `67dbbfb`。见[代码与用例](#代码入口)、[回归命令](#执行顺序)和[交接日志](#交接日志)。
  - 在 Redmi 上用双语样例核对大字号、长句、三档高度和控制条避让，分别验证未定位与带定位的内嵌文字及图像字幕。测试返回与取消、恢复默认、确认保存、重启、切换档案和删除档案。
- [ ] **N28 WebDAV 与 NFS 媒体源** · `已预研` · P3\
  2027-01-02 · Codex · `feature/2.5-subtitles-storage` · `01c03c9`。两条本机只读路径均通过目录、权限、随机读、断线恢复和文件替换验证。见[分协议结果](docs/media-source-study.md)。
  - 优先用真实 HTTPS WebDAV 验证 Android 播放。NFSv3 暂缓接入，先核对客户端依赖、端口发现和服务器导出策略。保留 SMB 原行为，未来按来源和档案隔离数据。
- [ ] **N29 U 盘与移动硬盘播放** · `待真机` · P2\
  [本地目录入口](README.md#25-u-盘与移动硬盘播放)按系统选择范围读取子目录，支持外挂字幕、定位、进度与书签。通过文档 ID 和元数据隔离同名卷，失联后重新选择目录。
  - 2027-01-02 · Codex · `feature/2.5-subtitles-storage` · 已推送 `22274cf`。见[代码与用例](#代码入口)和[交接日志](#交接日志)。
  - 用 Redmi 验证缺少系统目录选择器、取消与拒绝、授权目录边界、播放与暂停时拔盘、重挂、两个同名卷与大文件定位。另核对无网络、内嵌字幕、双轨字幕、遥控器焦点及切换档案。
- [ ] **N30 进度备份与恢复** · `待真机` · P3\
  按[操作步骤](README.md#25-进度备份与恢复)导出当前档案的文件标识、记录时间、续播位置和看完状态。仅在确认后写入目标档案。无凭据、媒体链接、配对信息与日志。
  - 2027-01-02 · Codex · `feature/2.5-subtitles-storage` · 已推送 `fe34a44`。见[代码与用例](#代码入口)和[交接日志](#交接日志)。
  - Redmi 上验证系统文件选择器、拒绝授权、取消、损坏文件、重复导入、冲突覆盖和容量限制。重新登录共享或授权外接目录，核对原文件、同名文件和另一档案。

### 网络视频与手机遥控

入口为 [NetworkSession.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/NetworkSession.kt)、[VideoSource.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/VideoSource.kt)、[NetworkVideo.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/NetworkVideo.kt)、[ClipServer.kt](app/src/main/kotlin/io/github/jqssun/airplay/clip/ClipServer.kt)。可复用 [Recovery.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/Recovery.kt) 的故障分类和 [MovieRemote.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieRemote.kt) 的命令隔离思路。先区分 AirPlay 直投、手机提交直链、短片上传和 DLNA 四条路径。

- [ ] **N31 HLS 点播直链** · `待预研` · P2\
  项目有 Media3 HLS 依赖，当前直链入口仅接 MP4。先用自有测试清单验证主清单、变体、媒体分片及字幕等每个请求的来源限制。验收包括拖动、切码率、过期和拒绝不合规子资源。保留 MP4 的原限制。
- [ ] **N32 直播直链** · `待预研` · P3\
  先验证 N31 的资源访问规则。再用自有直播源验证直播标识、追到最新位置、窗口过期与断线恢复。不把直播当成普通点播保存进度，停止后终止清单刷新。
- [ ] **N33 网络视频自动恢复** · `待扩展` · P1\
  AirPlay 与 SMB 已有恢复策略，新增的直链播放器报错后仍会结束本次请求。增加有上限的瞬时故障重试。验证从原位置继续、过期或无权限时停止重试，切换来源或退出后旧回调不可重新播放。
- [ ] **N34 单部短片手机遥控** · `待开发` · P2\
  完整传输后由用户选择是否继续遥控这一部，支持暂停、继续、前后跳和重播。关闭手机网页不打断本地播放，换片、退出和撤销后旧命令失效。保持单文件限制。
- [ ] **N35 直链视频手机遥控** · `待开发` · P2\
  在电视确认播放后单独授权控制当前视频。验证暂停、定位、状态同步、手机断开与重连。一次提交链接的权限不能直接控制其他会话，状态中不返回完整视频地址。
- [ ] **N36 手机调节播放器音量** · `待扩展` · P2\
  DLNA 已有播放器音量与静音。为获授权的网页遥控增加相同能力，限制在对应播放器。验收覆盖上下限、静音恢复、电视端变更同步和旧会话请求。不得修改其他应用或系统总音量。

### DLNA 兼容与共存

从 [RendererDescription.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/RendererDescription.kt)、[RendererDiscovery.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/RendererDiscovery.kt)、[RendererServer.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/RendererServer.kt)、[RendererEvents.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/RendererEvents.kt) 与 [NetworkVideo.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/NetworkVideo.kt) 进入。先取得 V08 的实际对照结果。

- [ ] **N37 DLNA 更多媒体格式** · `待预研` · P2\
  按控制端、容器、编码、电视、来源和定位能力建立样片矩阵。设备声明、接收校验与播放器能力一致后再开放相应格式。记录不可播放原因，不能把协议发现成功算成播放成功。
- [ ] **N38 DLNA 与 AirPlay 同时待命** · `待预研` · P3\
  当前打开 DLNA 会暂停空闲 AirPlay。先验证双广播、两个请求竞争、来源确认、网络变化、退出和恢复。允许发现两个入口时也只授权一个播放会话，保护本地免打扰、手动暂停及已在播内容。保留单独开启模式。

## 代码入口

业务代码根目录为 [app/src/main/kotlin/io/github/jqssun/airplay](app/src/main/kotlin/io/github/jqssun/airplay)，手机页面在 [assets](app/src/main/assets)，Android 测试在 [单元测试目录](app/src/test/kotlin/io/github/jqssun/airplay)，独立脚本在 [tests](tests)。下面按改动位置选择回归，涉及前后端契约时两侧一起测。

| 改动位置 | 最先阅读 | 优先回归 |
| --- | --- | --- |
| 首页、导航、焦点、权限 | [MainScreen.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/MainScreen.kt)、[Harbor.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/Harbor.kt)、[TvFocus.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/TvFocus.kt)、[Permissions.kt](app/src/main/kotlin/io/github/jqssun/airplay/Permissions.kt) | [TvSmokeTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/TvSmokeTest.kt)、[HomeTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/HomeTvTest.kt)，用方向键走完，检查返回焦点 |
| 接收服务、免打扰、后台 | [MainActivity.kt](app/src/main/kotlin/io/github/jqssun/airplay/MainActivity.kt)、[MainViewModel.kt](app/src/main/kotlin/io/github/jqssun/airplay/viewmodel/MainViewModel.kt)、[AirPlayService.kt](app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt)、[CastControl.kt](app/src/main/kotlin/io/github/jqssun/airplay/service/CastControl.kt) | [DeviceManagementTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/DeviceManagementTest.kt)、[ReceiverObserverTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/ReceiverObserverTest.kt)、[LocalExperienceTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/LocalExperienceTest.kt) |
| 镜像、音乐、AirPlay 直投 | [VideoPipeline.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/VideoPipeline.kt)、[VideoRenderer.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/VideoRenderer.kt)、[FirstFrames.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/FirstFrames.kt)、[MusicSleepTimer.kt](app/src/main/kotlin/io/github/jqssun/airplay/audio/MusicSleepTimer.kt)、[AirPlayVideoPlayer.kt](app/src/main/kotlin/io/github/jqssun/airplay/renderer/AirPlayVideoPlayer.kt) | [MirrorStabilityTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MirrorStabilityTest.kt)、[MusicSleepTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MusicSleepTest.kt)、[StabilityTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/StabilityTest.kt)、[mirror.sh](tests/mirror.sh) |
| N11 镜像音画校准预研 | [离线测量工具](tools/mirror_sync.py)、[实验步骤](docs/mirror-sync-study.md) | [测试代码](tests/test_mirror_sync.py)，覆盖已知偏移和异常测量。需要真实镜像录像验证 |
| N12 镜像实时画质保护预研 | [调度时钟](app/src/main/kotlin/io/github/jqssun/airplay/renderer/MirrorTiming.kt)、[镜像健康评估](app/src/main/kotlin/io/github/jqssun/airplay/renderer/Recovery.kt)、[下次画质](app/src/main/kotlin/io/github/jqssun/airplay/renderer/MirrorQuality.kt) | [同片对照](tests/mirror-pacing.sh)、[时序测试](app/src/test/kotlin/io/github/jqssun/airplay/MirrorStabilityTest.kt)、[空闲公告检查](tests/receiver.py)、[模拟应答](tests/test_receiver.py) |
| N13 投屏性能趋势图 | [采样窗口](app/src/main/kotlin/io/github/jqssun/airplay/service/PerformanceTrend.kt)、[实时入口](app/src/main/kotlin/io/github/jqssun/airplay/ui/CastActions.kt)、[历史入口](app/src/main/kotlin/io/github/jqssun/airplay/ui/ReportScreen.kt)、[趋势图](app/src/main/kotlin/io/github/jqssun/airplay/ui/PerformanceTrend.kt) | [采样与清理](app/src/test/kotlin/io/github/jqssun/airplay/PerformanceTrendTest.kt)、[电视交互](app/src/test/kotlin/io/github/jqssun/airplay/PerformanceTrendTvTest.kt) |
| N14 网络质量持续监测 | [切网与失联](app/src/main/kotlin/io/github/jqssun/airplay/discovery/LinkRecovery.kt)、[网络与缓冲统计](app/src/main/kotlin/io/github/jqssun/airplay/service/NetworkQuality.kt)、[会话与报告](app/src/main/kotlin/io/github/jqssun/airplay/service/CastDiagnostics.kt)、[播放回调](app/src/main/kotlin/io/github/jqssun/airplay/renderer/AirPlayVideoPlayer.kt) | [计时与摘要](app/src/test/kotlin/io/github/jqssun/airplay/NetworkQualityTest.kt)、[网络切换](app/src/test/kotlin/io/github/jqssun/airplay/DeviceManagementTest.kt)、[电视报告](app/src/test/kotlin/io/github/jqssun/airplay/PerformanceTrendTvTest.kt) |
| N15 投屏结束自动返回桌面 | [倒计时](app/src/main/kotlin/io/github/jqssun/airplay/ui/HomeReturn.kt)、[设置与首页](app/src/main/kotlin/io/github/jqssun/airplay/ui/Harbor.kt)、[桌面与后台](app/src/main/kotlin/io/github/jqssun/airplay/MainActivity.kt)、[接收状态](app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt) | [断开与取消](app/src/test/kotlin/io/github/jqssun/airplay/ReturnToHomeTvTest.kt)、[设置与工具](app/src/test/kotlin/io/github/jqssun/airplay/HomeTvTest.kt)、[临时接收](app/src/test/kotlin/io/github/jqssun/airplay/LocalExperienceTest.kt) |
| N16 常亮与静态保护 | [窗口与计时](app/src/main/kotlin/io/github/jqssun/airplay/ui/ScreenProtection.kt)、[前后台和按键](app/src/main/kotlin/io/github/jqssun/airplay/MainActivity.kt)、[电视设置](app/src/main/kotlin/io/github/jqssun/airplay/ui/Harbor.kt)、[投屏](app/src/main/kotlin/io/github/jqssun/airplay/ui/MainScreen.kt)、[相册](app/src/main/kotlin/io/github/jqssun/airplay/ui/PhotoScreen.kt) | [计时与播放器](app/src/test/kotlin/io/github/jqssun/airplay/ScreenProtectionTest.kt)、[镜像与音乐](app/src/test/kotlin/io/github/jqssun/airplay/ScreenProtectionTvTest.kt)、[设置与迁移](app/src/test/kotlin/io/github/jqssun/airplay/HomeTvTest.kt) |
| N17 镜像预设 | [档位与预设](app/src/main/kotlin/io/github/jqssun/airplay/renderer/MirrorPreset.kt)、[选择与恢复](app/src/main/kotlin/io/github/jqssun/airplay/viewmodel/MainViewModel.kt)、[电视入口](app/src/main/kotlin/io/github/jqssun/airplay/ui/Harbor.kt)、[接收协商](app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt)、[音频缓冲](app/src/main/kotlin/io/github/jqssun/airplay/service/AudioPrefs.kt) | [参数与兼容试用](app/src/test/kotlin/io/github/jqssun/airplay/MirrorPresetTest.kt)、[遥控和重建](app/src/test/kotlin/io/github/jqssun/airplay/MirrorPresetTvTest.kt)、[自动调档](app/src/test/kotlin/io/github/jqssun/airplay/MirrorStabilityTest.kt) |
| N18 临时后台接收 | [首次离开](app/src/main/kotlin/io/github/jqssun/airplay/MainActivity.kt)、[时长与到期](app/src/main/kotlin/io/github/jqssun/airplay/service/AirPlayService.kt)、[接收状态](app/src/main/kotlin/io/github/jqssun/airplay/viewmodel/MainViewModel.kt)、[电视选项](app/src/main/kotlin/io/github/jqssun/airplay/ui/Harbor.kt) | [计时与连接](app/src/test/kotlin/io/github/jqssun/airplay/BackgroundWindowTest.kt)、[遥控与工具退出](app/src/test/kotlin/io/github/jqssun/airplay/BackgroundWindowTvTest.kt)、[返回桌面](app/src/test/kotlin/io/github/jqssun/airplay/ReturnToHomeTvTest.kt)、[网页授权](app/src/test/kotlin/io/github/jqssun/airplay/HomeTvTest.kt) |
| N19 影视海报墙 | [文件匹配](app/src/main/kotlin/io/github/jqssun/airplay/library/PosterFile.kt)、[目录](app/src/main/kotlin/io/github/jqssun/airplay/library/Catalog.kt)、[只读加载](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt)、[解码和缓存](app/src/main/kotlin/io/github/jqssun/airplay/ui/PosterImages.kt)、[四列海报](app/src/main/kotlin/io/github/jqssun/airplay/ui/PosterGrid.kt)、[视图切换](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt) | [匹配](app/src/test/kotlin/io/github/jqssun/airplay/PosterFileTest.kt)、[图片加载](app/src/test/kotlin/io/github/jqssun/airplay/PosterImagesTest.kt)、[遥控和焦点](app/src/test/kotlin/io/github/jqssun/airplay/PosterGridTvTest.kt)、[SMB 回环](app/src/test/kotlin/io/github/jqssun/airplay/LibraryLoopbackTest.kt) |
| N20 电视剧自动分组 | [文件名](app/src/main/kotlin/io/github/jqssun/airplay/library/EpisodeName.kt)、[分组与下一集](app/src/main/kotlin/io/github/jqssun/airplay/library/SeriesIndex.kt)、[原目录和队列](app/src/main/kotlin/io/github/jqssun/airplay/library/Catalog.kt)、[电视选集](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[海报墙](app/src/main/kotlin/io/github/jqssun/airplay/ui/PosterGrid.kt) | [命名](app/src/test/kotlin/io/github/jqssun/airplay/EpisodeNameTest.kt)、[分组](app/src/test/kotlin/io/github/jqssun/airplay/SeriesIndexTest.kt)、[连播和推荐](app/src/test/kotlin/io/github/jqssun/airplay/SeriesPlaybackTest.kt)、[遥控与焦点](app/src/test/kotlin/io/github/jqssun/airplay/SeriesTvTest.kt) |
| N21 新增影片专区 | [本地记录](app/src/main/kotlin/io/github/jqssun/airplay/library/NewMovieStore.kt)、[目录复查](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[登录有效性](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt)、[专区](app/src/main/kotlin/io/github/jqssun/airplay/ui/NewMoviePanel.kt) | [基线与去重](app/src/test/kotlin/io/github/jqssun/airplay/NewMovieStoreTest.kt)、[时间与遥控](app/src/test/kotlin/io/github/jqssun/airplay/NewMoviePanelTest.kt)、[登录与选片](app/src/test/kotlin/io/github/jqssun/airplay/NewMovieFlowTvTest.kt)、[本机共享](app/src/test/kotlin/io/github/jqssun/airplay/NewMovieLoopbackTest.kt) |
| N22 影片详情页 | [选片](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[按键与取消](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieDetails.kt)、[共享校验](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt)、[媒体轨道](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieProbe.kt)、[详情页](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieDetailsPanel.kt) | [读取上限与轨道](app/src/test/kotlin/io/github/jqssun/airplay/MovieProbeTest.kt)、[页面](app/src/test/kotlin/io/github/jqssun/airplay/MovieDetailsPanelTest.kt)、[遥控与焦点](app/src/test/kotlin/io/github/jqssun/airplay/MovieDetailsTvTest.kt)、[本机共享](app/src/test/kotlin/io/github/jqssun/airplay/MovieDetailsLoopbackTest.kt) |
| N23 排序与筛选 | [目录视图](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieDirectory.kt)、[筛选和焦点](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieDirectoryView.kt)、[面板](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieOrderPanel.kt)、[选片](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt) | [排序与下一集](app/src/test/kotlin/io/github/jqssun/airplay/MovieDirectoryTest.kt)、[遥控面板](app/src/test/kotlin/io/github/jqssun/airplay/MovieOrderPanelTest.kt)、[列表、海报与队列](app/src/test/kotlin/io/github/jqssun/airplay/MovieOrderTvTest.kt) |
| N24 多用户观看档案 | [档案](app/src/main/kotlin/io/github/jqssun/airplay/library/WatchProfiles.kt)、[数据与清理](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt)、[登录](app/src/main/kotlin/io/github/jqssun/airplay/library/LoginVault.kt)、[会话](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[档案切换](app/src/main/kotlin/io/github/jqssun/airplay/ui/WatchProfileHost.kt)、[面板](app/src/main/kotlin/io/github/jqssun/airplay/ui/WatchProfilePanel.kt) | [档案管理](app/src/test/kotlin/io/github/jqssun/airplay/WatchProfilesTest.kt)、[兼容与隔离](app/src/test/kotlin/io/github/jqssun/airplay/WatchProfileDataTest.kt)、[遥控面板](app/src/test/kotlin/io/github/jqssun/airplay/WatchProfilePanelTest.kt)、[登录与切换](app/src/test/kotlin/io/github/jqssun/airplay/WatchProfileFlowTvTest.kt) |
| N25 外挂字幕 | [片名匹配](app/src/main/kotlin/io/github/jqssun/airplay/library/Catalog.kt)、[语言与标签](app/src/main/kotlin/io/github/jqssun/airplay/library/Viewing.kt)、[授权读取](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt)、[文本解析](app/src/main/kotlin/io/github/jqssun/airplay/library/SubtitleText.kt)、[时间轴](app/src/main/kotlin/io/github/jqssun/airplay/library/Subtitles.kt)、[选轨](app/src/main/kotlin/io/github/jqssun/airplay/ui/SubtitleSelection.kt)、[播放](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt) | [目录和样例](app/src/test/kotlin/io/github/jqssun/airplay/MultiFormatCatalogTest.kt)、[编码与时间轴](app/src/test/kotlin/io/github/jqssun/airplay/SubtitleFormatsTest.kt)、[切换与关闭](app/src/test/kotlin/io/github/jqssun/airplay/SubtitleSelectionTest.kt)、[SMB 回环](app/src/test/kotlin/io/github/jqssun/airplay/LibraryLoopbackTest.kt)、[临时共享](tests/with-smb.py) |
| N26 双语字幕 | [双轨读取和校时](app/src/main/kotlin/io/github/jqssun/airplay/ui/DualSubtitles.kt)、[选择](app/src/main/kotlin/io/github/jqssun/airplay/ui/SubtitleSelection.kt)、[会话](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieSleepTimer.kt)、[副轨控件](app/src/main/kotlin/io/github/jqssun/airplay/ui/SecondarySubtitleOption.kt)、[布局](app/src/main/kotlin/io/github/jqssun/airplay/ui/SubtitleOverlay.kt)、[播放器](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt) | [选轨与切集](app/src/test/kotlin/io/github/jqssun/airplay/DualSubtitleTest.kt)、[异步切换](app/src/test/kotlin/io/github/jqssun/airplay/DualSubtitleReadTvTest.kt)、[电视遥控](app/src/test/kotlin/io/github/jqssun/airplay/SecondarySubtitleTvTest.kt)、[双轨布局](app/src/test/kotlin/io/github/jqssun/airplay/SubtitleOverlayTvTest.kt)、[共享与样例](app/src/test/kotlin/io/github/jqssun/airplay/DualSubtitleLoopbackTest.kt) |
| N27 字幕样式 | [选项](app/src/main/kotlin/io/github/jqssun/airplay/library/SubtitleStyle.kt)、[档案偏好](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt)、[预览与遥控操作](app/src/main/kotlin/io/github/jqssun/airplay/ui/SubtitleStyleOption.kt)、[样式转换](app/src/main/kotlin/io/github/jqssun/airplay/ui/SubtitleRendering.kt)、[外挂布局](app/src/main/kotlin/io/github/jqssun/airplay/ui/SubtitleOverlay.kt)、[内嵌字幕](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt) | [偏好和旧版兼容](app/src/test/kotlin/io/github/jqssun/airplay/SubtitleStyleStoreTest.kt)、[颜色与位置](app/src/test/kotlin/io/github/jqssun/airplay/SubtitleRenderingTest.kt)、[保存与取消](app/src/test/kotlin/io/github/jqssun/airplay/SubtitleStyleOptionTvTest.kt)、[小屏与预览](app/src/test/kotlin/io/github/jqssun/airplay/SubtitleOverlayTvTest.kt) |
| N28 媒体源预研 | [Java 客户端](tests/media-sources/MediaProbe.java)、[回环服务](tests/media-sources/fixture.py) | [运行脚本](tests/media-sources/run.sh)、[结果与限制](docs/media-source-study.md) |
| N29 U 盘与移动硬盘 | [选择与浏览](app/src/main/kotlin/io/github/jqssun/airplay/ui/StorageScreen.kt)、[目录与读取](app/src/main/kotlin/io/github/jqssun/airplay/library/StorageDirectory.kt)、[播放](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt) | [模拟卷与授权](app/src/test/kotlin/io/github/jqssun/airplay/StorageDirectoryTest.kt)、[电视交互](app/src/test/kotlin/io/github/jqssun/airplay/StorageScreenTvTest.kt)、[Media3 定位](app/src/test/kotlin/io/github/jqssun/airplay/LibraryTest.kt) |
| N30 进度备份与恢复 | [界面](app/src/main/kotlin/io/github/jqssun/airplay/ui/ProgressBackupScreen.kt)、[格式与预览](app/src/main/kotlin/io/github/jqssun/airplay/library/ProgressBackup.kt)、[档案读写](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt) | [格式校验](app/src/test/kotlin/io/github/jqssun/airplay/ProgressBackupTest.kt)、[电视交互和隔离](app/src/test/kotlin/io/github/jqssun/airplay/ProgressBackupTvTest.kt) |
| 报告和网络诊断 | [CastDiagnostics.kt](app/src/main/kotlin/io/github/jqssun/airplay/service/CastDiagnostics.kt)、[LocalChecks.kt](app/src/main/kotlin/io/github/jqssun/airplay/service/LocalChecks.kt)、[LinkProbe.kt](app/src/main/kotlin/io/github/jqssun/airplay/discovery/LinkProbe.kt)、[OneTimeReport.kt](app/src/main/kotlin/io/github/jqssun/airplay/discovery/OneTimeReport.kt)、[diagnostics.html](app/src/main/assets/diagnostics.html)、[report.html](app/src/main/assets/report.html) | [CastDiagnosticsTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/CastDiagnosticsTest.kt)、[diagnostics.sh](tests/diagnostics.sh)、[tools.sh](tests/tools.sh) |
| 记住 Mac 登录 | [LoginOptions.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LoginOptions.kt)、[LibraryScreen.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[LoginVault.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/LoginVault.kt)、[LibraryStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt)、[SmbLibrary.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt) | [LoginVaultTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/LoginVaultTest.kt)、[SavedLoginStoreTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/SavedLoginStoreTest.kt)、[SavedLoginSmbTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/SavedLoginSmbTest.kt)、[SavedLoginTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/SavedLoginTvTest.kt) |
| 跨目录继续观看 | [LibraryShelves.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryShelves.kt)、[LibraryScreen.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[FavoriteHistory.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/FavoriteHistory.kt)、[LibraryStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt) | [FavoriteHistoryTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/FavoriteHistoryTest.kt)、[FavoriteHistoryLoopbackTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/FavoriteHistoryLoopbackTest.kt)、[FavoriteHistoryTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/FavoriteHistoryTvTest.kt)、[TvSmokeTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/TvSmokeTest.kt) |
| Mac 地址更新 | [FavoriteAddressPicker.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/FavoriteAddressPicker.kt)、[FindMac.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/FindMac.kt)、[ShareDiscovery.kt](app/src/main/kotlin/io/github/jqssun/airplay/discovery/ShareDiscovery.kt)、[LibraryScreen.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[LibraryStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt) | [FavoriteAddressPickerTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/FavoriteAddressPickerTvTest.kt)、[FavoriteAddressFlowTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/FavoriteAddressFlowTvTest.kt)、[FavoriteAddressStoreTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/FavoriteAddressStoreTest.kt)、[LocalExperienceTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/LocalExperienceTest.kt) |
| Mac 网络唤醒试用 | [LibraryShelves.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryShelves.kt)、[MacWakeOption.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/MacWakeOption.kt)、[MacWake.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MacWake.kt) | [MacWakeTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MacWakeTest.kt)、[MacWakeTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MacWakeTvTest.kt)、[Mac 本机检查](tools/check-mac-wake.sh)、[对照试验](docs/mac-wake-verification.md) |
| 共享、进度、字幕 | [LibraryStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/LibraryStore.kt)、[SmbLibrary.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/SmbLibrary.kt)、[MovieRecovery.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieRecovery.kt)、[Subtitles.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/Subtitles.kt) | [LibraryTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/LibraryTest.kt)、[LibraryLoopbackTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/LibraryLoopbackTest.kt)、[MovieRecoveryTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MovieRecoveryTest.kt)、[with-smb.py](tests/with-smb.py) |
| 电视端影片搜索 | [LibraryScreen.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryScreen.kt)、[MovieSearchPanel.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieSearchPanel.kt)、[MovieSearch.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieSearch.kt) | [MovieSearchTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MovieSearchTest.kt)、[MovieSearchTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MovieSearchTvTest.kt)，核对原目录顺序、焦点与队列 |
| 永久播放列表 | [PlaylistPanel.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/PlaylistPanel.kt)、[PlaylistStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/PlaylistStore.kt)、[Catalog.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/Catalog.kt) | [PlaylistStoreTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/PlaylistStoreTest.kt)、[MoviePlaylistTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MoviePlaylistTvTest.kt)，核对账号和目录隔离、版本变更、缺失项与队列顺序 |
| 影片书签 | [MovieBookmarks.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieBookmarks.kt)、[BookmarkStore.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/BookmarkStore.kt)、[Viewing.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/Viewing.kt) | [BookmarkStoreTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/BookmarkStoreTest.kt)、[BookmarkPlaybackTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/BookmarkPlaybackTest.kt)、[MovieBookmarkTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MovieBookmarkTvTest.kt)，核对续播隔离、跳转边界和焦点 |
| 精确时间跳转 | [MovieTimeOption.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieTimeOption.kt)、[MovieTime.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieTime.kt)、[MovieControls.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieControls.kt) | [MovieTimeTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MovieTimeTest.kt)、[MovieTimeTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MovieTimeTvTest.kt)、[BookmarkPlaybackTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/BookmarkPlaybackTest.kt)，核对时间边界、确认、取消和跳转前的实时校验 |
| 影片与手机遥控 | [LibraryMovie.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/LibraryMovie.kt)、[MovieControls.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/MovieControls.kt)、[MovieRemote.kt](app/src/main/kotlin/io/github/jqssun/airplay/library/MovieRemote.kt)、[remote.html](app/src/main/assets/remote.html) | [MovieFeaturesTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/MovieFeaturesTest.kt)、[HomeFeaturesTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/HomeFeaturesTest.kt)、[remote.sh](tests/remote.sh) |
| 相册与单部短片 | [PhotoAlbum.kt](app/src/main/kotlin/io/github/jqssun/airplay/photo/PhotoAlbum.kt)、[PhotoServer.kt](app/src/main/kotlin/io/github/jqssun/airplay/photo/PhotoServer.kt)、[ClipServer.kt](app/src/main/kotlin/io/github/jqssun/airplay/clip/ClipServer.kt)、[ClipPlayback.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/ClipPlayback.kt)、[album.html](app/src/main/assets/album.html)、[clip.html](app/src/main/assets/clip.html) | [PhotoAlbumTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/PhotoAlbumTest.kt)、[ClipServerTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/ClipServerTest.kt)、[album.sh](tests/album.sh)、[clip.sh](tests/clip.sh) |
| 工具授权、视频直链 | [QuickGate.kt](app/src/main/kotlin/io/github/jqssun/airplay/discovery/QuickGate.kt)、[ShareReport.kt](app/src/main/kotlin/io/github/jqssun/airplay/ui/ShareReport.kt)、[LinkReceiver.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/LinkReceiver.kt)、[VideoSource.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/VideoSource.kt)、[quick.html](app/src/main/assets/quick.html)、[link.html](app/src/main/assets/link.html) | [HomeTvTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/HomeTvTest.kt)、[LocalExperienceTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/LocalExperienceTest.kt)、[tools.sh](tests/tools.sh) |
| DLNA | [RendererDiscovery.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/RendererDiscovery.kt)、[RendererServer.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/RendererServer.kt)、[RendererEvents.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/RendererEvents.kt)、[NetworkSession.kt](app/src/main/kotlin/io/github/jqssun/airplay/network/NetworkSession.kt) | [RendererTest.kt](app/src/test/kotlin/io/github/jqssun/airplay/RendererTest.kt)、[renderer.sh](tests/renderer.sh)、V08 |

### 改动时易遗漏的约束

1. **凭据和身份**　当前共享只读，发现范围为公布 `_smb._tcp.` 的私网 IPv4 主机及 445 端口。选择候选会清空原凭据。观看档案按本地 ID 分开存储，默认档案沿用原文件与凭据绑定。档案改名不影响数据。`Entry.identity` 依赖主机、目录、账号、文件名、大小和修改时间。片单仅保存自定名称和有序的影片标识，用主机 IP、目录、账号的散列隔离。未对文件内容取摘要，同名、同大小且修改时间相同的替换文件无法区分。改身份或目录规则时需考虑进度、跳片头片尾设置、片单和书签的旧数据匹配、失效与清除。
2. **目录与容量**　最多 6 个观看档案，每个档案最多 8 个收藏，进度和已看各 100 条，临时队列 100 项。每个账号在同一主机和目录下最多 30 个片单，每单 100 项，名称最多 32 个字符。每部影片最多 50 个书签，名称最多 32 个字符。单目录检查 2,000 项，结果不完整时不推断自然下一集。新增影片索引最多保留 32 组主机、目录与账号组合，每组最多记录 2,000 个当前版本和 2,000 个历史版本。索引损坏或淘汰后重新建立基线。影片详情探测每次最多读取 64 次，每次最多 64 KiB，最多跳转 8 次。四种外挂字幕每份上限 1 MiB、10,000 条，每条最多 3 行，每行最多 240 个字符。照片总量 40 张，单张 2 MiB，另受堆内存预算约束。单部短片 256 MiB、10 分钟。调整上限需连同网页提示、服务校验、内存与压力测试一起评估。
3. **授权与生命周期**　手机网页走可信局域网 HTTP。工具选择、报告、相册主人、访客、影片遥控和视频提交的权限分开。`WhileToolOpen` 和 `LeaveWhenHidden` 在 `ui/ShareReport.kt`。切后台时不能依赖下一帧重绘才撤销授权，恢复时旧任务不得重启。播放器、队列、计时器和异步回调都要校验所属会话。
4. **联网播放**　直链限定公网域名、HTTPS 443、可用公网 IPv4、路径以 `.mp4` 结尾，禁用重定向和代理。DLNA 另允许控制设备从自己的私网 IPv4 地址提供 HTTP 视频。不要放宽到任意内网地址。播放器和诊断只处理必要信息，不记录带查询参数的完整地址。
5. **新入口与电视交互**　现有首页 6 个入口。优先复用「投屏指南」「设置 → 更多工具」「设置 → 连接诊断」和播放菜单。注意窄屏文字、首次焦点、遥控器长按、返回路径、拒绝授权及错误后可恢复操作。

## 构建与回归

### 环境与版本

| 项目 | 2.2 预览 2 |
| --- | --- |
| 应用 | `home.jingyu.cast.preview`，`versionCode = 16`，`versionName = "2.2.0-alpha2"`。稳定版 `home.jingyu.cast` 使用独立数据目录 |
| 工具链 | JDK 17、Android SDK Platform 37.0、Build Tools 36.0.0、Gradle Wrapper 9.8.1。设置 `JAVA_HOME` 和 `ANDROID_HOME` |
| 平台 | 最低 API 24，编译和目标 API 37。`arm64-v8a`、`armeabi-v7a`、`x86_64` |
| 实现 | Kotlin、Compose、Media3 1.11.1、SMBJ、NanoHTTPD、OkHttp、Android NSD、原生 AirPlay 接收库 |
| 配置 | [应用构建](app/build.gradle.kts)、[依赖版本](gradle/libs.versions.toml)、[清单](app/src/main/AndroidManifest.xml)、[原生依赖准备](tools/prepare-native.sh)、[第三方说明](NOTICE.md) |

### 执行顺序

在仓库根目录用 Bash 执行。首次配置需要下载依赖。原生脚本会校验上游归档并提取三种 ABI 的库。Git 不跟踪 `app/src/main/jniLibs/`。

```bash
./tools/prepare-native.sh
./gradlew :app:assembleDebug
```

N04、N05 可先跑定时、跳过片头片尾和遥控器用例。调试包与发行包签名可能不同，避免覆盖保存有用户数据的电视安装。

```bash
./gradlew :app:testDebugUnitTest --tests '*MovieSleepTest' --tests '*EpisodeTimelineTest' --tests '*HomeTvTest'
```

N13、N14 可聚焦采样、网络变化、直投再缓冲、实时与历史报告、扫码和遥控器返回路径。

```bash
./gradlew :app:testDebugUnitTest --tests '*NetworkQualityTest' --tests '*DeviceManagementTest' \
  --tests '*PerformanceTrend*Test' --tests '*CastDiagnosticsTest' --tests '*StabilityTest' \
  --tests '*LocalExperienceTest' --tests '*ReceiverObserverTest' \
  --tests '*TvSmokeTest.remoteCanHideRestoreAndChooseDeviceSwitch' \
  --tests '*TvSmokeTest.browseFiveReportsAndConfirmClearWithRemote' \
  --tests '*HomeTvTest.reportActionsRetainTheSelectedEntryAfterClosingTheCode'
```

N15 可定向回归电视倒数、遥控器、接收生命周期和临时接收。

```bash
./gradlew :app:testDebugUnitTest --tests '*ReturnToHomeTvTest' --tests '*DeviceManagementTest' \
  --tests '*CastDiagnosticsTest' --tests '*LocalExperienceTest' --tests '*ReceiverObserverTest' --tests '*HomeTvTest' \
  --tests '*TvSmokeTest.remoteCanHideRestoreAndChooseDeviceSwitch' \
  --tests '*TvSmokeTest.repeatedSessionCallbacksClearMediaStateWithoutNativeReceiver' \
  --tests '*TvSmokeTest.activityCanOpenAndResumeWithoutNativeReceiver*'
```

N16 可定向回归窗口标记、播放器、电视设置、遮挡与返回桌面。

```bash
./gradlew :app:testDebugUnitTest --tests '*ScreenProtectionTest' --tests '*ScreenProtectionTvTest' \
  --tests '*HomeTvTest' --tests '*ReturnToHomeTvTest' --tests '*ReceiverObserverTest' \
  --tests '*LocalExperienceTest' --tests '*TvSmokeTest'
```

N17 可定向回归预设切换、兼容试用、自动调档、音画校准和遥控操作。

```bash
./gradlew :app:testDebugUnitTest --tests '*MirrorPresetTest' --tests '*MirrorPresetTvTest' \
  --tests '*MirrorStabilityTest' --tests '*ReceiverObserverTest' --tests '*LocalExperienceTest' \
  --tests '*DeviceManagementTest' --tests '*HomeTvTest' --tests '*TvSmokeTest'
```

N18 可定向回归四档时长、电视遥控、接收生命周期、临时授权和返回桌面。`*HomeTvTest` 会匹配首页和返回桌面两个测试类。

```bash
./gradlew :app:testDebugUnitTest \
  --tests '*BackgroundWindowTest' --tests '*BackgroundWindowTvTest' \
  --tests '*ReceiverObserverTest' --tests '*LocalExperienceTest' --tests '*MirrorPresetTest' \
  --tests '*HomeTvTest' --tests '*TvSmokeTest' --tests '*ScreenProtectionTvTest' \
  --tests '*PhotoAlbumTest' --tests '*HomeFeaturesTest'
```

N19–N27 定向回归使用下方的 `impacket` 环境。临时共享只监听本机。先跑观看档案与海报读取，再跑海报网格、共享、遥控、剧集分组、连播、推荐、进度、新增影片、影片详情、排序筛选、书签、登录、单轨、双语字幕与样式、视频读取恢复、睡眠定时和精确跳转。第二次执行会覆盖第一次的报告，两组都要核对 XML 中的跳过数。

```bash
python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest --tests '*WatchProfile*Test' --tests '*PosterImagesTest'
mkdir -p build/profile-poster-results
cp app/build/test-results/testDebugUnitTest/TEST-*.xml build/profile-poster-results/

python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest \
  --tests '*HomeTvTest' --tests '*MovieSleepTest' --tests '*MovieTime*Test' \
  --tests '*Subtitle*Test' --tests '*MultiFormatCatalogTest' --tests '*MovieSourceRecoveryTest' --tests '*MovieRecoveryTest' \
  --tests '*Bookmark*Test' --tests '*LoginVaultTest' \
  --tests '*MacWakeTvTest' --tests '*FavoriteAddressStoreTest' \
  --tests '*MovieOrder*Test' --tests '*MovieDirectory*Test' \
  --tests '*MovieDetail*Test' --tests '*MovieProbe*Test' \
  --tests '*NewMovie*Test' --tests '*Series*Test' --tests '*EpisodeNameTest' --tests '*MovieFeaturesTest' --tests '*HomeFeaturesTest' --tests '*LocalExperienceTest' --tests '*EpisodeTimelineTest' \
  --tests '*PosterFileTest' --tests '*PosterGridTvTest' --tests '*LibraryTest' --tests '*LibraryMediaTest' --tests '*LibraryLoopbackTest' \
  --tests '*MovieSearch*Test' --tests '*MoviePlaylistTvTest' --tests '*PlaylistStoreTest' \
  --tests '*FavoriteHistory*Test' --tests '*SavedLogin*Test' --tests '*FavoriteAddressFlowTvTest' \
  --tests '*TvImageTest' --tests '*TvSmokeTest'
```

N29 和 N30 使用临时 SMB 环境和模拟 Android 文档提供方，运行以下存储、备份与播放回归。

```bash
python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest \
 --tests '*ProgressBackup*Test' --tests '*WatchProfileDataTest' --tests '*Storage*Test' --tests '*LibraryTest' --tests '*LibraryMediaTest' --tests '*LibraryLoopbackTest' \
 --tests '*MovieSourceRecoveryTest' --tests '*MovieRecoveryTest' --tests '*Subtitle*Test' \
 --tests '*FavoriteAddressFlowTvTest' --tests '*FavoriteHistoryTvTest' --tests '*SavedLoginTvTest' \
 --tests '*WatchProfileFlowTvTest' --tests '*NewMovieFlowTvTest' --tests '*TvSmokeTest' --tests '*HomeTvTest' --tests '*MovieSleepTest'
```

完整回归先准备临时只读 SMB 共享和 DLNA 测试依赖。`tests/with-smb.py` 在本机回环随机端口启用样片共享，退出时清理。直接跑普通单元测试可能跳过依赖共享的用例，检查 XML 的 `skipped` 字段。

```bash
python3 -m venv build/test-python
source build/test-python/bin/activate
python3 -m pip install impacket==0.13.1 async-upnp-client==0.49.2
python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest --rerun
./gradlew :app:assembleRelease :app:lintRelease
bash tests/mirror.sh
bash tests/renderer.sh
```

手机网页的集成测试读取当前 Release 编译产物。先确认 Node.js 能加载 `playwright-core`，`CHROME` 和 `WEBKIT` 指向相应浏览器的可执行文件。与上一步使用同一个 Gradle 缓存。按顺序运行，避免并发覆盖测试临时文件。

```bash
node -p "require.resolve('playwright-core')"
for browser in chromium webkit
do
  for suite in album remote diagnostics clip tools
  do
    JINGYU_BROWSER="$browser" bash "tests/$suite.sh" || exit 1
  done
done
```

在已安装 `impacket` 的环境中，以下命令可复测 N04–N09 和相关的媒体库、遥控器、音乐定时用例。共 22 个测试类，含临时 SMB 共享。

```bash
python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest --rerun \
  --tests '*MovieTimeTest' --tests '*MovieTimeTvTest' \
  --tests '*BookmarkStoreTest' --tests '*BookmarkPlaybackTest' --tests '*MovieBookmarkTvTest' \
  --tests '*PlaylistStoreTest' --tests '*MoviePlaylistTvTest' \
  --tests '*MovieSearchTest' --tests '*MovieSearchTvTest' \
  --tests '*TvSmokeTest.queueAndPlayerSettingsCanBeUsedWithDpad' --tests '*TvSmokeTest.recent*' \
  --tests '*EpisodeTimelineTest' --tests '*MovieSleepTest' --tests '*HomeTvTest' --tests '*HomeFeaturesTest' \
  --tests '*MovieFeaturesTest' --tests '*LocalExperienceTest' --tests '*MusicSleepTest' \
  --tests '*LibraryTest' --tests '*LibraryMediaTest' --tests '*LibraryLoopbackTest' \
  --tests '*MovieRecoveryTest' --tests '*MovieSourceRecoveryTest'
```

N01–N03、N10 定向验证覆盖登录保存与撤销、跨目录续播、地址发现与核对、重新登录、取消更新、收藏隔离、唤醒等待、TCP 回环和临时 SMB 共享。Mac 端脚本的模拟输出检查可在 Linux 上运行。实机步骤见[对照表](docs/mac-wake-verification.md)。

```bash
bash tests/mac-wake-check.sh
python3 tests/with-smb.py ./gradlew :app:testDebugUnitTest --rerun \
  --tests '*LoginVaultTest' --tests '*SavedLoginStoreTest' --tests '*SavedLoginSmbTest' --tests '*SavedLoginTvTest' \
  --tests '*FavoriteHistoryTest' --tests '*FavoriteHistoryTvTest' --tests '*FavoriteHistoryLoopbackTest' \
  --tests '*TvSmokeTest.queueAndPlayerSettingsCanBeUsedWithDpad' --tests '*MoviePlaylistTvTest' --tests '*MovieSearchTvTest' \
  --tests '*FavoriteAddressStoreTest' --tests '*LocalExperienceTest' \
  --tests '*FavoriteAddressPickerTvTest' --tests '*FavoriteAddressFlowTvTest' \
  --tests '*MacWakeTest' --tests '*MacWakeTvTest' \
  --tests '*TvSmokeTest.choosingAnotherMacRequiresFreshCredentialsAndCanChangeDefault' \
  --tests '*TvSmokeTest.remoteOpensLibraryAndInvalidAddressesStayLocal' --tests '*TvSmokeTest.recent*' \
  --tests '*LibraryTest' --tests '*LibraryMediaTest' --tests '*LibraryLoopbackTest' --tests '*MovieSourceRecoveryTest'
```

- 结果定位在 `app/build/test-results/testDebugUnitTest/TEST-*.xml`、`app/build/reports/tests/testDebugUnitTest/index.html` 和 `app/build/reports/lint-results-release.xml`。浏览器和协议脚本记录命令、引擎及通过/失败输出。
- 短片传输压力测试可另跑 `JINGYU_STRESS=1 JINGYU_BROWSER=chromium bash tests/clip.sh`，先预留超过 384 MiB 空间。真实解码和家庭网络按 V 清单复测。
- 更多细节见 [构建与来源](README.md#开发与来源)、[可复现检查](docs/home-experience-verification.md#可以复现的检查) 和 [独立镜像测试](docs/optimization-verification.md#在独立-android-模拟器验证镜像画面)。

### 交付与发布状态

**当前试用包**　`dist/JingyuCast-2.2.0-alpha2.apk` 基于 `e6275a7`，版本码 16，包含 N01–N10 的首版。APK 共 43,973,486 字节，SHA-256 为 `35cb61f3b11e4ef27b83ea36e27580635f11a011fec28186a984e26e65477379`。同提交源码、校验命令和升级步骤见[试用清单](docs/daily-use-verification.md)。

**旧试用包**　`dist/JingyuCast-2.2.0-alpha1.apk` 基于 `d188c79`，仅在打包时调整版本号、版本码（15）与电视版本文字。包含 N04、N05，**不含 N01–N03 和 N06–N10**。签名和权限与 2.1 预览版一致，SHA-256 为 `6f16b3e0cf38e38321cd1d803cada2a3cd57caad162b08d4b85db8a094cc568a`。未发布 Release。

2.1 的 APK、源码包和专用摘要文件在原构建工作区的 `dist/`，该目录由 Git 忽略。新克隆缺少这些文件属于预期。仓库内另有 [PDF 指南](docs/JingyuCast-Home.pdf) 和 [离线网页版](docs/home-experience.html)。

| 文件 | 核对时的 SHA-256 |
| --- | --- |
| `JingyuCast-2.1.0-alpha1.apk` | `a127274ea96ed5c33b4f772577630bba859b1ad9c57a70dd78403634fba525fb` |
| `JingyuCast-source-2.1.0-alpha1.zip` | `369a259dcd4e2619969ce7a257f8931d7d99c4f339c1ec30d3b8508c6ecf13c6` |
| `JingyuCast-Home.pdf` | `f17040f1cfb8d616b90f37c2e3dee4350bd3289fcaf4c04f8c1a5d364711b313` |

仅在持有这批交付物的工作区复核。APK 内 `revision` 应为 `de203cb803408445a9de04c7e3f7ee1ac837f6d4`。APK v2、v3 签名和对齐检查已通过，与 2.0 预览版的包名、签名证书、权限清单一致。签名证书指纹另见 [安装包核对](docs/home-experience-verification.md#安装包核对)。

```bash
(cd dist && sha256sum -c JingyuCast-2.1.0-alpha1.sha256)
unzip -p dist/JingyuCast-2.1.0-alpha1.apk META-INF/version-control-info.textproto
```

后续发版先确认范围与版本。以下为操作提示，不表示已安排发布。

1. 升级版本时同步检查 [应用版本](app/build.gradle.kts)、[签名脚本](tools/sign.sh)、[源码打包](tools/package-source.sh)、[APK 检查](tests/check-apk.py) 中的版本与文件名。源码脚本已包含 `todo.md` 和 `AGENT.md`，打包前要检查输入目录中的未跟踪文件。
2. 使用与发行源码同一提交的构建产物，核对 APK 内提交号。现有 `tools/sign.sh` 读取未签名 Release 包，只在有原签名材料的环境使用。不要把密钥、口令、`local.properties` 或用户媒体写入 Git、报告或源码包。
3. 签名后运行 `python3 tests/check-apk.py`。从干净的发布源码树执行 `./tools/package-source.sh`，避免把 `docs/` 下未跟踪的草稿一起打包。更新交付文件摘要、[使用说明](README.md)、测试记录与变更说明。推送、合并、发布分别按实际授权和结果登记。

## 更新交接记录

### 每次接手或收尾时

1. **认领**　保留编号，在对应条目修改状态并记录负责人、日期、分支和下一步。多人并行时说明共享的数据格式、接口或文件。新增需求从 N39 起编号，避免重排旧 ID。
2. **进行中**　按实际结果使用 `开发中`、`待回归`、`待真机` 或 `阻塞`。阻塞时写清失败条件、已尝试方法、剩余可做部分和解除条件。预研结论为不可行或暂缓时，记录依据，不勾完成。
3. **完成**　对照单项验收条件，补自动化结果及必要的设备证据。通过后标 `已完成` 并勾选。若只完成代码，保留未测状态。记录提交、报告或测试路径，明确哪些结果仍来自模拟环境。
4. **对账**　同步修改顶部进度和分版本统计。出现新状态时给统计表加列，确保每项只计一次。保留 H 清单作为历史快照。版本发生变化时更新基线、归档位置和验证数字，不要沿用旧包摘要。

### 交接日志

| 日期 | 范围 | 状态与证据 | 下一步 |
| --- | --- | --- | --- |
| 2026-12-28 | 2.1 功能分支 | [`de203cb`](https://github.com/fttz8706/jingyutouping/commit/de203cb803408445a9de04c7e3f7ee1ac837f6d4) 已推送，[本地回归记录](docs/home-experience-verification.md)已入库 | 按 V 清单做硬件验收 |
| 2026-12-29 | 交接盘点 | 核对远端分支、源码、既有测试结果及文件摘要。建立 H、V、N 三组清单，未改应用功能 | 依据用户下一项指令接手。尚无 N 项在开发 |
| 2026-12-29 | 2.2 · N04 · Codex | `feature/2.2-daily-use` 已推送，代码 `662dd86`，交接 `467311c`。11 个测试类共 70 项通过，覆盖计时、选集竞争、电视焦点、片尾倒数和 SMB 回环 | 待 Redmi 实测定时退出和续播 |
| 2026-12-29 | 2.2 · N05 · Codex | `feature/2.2-daily-use` 已推送，代码 `3f3df36`。12 个测试类共 82 项通过，含目录隔离、电视遥控器、片尾倒数和 SMB 回环。Chromium、WebKit 手机遥控回归通过 | 待 Redmi 实测跳过片头片尾，并用手机联机核对倒数和取消连播 |
| 2026-12-30 | 2.2 · N06 · Codex | `feature/2.2-daily-use` 已推送，代码 `0e76a0e`。搜索匹配 5 项、电视交互 4 项通过，含简繁、首字母、集号、入队、焦点和目录截断。15 个测试类联合复测 93 项通过 | 需用包含 N06 的新包在 Redmi 复测输入法、遥控器和大目录 |
| 2026-12-30 | 2.2 · N07 · Codex | `feature/2.2-daily-use` 已推送，代码 [`f99cfe5`](https://github.com/fttz8706/jingyutouping/commit/f99cfe57b24de57763483fe05493a3fd23760653)。片单存储 7 项、电视交互 5 项通过，覆盖登录隔离、版本核对、缺失项、调序和队列替换 | 待 Redmi 重启后登录，核对文件变动、遥控器操作和连播顺序。下一项可接 N08 影片书签 |
| 2026-12-30 | 2.2 · N08 · Codex | `feature/2.2-daily-use` 已推送，代码 [`a8fe9f1`](https://github.com/fttz8706/jingyutouping/commit/a8fe9f11c900dbe38c56ba94a5db2d7e3d62f034)。存储 7 项、播放器 3 项、电视交互 4 项通过，覆盖跨登录和文件变更、准确跳转、改名、删除、长列表焦点 | 待 Redmi 实测暂停跳转、字幕、A–B 终点及重新登录。下一项可接 N09 精确时间跳转 |
| 2026-12-30 | 2.2 · N09 · Codex | `feature/2.2-daily-use` 已推送，代码 [`fac8d7a`](https://github.com/fttz8706/jingyutouping/commit/fac8d7a714b994deecc899a5e3f70469583d7bce)。新增时间校验 5 项、电视交互 4 项、播放器 1 项通过，覆盖超长影片、非法时间、循环提示、输入法、取消与重试 | 待 Redmi 核对解码落点、字幕和手机进度。下一项可接 N10 Mac 网络唤醒预研 |
| 2026-12-30 | 2.2 · N10 · Codex | `feature/2.2-daily-use` 已推送，代码 [`49eee30`](https://github.com/fttz8706/jingyutouping/commit/49eee303e1e9d9142046ce515b7555dd8b0f04ab)。最终一轮 30 项定向测试通过，含新增连接 7 项、电视交互 4 项。Mac 检查脚本的模拟输出验证通过 | 按[对照表](docs/mac-wake-verification.md)分别实测两台 Mac。端口可达不能作为迁移记录或发送凭据的身份依据 |
| 2026-12-30 | 2.2 · N03 · Codex | `feature/2.2-daily-use` 已推送，代码 [`eaf32e8`](https://github.com/fttz8706/jingyutouping/commit/eaf32e86d9857c6b52101af8a51af0676c2e9c1d)。定向回归 59 项通过，含新增发现 1 项、存储 4 项、电视交互 9 项 | 待 Redmi 实测 Mac 变更 IP、同名候选和取消。下一项可接 N02 跨目录继续观看，先限定本次登录中已授权的收藏 |
| 2026-12-30 | 2.2 · N02 · Codex | `feature/2.2-daily-use` 已推送，代码 [`4d56bb5`](https://github.com/fttz8706/jingyutouping/commit/4d56bb59e62bb14871ce41fb06088cf82f3c2638)。定向回归 84 项通过，含新增进度查询 7 项、SMB 回环 1 项、电视交互 7 项 | 在 Redmi 核对跨目录播放、字幕与撤权。下一项为 N01 记住 Mac 登录凭据，先验证设备身份识别，无法确认时保留手动登录 |
| 2026-12-30 | 2.2 · N01 · Codex | `feature/2.2-daily-use` 已推送，代码 [`ee7bd07`](https://github.com/fttz8706/jingyutouping/commit/ee7bd079ac26d7a38fc68f60e42616916a9b3838)。定向回归 105 项通过，其中新增 21 项，覆盖密文存取、收藏撤销、SMB 认证前检查和电视交互 | 2.2 的 N01–N10 均待真机。先打包含全部改动的试用包，验证 Redmi 重启、真实密钥、改密与同名 Mac，按 N10 对照表核对唤醒效果 |
| 2026-12-30 | 2.2 · 预览 2 · Codex | [`e6275a7`](https://github.com/fttz8706/jingyutouping/commit/e6275a725ac177fe7a5ece1ca0ecd18531c8e6b3) 已推送，Release 构建、签名、对齐、包内容检查、镜像模拟和 DLNA 回环通过。[试用包及清单](docs/daily-use-verification.md) | 覆盖安装和 N01–N10 待真机。2.3 先做 N11 音画校准预研 |
| 2026-12-30 | 2.3 · N11 · Codex | Python 3.12、PyAV 16.1.0 和 NumPy 2.2.6 运行 [10 项测试](tests/test_mirror_sync.py)通过。源片 10 次标记的中位差为 0 毫秒。单独推迟音轨 80 毫秒、视频轨 60 毫秒，识别方向和数值符合预期 | 仅有文件级数据。未接入自动补偿，按[同机对照](docs/mirror-sync-study.md#同机对照)补实测 |
| 2026-12-30 | 2.3 · N12 · Codex | [`49844a1`](https://github.com/fttz8706/jingyutouping/commit/49844a1cf8550ab7265f0d8b25f91ede78cbf174) 已推送。镜像稳定性 9 项、接收端模拟应答 4 项、镜像模拟和 APK 原生导出核对通过。[回放结果](docs/mirror-pacing.csv)可重复 | 真实弱网与发送端选择待实测。下一项为 N13 投屏性能趋势图 |
| 2026-12-30 | 2.3 · N13 · Codex | [`2c08b95`](https://github.com/fttz8706/jingyutouping/commit/2c08b95d99d71de65654a254c66c04614e43e697) 已推送。实时和历史报告支持查看最近 60 秒的性能曲线。定向测试去重后 57 项通过，含 5 项电视交互 | 待 Redmi 实测长时间投屏、遥控器与内存压力。下一项为 N14 网络质量持续监测 |
| 2026-12-30 | 2.3 · N14 · Codex | [`450cc14`](https://github.com/fttz8706/jingyutouping/commit/450cc146b3daa6695d560a9924c3e15aed5e9bff) 已推送。网络切换、失联、直投再缓冲与恢复进入实时报告、历史报告和扫码摘要。103 项定向测试通过 | Redmi 切网和真实弱网表现待测。下一项为 N15 投屏结束自动返回桌面 |
| 2026-12-31 | 2.3 · N15 · Codex | [`0c39479`](https://github.com/fttz8706/jingyutouping/commit/0c39479c1d66b15b256bad0e1e28254e2f59af42) 已推送。投屏结束自动返回桌面默认关闭，可选 15、30 或 60 秒。77 项定向测试通过 | 待 Redmi 验证桌面跳转、倒数取消和临时接收。下一项为 N16 常亮策略与静态画面保护 |
| 2026-12-31 | 2.3 · N16 · Codex | [`00ca87f`](https://github.com/fttz8706/jingyutouping/commit/00ca87f1b4f8f509ec8d8329920dd562eab4cf24) 已推送。四类常亮可单独设置，静态保护默认 5 分钟。88 项定向回归通过 | 待 Redmi 实测系统休眠、暗屏唤醒和遮挡。下一项为 N17 电影、办公、游戏使用预设 |
| 2026-12-31 | 2.3 · N17 · Codex | [`305b064`](https://github.com/fttz8706/jingyutouping/commit/305b0640d26a143f5ab077c745c57ff395c1853d) 已推送。[`1d49c2b`](https://github.com/fttz8706/jingyutouping/commit/1d49c2be72659527afb366ae084ec16a746886cd) 隔离启动测试。新增电影、办公、游戏镜像预设，支持恢复自定义设置。104 项定向回归通过 | 待 Redmi 核对实际协商、兼容试用和音画表现。下一项为 N18 自定义后台接收时长 |
| 2026-12-31 | 2.3 · N18 · Codex | [`5415f4e`](https://github.com/fttz8706/jingyutouping/commit/5415f4ec2039b21e67caf97ab284d6ef04b87ef0) 已推送。后台接收时长可选 15、30、60、120 分钟，首次离开计时，重入不续期。118 项定向回归通过 | 待 Redmi 验证后台发现、休眠唤醒、投屏中到期和工具授权撤销。下一项为 2.4 的 N19 影视海报墙 |
| 2026-12-31 | 2.4 · N19 · Codex | 从 2.3 的 `201884b` 切出 `feature/2.4-home-cinema`，[`0ad33a2`](https://github.com/fttz8706/jingyutouping/commit/0ad33a220ede02769107504abaa62ea388ab8503) 已推送。新增四列海报墙，支持同目录封面、列表切换和遥控排队。116 项定向回归通过 | 待 Redmi 与 Mac 验证大目录、快速选片、焦点、断线和内存。下一项为 N20 电视剧自动分组 |
| 2026-12-31 | 2.4 · N20 · Codex | [`a4b0fe8`](https://github.com/fttz8706/jingyutouping/commit/a4b0fe8b1aab473cee77196d561160ab5b2e35f5) 已推送。列表和海报墙按剧分组，使用季集号排序，支持展开全部文件。181 项定向回归通过 | 待 Redmi 与 Mac 验证选集、跨季、同名剧和多版本。下一项为 N21 新增影片专区 |
| 2026-12-31 | 2.4 · N21 · Codex | [`c9e9607`](https://github.com/fttz8706/jingyutouping/commit/c9e96078d600612ae1fc03d2fea393b6b536c342) 已推送。新增影片按首次发现时间排序，首次完整读取建立基线，选片前复查目录和文件版本。202 项定向回归通过 | 待 Redmi 与 Mac 验证大目录、重启后去重、增删改名和断线。下一项为 N22 影片详情页 |
| 2027-01-01 | 2.4 · N22 · Codex | [`f4b7c0a`](https://github.com/fttz8706/jingyutouping/commit/f4b7c0af820138c52416e297c57415885ab0c2c0) 已推送。确认键短按播放，长按松开查看影片详情。仅按需读取所选影片的轨道，失败时可返回或试播。217 项定向回归通过 | 待 Redmi 与 Mac 核对遥控器长按、多轨文件、大索引和断网恢复。下一项为 N23 排序与筛选 |
| 2027-01-01 | 2.4 · N23 · Codex | [`522855a`](https://github.com/fttz8706/jingyutouping/commit/522855a27a30df74d40cba051ac5cc59bb658a2d) 已推送。列表、海报墙、选集和搜索共用本目录的排序和观看状态筛选。队列顺序与自动下一集规则保持不变。236 项定向回归通过 | 待 Redmi 与 Mac 验证大目录、切换视图、清除筛选和连续播放。下一项为 N24 多用户观看档案 |
| 2027-01-01 | 2.4 · N24 · Codex | [`02cc1e4`](https://github.com/fttz8706/jingyutouping/commit/02cc1e4035f4ce51e0023ed21773f38c038395b0) 已推送。初始档案沿用原数据，新档案单独保存观看记录、偏好、收藏与登录。进入档案管理即断开共享。284 项定向回归通过 | 待 Redmi 与 Mac 验证覆盖升级、共用账户、切换和删除。下一项为 2.5 N25 外挂 ASS、SSA、WebVTT |
| 2027-01-01 | 2.5 · N25 · Codex | 从 2.4 的 `42d2185` 切出 `feature/2.5-subtitles-storage`，[`759bc92`](https://github.com/fttz8706/jingyutouping/commit/759bc926f40e8cc44ae4e27780525c37bb7f62b8) 已推送。新增 ASS、SSA 和 WebVTT 外挂纯文本、授权读取、多语言切换和试播样例。313 项定向回归通过 | 待 Redmi 与 Mac 验证时间轴、校时、换轨和坏字幕。下一项为 N26 双语字幕 |
| 2027-01-01 | 2.5 · N26 · Codex | [`6051fbf`](https://github.com/fttz8706/jingyutouping/commit/6051fbf9eb5845c978796d79abe973543938fd1c) 和[测试修正 `e67f05a`](https://github.com/fttz8706/jingyutouping/commit/e67f05a5233f124a38ad00db4d08f7df7c47f891) 已推送。两份外挂字幕按同一播放位置分别校时、切换和关闭。副轨在连播时按语言与格式重选。分组回归 367/368 通过，海报快速滚动单独复跑通过 | 待 Redmi 与 Mac 验证长句、校时、缺轨、切集和倍速。下一项为 N27 字幕样式自定义 |
| 2027-01-01 | 2.5 · N27 · Codex | [`e8b17d6`](https://github.com/fttz8706/jingyutouping/commit/e8b17d60f6f89f77ae2511fef2dac78504fd1899) 和[测试修正 `67dbbfb`](https://github.com/fttz8706/jingyutouping/commit/67dbbfb3cec5e0aaa5425f561f6084239e77627a) 已推送。新增双轨字幕样式预览、保存、取消和恢复默认，沿用当前观看档案偏好。384 项定向回归通过 | 待 Redmi 与 Mac 验证字幕位置、描边、双轨长句和档案切换。下一项为 N28 WebDAV 与 NFS 只读预研 |
| 2027-01-02 | 2.5 · N28 · Codex | [`01c03c9`](https://github.com/fttz8706/jingyutouping/commit/01c03c9dd02f3f4dee1c534bbeb5e3f0eff1c5b2) 用 JDK 17 和 Python 3.12 运行 `bash tests/media-sources/run.sh`，缓存及全新目录两次均通过。未更改电视端或打包 APK | WebDAV 待真实服务器测试，NFS 暂缓接入。下一项 N29 U 盘与移动硬盘播放 |
| 2027-01-02 | 2.5 · N29 · Codex | [`22274cf`](https://github.com/fttz8706/jingyutouping/commit/22274cfba3eea7cb68ea885cc722aa1b4a41cba0) 已推送。系统目录授权、子目录、定位、字幕与断开重选。166 项定向回归通过 | 待 Redmi 验证系统选择器、拔盘和重挂。下一项 N30 进度备份与恢复 |
| 2027-01-02 | 2.5 · N30 · Codex | [`fe34a44`](https://github.com/fttz8706/jingyutouping/commit/fe34a44ce6d5b3415123f9acf8d2f0e0ea09670c) 已推送。按档案备份进度、预览冲突和确认恢复，180 项定向回归通过 | 待 Redmi 验证系统选择器及文件重新匹配。下一项是 2.6 N31 HLS 点播直链预研 |

N04 使用 JDK 17 和 Kotlin 2.2.10，基于已有 Debug 依赖和编译产物重新编译变更文件，通过 `tests/with-smb.py` 启动临时共享，用 JUnit 4 和 Robolectric 运行[定向回归](#执行顺序)中的 11 个测试类（不含后加的 EpisodeTimelineTest）。本地输出为 `build/n04/verified-tests.log`。

N05 沿用上述环境和临时共享。首轮定向编译时两处电视测试调用了旧版倒数页方法，补齐参数和文案断言后重新编译，复跑 82 项通过。浏览器测试用 `tests/remote.sh` 加载已有 Release 遥控服务和新的网页，跳过片尾状态由 Playwright 模拟。日志见 `build/n05/final.log` 和 `build/n05/remote-{chromium,webkit}.log`。这些构建目录由 Git 忽略。N05 回归后另行构建了[本地试用包](#交付与发布状态)，未做全量回归或真机验收。

N06 使用 JDK 17、Gradle 9.8.1 和 Robolectric（API 24、34）。Gradle [定向回归](#执行顺序)首次 92/93 通过。临时 SMB 共享首次列目录连接中断，单独复测通过。用同一批 Debug 编译产物运行 JUnit 4，另一项媒体读取测试也遇到一次连接中断。把依赖临时共享的三个测试类排在一起重跑，同一批 93 项全部通过，0 跳过。未调整超时或断言，连接中断的根因未确认。JUnit 已输出完整结果，临时运行器因 Robolectric 线程驻留，在测试结束后手动关闭。日志在本地 `build/n06/` 下的 `check1.output`、`smb1.output`、`all93.output` 和 `final93.output`。本轮未构建新 APK 或做真机验收。

N07 使用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Debug 产物与依赖定向编译变更文件。首次并行编译时界面任务未能读到仍在编译的存储类，改为先完成存储编译再编译界面。通过 `tests/with-smb.py` 启动临时只读共享，使用 JUnit 4 和 Robolectric 运行[定向回归](#执行顺序)列出的 17 个测试类及指定方法，共 105 项通过，0 失败、0 跳过。日志在本地 `build/n07/store1.output` 和 `build/n07/ui2.output`。未运行全量 Gradle 测试、构建新 APK 或做真机验收。

N08 使用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Debug 产物及 N07 的定向编译结果，重新编译本轮全部 8 个 Kotlin 文件。使用 `tests/with-smb.py` 启动临时只读共享，JUnit 4 和 Robolectric 运行[定向回归](#执行顺序)中的 20 个测试类及指定方法，119 项通过，0 失败、0 跳过。含 14 项新增书签测试，另补 A–B 循环起止位置断言。播放器用 Media3 Player 代理验证调用和目标毫秒数，实际解码落点与字幕同步仍待真机核对。最终日志为本地 `build/n08/full1.output`。未运行全量 Gradle 测试或构建新 APK。

N09 使用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Debug 产物与前两轮定向编译结果重新编译变更文件。通过 `tests/with-smb.py` 启动临时只读共享，用 JUnit 4 和 Robolectric 运行[定向回归](#执行顺序)中的 22 个测试类及指定方法。首轮 127/129 通过，0 跳过。新增 10 项全部通过。`MovieBookmarkTvTest` 的改名后删除和跳转失败恢复用例分别在等待控件和等待界面空闲时超时。保持原超时和断言，用同一批编译产物单独复测该类，4/4 通过。未确认首次超时的原因。日志为本地 `build/n09/full1.output` 和 `build/n09/retest1.output`。未做全量 Gradle 测试、重新打包或真机验收。

N10 使用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Debug 产物和前几轮定向编译结果重新编译本轮 5 个 Kotlin 文件。用 JUnit 4、Robolectric 和 `tests/with-smb.py` 启动的临时只读共享运行[定向回归](#执行顺序)。首轮 27/29 通过，`LibraryMediaTest` 和 `LibraryLoopbackTest` 各有 1 项列目录时连接中断，原因未确认。补充 TCP 回环无应用数据测试和遥控器焦点验证后，最终一轮 30 项全部通过，0 跳过。未调整 SMB 超时或测试断言。日志为本地 `build/n10/full1.output` 和 `build/n10/full2.output`。`tests/mac-wake-check.sh` 仅验证了模拟的 macOS 命令输出。未运行全量 Gradle 测试、构建新 APK 或做真机验收。

N03 使用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Debug 产物和前几轮定向编译结果重新编译 12 个变更文件。使用 JUnit 4、Robolectric（API 34）运行[定向回归](#执行顺序)。收藏存储与本地体验 20 项、电视交互与媒体库等 39 项全部通过，0 失败、0 跳过。电视流程模拟目录读取及迟到结果，覆盖原收藏连接失败后改址、重新输入凭据、读成功才保存、读失败、撤销、切后台、电视 IP 变化和移除收藏。另用 `tests/with-smb.py` 的临时只读共享验证 SMB 读取与断线恢复。日志见本地 `build/n03/store1.output` 和 `build/n03/ui1.output`。未运行全量 Gradle 测试、构建新 APK 或做真机验收。

N02 使用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Debug 产物和前几轮定向编译结果重新编译本轮 7 个 Kotlin 文件。使用 JUnit 4、Robolectric（API 34）和 `tests/with-smb.py` 的临时只读共享运行[定向回归](#执行顺序)。进度与媒体库 28 项、网络唤醒 7 项、电视交互与本地体验 49 项，共 84 项通过，0 失败、0 跳过。Mac 检查脚本的模拟输出验证通过。SMB 回环验证缺失目录、进度匹配、跨主机隔离和复查后的字幕与下一集。电视测试模拟换片、撤权、清除、取消和切后台，确认跨目录清空旧队列，返回不显示撤权目录的旧片名。日志见本地 `build/n02/store1.output`、`wake1.output` 和 `ui1.output`。未运行全量 Gradle 测试、构建新 APK 或做真机验收。

N01 使用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Debug 产物与前几轮定向编译结果，编译本轮 10 个 Kotlin 文件及受影响的电视用例。首轮电视回归发现登录面板生成了无效方法名，部分调用仍引用旧版界面。改写面板的状态管理，排除旧界面类并重编调用方后，使用 JUnit 4、Robolectric（API 34）和 `tests/with-smb.py` 运行[定向回归](#执行顺序)。存储与媒体库 43 项、电视交互与本地体验 62 项，共 105 项通过，0 失败、0 跳过。Mac 检查脚本的模拟输出验证通过。SMB 回环验证服务器标识变更和授权撤销会阻止认证。测试使用临时 AES 密钥，未验证电视的 Android Keystore。最终日志见本地 `build/n01/store1.output` 和 `build/n01/clean1.output`。未运行全量 Gradle 测试、构建新 APK 或做真机验收。

N12 使用 2.2 预览 2 的 Release 编译结果，应用代码未改。用 JDK 17、Kotlin 2.2.10 重编 `MirrorStabilityTest.kt`，JUnit 4 的 9 项测试通过。将 130 万帧压力测试中倒退的到达时间修正为单调时间，覆盖堵塞后的连续出队。两次运行 `bash tests/mirror-pacing.sh` 的 56 条输出完全一致。`bash tests/mirror.sh`、`python3 tests/test_receiver.py -v` 和 `python3 tests/check-apk.py` 通过，三种 ABI 均核对到 23 个导出。未运行全量 Gradle 测试、打新 APK 或执行真机探测。

N13 用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件，基于已有 Release 类和 Android 测试依赖定向重编改动文件及相关测试。分批运行 JUnit 4 和 Robolectric，去重后 57 项通过，无失败或跳过。包括趋势采样 14 项、诊断 13 项、镜像稳定性 9 项、本地体验 16 项及 API 34 电视交互 5 项。最后一轮 41 项复测覆盖首帧前无读数、静止零帧、同毫秒换设备、遮挡与重启、等待与暂停、低内存、遥控器操作、清空和扫码返回。未执行全量 Gradle 构建、打包或真机验收。

N14 先用 JDK 17、Kotlin 2.2.10 和 Compose 编译插件定向重编，再用 Gradle 9.8.1 从项目源码执行上述 `:app:testDebugUnitTest` 定向回归。核对 11 份测试 XML，两轮均为同一组 103 项，全部通过，无跳过。验证默认网络变化回调顺序、同地址刷新、迟到断开通知、首播与主动操作、3999 和 4000 毫秒分界、网络先恢复和视频后恢复、设备切换及报告摘要。未打新 APK，未连接实际电视和发送端。

N15 首轮发现系统返回操作可能早于界面刷新，现已同步启用返回拦截。工具页测试只检查系统桌面请求，排除通知权限弹窗的影响。修复后先用 JUnit 4 和 Robolectric 定向测试，再用 JDK 17 和 Gradle 9.8.1 从源码执行上述回归。核对 7 份 XML，两轮均为同一组 77 项，全部通过，无跳过。覆盖默认关闭、遥控选时、最后一条连接断开、重连与配对、进入媒体库或上传页、失焦和服务停止，以及普通与临时接收两种离开方式。未打新 APK，未连接实际电视和发送端。

N16 使用 JDK 17、Gradle 9.8.1 执行上述定向回归。核对 7 份 XML，与独立运行的 JUnit 用例逐项一致，88 项全部通过，无跳过。新增 14 项，覆盖旧设置迁移、遥控操作、窗口标记恢复、切换播放页、照片切换、暂停与继续、音乐暗屏、镜像停帧、遮挡与后台恢复。测试分开推进窗口计时与 Compose 帧，精确检查超时边界。已修正播放中修改偏好未立即更新、媒体键唤醒时误操作和系统返回退出音乐暗屏后未重新计时的问题。未打新 APK，尚未连接实际电视和发送端。

N17 使用 JDK 17、Gradle 9.8.1 执行上述定向回归。其中 `*HomeTvTest` 同时覆盖首页和返回桌面两个测试类。核对 9 份 XML，104 项通过，无失败或跳过。新增 10 项，覆盖预设参数、切换与恢复、音画校准、兼容试用、忙时拦截和遥控器焦点。快速返回用例在启动任务排队时取消，避免跨用例占用接收器启动锁。已修复延迟重启可能中断新配对或待播放请求、兼容试用结束后快速返回仍沿用旧协商参数的问题。未打新 APK，尚未连接实际电视和发送端。

N18 使用 JDK 17、Gradle 9.8.1 执行上述定向回归。核对 11 份 XML，118 项通过，无失败或跳过。新增 12 项，覆盖四档截止时间、重复确认与重入、休眠唤醒、配置重建、取消后重新开启、最后一条连接断开、遥控器焦点以及相册与媒体库退出。已有网页授权测试验证离开后旧链接返回 HTTP 410。计时与休眠通过 Robolectric 模拟，未打新 APK，电视后台发现、耗电及实际投屏仍待真机验证。

N19 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。核对 19 份 XML，116 项通过，无失败或跳过。新增 20 项，覆盖封面匹配、按需读取、授权失效、并发刷新、解码和缓存、快速选片与返回焦点。显示用例用 Robolectric 原生图形模式验证 PNG 解码。已修复连续按菜单键时队列状态过期、跨行失焦和旧扫描覆盖新目录授权的问题。未打新 APK，大目录滚动、内存占用和实际共享兼容性仍待真机验证。

N20 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。核对 27 份 XML，181 项通过，无失败或跳过。包含 N19 的 116 项，新增 23 项剧集用例，覆盖中文与英文集号、跨季、特别篇、重名剧、多清晰度、队列优先、进度隔离、搜索与返回焦点。2,000 个文件的目录用内存样本验证，遥控操作由 Robolectric 模拟。未打新 APK，实际共享与电视播放仍待验证。

N21 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。核对 31 份 XML，202 项通过，无失败或跳过。包含 N20 的 181 项，新增 21 项覆盖首次基线、删除后放回、改名替换、两种时间、范围隔离、索引损坏、队列和返回焦点。SMB 回环测试核对重新登录后的文件版本和发现时间，Robolectric 模拟切网、取消选片和退后台。未打新 APK，真实电视与 Mac 共享仍待验证。

N22 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。核对 35 份 XML，217 项通过，无失败或跳过。首次运行在生成报告后出现 `TimeoutException`。同一命令追加 `--stacktrace` 后成功退出，30 个任务均为 `UP-TO-DATE`，两次核对的 XML 内容一致。包含 N21 的 202 项，新增 15 项验证 MP4 双音轨与内嵌字幕、WebM 轨道、跳转和短读上限、中断释放、共享目录失效及撤权。Robolectric 验证长按与短按、搜索词及焦点恢复、加载中返回、长列表翻页和读取失败后试播。未打新 APK，Redmi 电视与 Mac 共享仍待真机验证。

N23 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。核对 38 份 XML，236 项通过，无失败或跳过。包含 N22 的 217 项，新增 19 项覆盖六种排序、观看状态筛选、剧集分组、文件版本、手动队列和自然下一集。Robolectric 验证遥控器选择与取消、空结果恢复、刷新后目录清空、列表与海报墙切换、搜索和剧集内焦点。未打新 APK，Redmi 电视与 Mac 共享仍待真机验证。

N24 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。首轮 283/284 通过，书签改名后等待删除按钮超时。单独复测原用例时复现了写入完成前读取旧名称的问题。[修正测试](https://github.com/fttz8706/jingyutouping/commit/dfa40f2b8d75a02d74971cc62845a84ef6e688f8)要求焦点落在可点击的书签按钮上，排除仍显示同名文字的输入框，保留超时和断言。重跑后核对 48 份 XML，284 项通过，无失败或跳过。其中包含 N23 的 236 项，补跑 28 项书签、凭据、收藏地址和唤醒回归。新增 20 项覆盖旧记录兼容、同一账户分档保存、凭据绑定与删除、遥控器焦点和确认、取消切换、旧目录读取迟到及同名重建。另将书签面板的 4 项用例连续运行 3 轮，12 次全部通过。未打新 APK，Redmi 电视与 Mac 共享仍待真机验证。

N25 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。核对 53 份 XML，313 项通过，无失败或跳过。包含 N24 的 284 项，补跑 9 项视频读取和恢复用例。新增 20 项覆盖四种格式的目录匹配、语言和样例顺序、编码和容量边界、重叠与回退、切轨与关闭、阻塞读取取消、共享目录刷新、撤销登录以及损坏字幕后继续读取视频。未打新 APK，Redmi 电视与 Mac 共享仍待真机验证。

N26 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享执行上述定向回归。首轮 SMB 切轨测试在协程挂起后丢失目录引用，主动触发垃圾回收可复现。测试现与电视端一样保留目录到读取结束，未修改授权检查。第二轮在观看档案用例上长时间等待，停止该进程后分两组重新执行。核对 63 份 XML，367/368 通过，无跳过。海报快速滚动用例等待超时，保留 30 秒上限，使用同一批编译产物通过 JUnit 单独重跑 `PosterImagesTest`，两轮各 5 项均通过。包含 N25 的 313 项，补跑 38 项电视交互、定时和跳转用例。新增 17 项覆盖两轨并发读取、单轨异常、切换取消、校时、重叠、同文去重、换集和倍速下的时间计算。Robolectric 验证遥控器焦点、校时上下限、长句和控制条避让。未打新 APK，Redmi 与 Mac 联机播放仍待真机验证。

N27 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享按上述两组执行定向回归。核对 66 份 XML，384 项通过，无失败或跳过。包含 N26 的全部 368 项，海报快速滚动与观看档案用例均通过。新增 16 项覆盖旧偏好兼容、损坏值回退、档案隔离与删除、预览、遥控器焦点、保存与取消、样式转换和控制条避让。Robolectric 验证了 640×360 双轨长句和 480×270 预览框。未打新 APK，真实内嵌字幕和电视显示效果待联机验收。

N29 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享。核对 26 份 XML，166 项通过，无失败或跳过。其中 10 项新增用例覆盖系统选择器缺失、拒绝、取消、子目录返回焦点、模拟卷断开与重挂、同名卷隔离、权限及版本变化、目录上限、双语字幕和随机读取。Media3 从模拟提供方打开仓库 MP4 样片并定位至第 12 秒。独立运行 Robolectric 需向测试 JVM 传入 `--add-opens=java.base/java.io=ALL-UNNAMED`，Gradle 已提供。未打新 APK，真实设备拔盘、暂停时断开、电视系统目录选择能力和解码仍需实测。

N30 使用 JDK 17、Gradle 9.8.1 和本机临时 SMB 共享，核对 29 份 XML，180 项通过，无失败或跳过。8 项新用例覆盖格式与校验、容量、取消、覆盖、重复恢复、档案和快照隔离。文件选择器使用 Robolectric 模拟。备份未加密，CRC32 仅检查损坏。未打新 APK，电视文件管理器和真实设备仍待验证。

后续追加记录可直接复制下面的格式，删掉不适用项。

```text
日期 / 编号 / 负责人 / 状态
分支与提交（注明本地或已推送）
已实现范围、尚缺行为和关键决策
验证命令、环境、通过/失败/跳过数及证据路径
真机结果、遗留风险或阻塞条件
下一步能直接执行的动作与入口文件
```
