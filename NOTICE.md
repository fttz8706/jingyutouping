# 来源与改动

镜屿投屏 2.1.0-alpha1，2026-12-28。发行许可证为 GPL-3.0，完整文本见 LICENSE。镜屿投屏独立开发和维护，与 Apple、小米和上游项目无官方关联。

## 电视接收端

- [jqssun/android-airplay-server v0.0.36](https://github.com/jqssun/android-airplay-server/tree/a46cca0a6a1274e9e33c0e750f0f1c1eb1d881ea)，GPLv3，作者为 jqssun 及贡献者。使用其 Kotlin 媒体接收、渲染、音视频控制、服务和 JNI 代码。原有版权归原作者。原项目亦致谢 [Next Player](https://github.com/anilbeesetti/nextplayer)。
- 这个版本替换了电视首页、设置、音频布局、主题、图标和交互，调整了播放界面、连接处理、网络发现、默认画质和音频缓冲、服务启动及权限，增加了局域网相册和浏览器发送端。移除开机启动、悬浮权限、日志落盘、下载和多余依赖。保留底层 JNI 类名以匹配原生库。预览版应用 ID 为 home.jingyu.cast.preview。
- `tools/prepare-native.sh` 从上游 v0.0.36 的官方 release APK 中只提取 JNI 库，核对下载 SHA-256 后使用，保留原始二进制文件。原生代码上游版本未修改。原生接收核心为 [UxPlay](https://github.com/FDH2/UxPlay)，依赖 libplist、OpenSSL、FFmpeg、Oboe 及 Android NDK libc++。上游的 CMake 配置与补丁在 app/src/main/cpp。该目录为原生构建参考，日常 Gradle 打包使用 jniLibs。
- 对应源码归档随源码包放在 build/native-source。独立工作区亦可使用 `./tools/fetch-source.sh` 取得同一版本。原始依赖的许可与版权说明见各归档内 LICENSE、COPYING、NOTICE 等文件。若需直接编译原生库，可按下列步骤从上游同一提交重建，需要 Git、JDK 21、Android SDK 37.0、NDK 27.0.12077973 及 CMake 3.22.1。

```sh
git clone --depth 1 --branch v0.0.36 --recurse-submodules --shallow-submodules https://github.com/jqssun/android-airplay-server.git build/upstream
(cd build/upstream && ./gradlew :app:assembleRelease)
mkdir -p app/src/main/jniLibs
for abi in armeabi-v7a arm64-v8a x86_64; do
  mkdir -p "app/src/main/jniLibs/$abi"
  for lib in airplay_native c++_shared oboe crypto; do
    unzip -p build/upstream/app/build/outputs/apk/release/app-release-unsigned.apk "lib/$abi/lib$lib.so" > "app/src/main/jniLibs/$abi/lib$lib.so"
  done
done
```

## 2.1.0-alpha1 改动

新增双向局域网检测、镜像首帧分段记录、限时兼容试用、自检及单次报告。媒体库增加服务发现、字幕匹配与校时、音轨偏好、播放速度、片段循环、连播控制与已看标记。相册增加本地整理、邀请和审核。新增手机工具、视频直链、UPnP AV 媒体播放设备试用、免打扰和临时后台接收。内置试播使用本项目已有的音画同步视频、字幕和双音轨视频，来源保留在 docs 目录。沿用原生接收库。

- [OkHttp 5.5.1](https://github.com/square/okhttp) 和 [Okio 3.18.1](https://github.com/square/okio)，Square 及贡献者。新增 AndroidX Media3 数据源组件 `media3-datasource-okhttp` 1.11.1，均采用 [Apache License 2.0](docs/licenses/Apache-2.0.txt)。
- UPnP AV 接收端依据公开设备和服务规范实现。仅开发测试使用的 Python 控制端、浏览器自动化工具和临时 SMB 服务不随 APK 分发。

## 2.0.0-alpha1 改动

将电视端接收器的准备工作移至后台。改用事件驱动的界面更新和网络监听，按连接状态管理 CPU 唤醒锁，将 Wi-Fi 硬件标记为可选，按可用资源调整播放器缓冲目标，减少图片、封面和通知的重复分配。为镜像渲染增加显示窗口恢复与旧解码器兼容处理，改进遥控器焦点和手机遥控响应。补充测试与安装指南。沿用上游原生接收库。

## 1.9.0-alpha1 改动

增加 AirPlay 本次投屏与最近五次质量报告、电视资源采样、视频缓冲停滞检测和有限重试。补充单项设备广播被撤销后的恢复处理、遥控器操作、验证测试和文档。本版沿用此前原生库与依赖，无新增权限。

## 1.8.0-alpha1 改动

增加镜像输出节奏控制、解码器末帧补读、有限追帧、本次镜像画面延时调节及断开后的可选画质调整。镜像状态采样由接收服务管理。新增长时间时间戳模拟、画质策略和遥控器交互测试。沿用现有预览版应用 ID、权限、原生库和发送端协议。

## 1.7.0-alpha1 改动

家庭媒体库新增多目录收藏、默认目录管理、按本次登录目录筛选的续播列表和单条进度删除。兼容旧收藏和进度。为手机遥控增加当前队列的片名读取和选集，增加版本迁移、遥控器交互与跨影片指令隔离测试。保持原有应用权限、原生库和预览版应用 ID。

## 1.6.0-alpha1 改动

新增局域网短片发送网页、一次配对、分块接收与续传、文件预检查、缓存清理和电视遥控播放。播放器使用已有的 AndroidX Media3，接收和配对沿用 NanoHTTPD、ZXing 与既有图标集。发送网页内的短片插图由本项目以 SVG 绘制。未新增运行依赖或原生库。

## 1.5.0-alpha1 改动

增加投屏会话菜单、换设备、镜像遮挡与静音、验证码显示确认和只读局域网测量页面。改善待机后的网络检查及连接切换时的资源释放。复用现有原生组件、运行依赖、图标与背景图。

## 1.4.0-alpha1 改动

新增音乐定时结束接收、低亮度封面及遥控唤醒，调整电视音乐播放页、接收服务与会话状态同步，新增定时、切换设备和遥控器测试。补充下列 AndroidX 图标子集中的 Bedtime、Schedule，沿用原生库和运行依赖。

## 1.3.0-alpha1 改动

更新电视相册、局域网控制页面和照片状态管理。新增轮播节奏、随机顺序、循环、旋转、单张移除及容量显示。为并发控制和上传中清空增加校验和回归测试。继续使用原有依赖和图形资源，未引入新的网络服务或第三方运行库。

## 1.2.0-alpha3 改动

为家庭媒体库增加中断续读、播放统计、手动重试定位，改善手机遥控重新连接流程。隔离跨影片的播放指令，增加输入校验，修正镜像质量提示的采样规则，并减少解码器繁忙时的日志输出。新增自动化测试和操作说明。沿用上一版的第三方依赖与原生组件。

## 1.2.0-alpha2 改动

家庭媒体库增加同名 SRT 字幕、内嵌字幕和音轨切换、目录内的手动队列，以及独立授权的局域网浏览器遥控。新增的测试视频由项目的音画校准片、双提示音轨和测试字幕组成。未增加原生库或运行时依赖，遥控器的插图和交互均由离线网页提供。

## 1.2.0-alpha1 改动

新增只读 SMB 媒体库、Media3 数据源、独立的电视播放器、观看进度和相关测试。沿用 1.1.0 的原生库。新增依赖如下。

- [SMBJ 0.15.0](https://github.com/hierynomus/smbj) 和 ASN One 0.6.0，采用 [Apache 2.0](docs/licenses/Apache-2.0.txt)。
- 传递依赖包含 [Bouncy Castle 1.85.2](docs/licenses/BouncyCastle.md)、[SLF4J API 2.0.18](docs/licenses/SLF4J.txt) 和 [MBassador 1.3.2](docs/licenses/MBassador.txt)。
- Media3 UI 1.11.1 与 desugar_jdk_libs 2.1.5 的版本固定在构建配置中。开发机的临时测试共享服务不进入 APK。

## 1.1.0 改动

本版修改 Kotlin 层的服务发现与生命周期、投屏状态、视频重试、镜像解码、音频遥控、延迟设置、故障诊断和界面。新增局域网连接测试和自动化回归测试。原生库与 1.0.0 相同。JUnit 4.13.2 与 Robolectric 4.16.1 仅在开发机测试时使用，不进入发行 APK。

## 其他依赖

- AndroidX、Compose、Media3、Kotlin 和协程，Apache License 2.0。图标子集取自 [AndroidX Material Icons Extended 1.7.8](https://dl.google.com/dl/android/maven2/androidx/compose/material/material-icons-extended-android/1.7.8/material-icons-extended-android-1.7.8-sources.jar)，保留文件头信息。依赖版本详见 gradle/libs.versions.toml。
- [ZXing core 3.5.3](https://github.com/zxing/zxing/tree/zxing-3.5.3)，Apache License 2.0，用于本地生成二维码。
- [NanoHTTPD 2.3.1](https://github.com/NanoHttpd/nanohttpd/tree/nanohttpd-project-2.3.1)，BSD 3-Clause，用于临时 HTTP 会话。
- 待机壁纸使用内置 imagegen 生成，原始提示词及资源路径见 docs/artwork.txt。电视应用的标志是独立矢量图形。
