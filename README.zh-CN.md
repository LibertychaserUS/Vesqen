<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/assets/vesqen-mark-inverse.svg">
    <img src="docs/brand/assets/vesqen-mark-primary.svg" width="128" alt="Vesqen 标识">
  </picture>
</p>

<h1 align="center">Vesqen</h1>

<p align="center"><strong>Android 离线音乐播放器。每首歌，都有一份链路注记。</strong></p>

<p align="center">
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/latest"><img src="https://img.shields.io/github/v/release/Sumire-no-kai/Vesqen?color=7A4F00" alt="最新版本"></a>
  <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/Android-9.0%2B%20(API%2028%2B)-3DDC84?logo=android&amp;logoColor=white" alt="Android 9.0 及以上"></a>
  <a href="https://github.com/Sumire-no-kai/Vesqen/actions/workflows/android.yml"><img src="https://github.com/Sumire-no-kai/Vesqen/actions/workflows/android.yml/badge.svg?branch=master" alt="Android CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-536B1E" alt="许可证：Apache 2.0"></a>
</p>

<p align="center">
  <a href="https://vesqen.sumirenokai.com/zh/">官网</a> ·
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/latest">下载</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/changelog/">更新日志</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/status/">已知问题与计划</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/privacy/">隐私政策</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/support/">支持</a>
</p>

<p align="center"><a href="README.md">English</a> · <strong>简体中文</strong></p>

Vesqen 是一款 Android 离线音乐播放器，无需注册账号即可播放手机中的本地音乐。播放时，它会记录音频从文件到耳机经过的每个环节；链路页上的每个数值都注明来源和获取方式。

> **当前版本：** `1.2.0`，2026 年 11 月 4 日在 [GitHub Releases](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v1.2.0) 发布。Google Play 版正在封闭测试，获得 Google 批准后将上架同一版本。使用严格 USB 输出前，请先阅读[已知限制](#已知限制)。
>
> **测试版：** `2.0.0-beta.1`，2026 年 12 月 7 日作为[预发布版](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1)发布，新增 Vesqen 自有的 USB 输出、DSD 播放和“扫描整个存储空间”。测试过的手机和 DAC 比正式版少；安装后，不卸载 Vesqen 就无法回到 1.x。安装前请先阅读版本说明。

## 功能

<p align="center">
  <img src="docs/readme/now-zh.png" width="250" alt="正在播放：Maren Holt 的 Glass Harbor 的歌词">
  <img src="docs/readme/chain-zh.png" width="250" alt="链路页：SYSTEM MIXED 状态和置顶指标">
  <img src="docs/readme/library-zh.png" width="250" alt="曲库：歌曲列表和字母索引">
</p>

- **曲库**：通过 Android 媒体库查找音乐，也可以自行添加文件夹。支持按歌曲、专辑、艺术家、文件夹、流派和歌单浏览，支持收藏；播放队列可以编辑，下次打开时仍会保留。
- **格式**：无损格式 FLAC、ALAC、WAV、AIFF，以及 MP3、AAC、Ogg Vorbis、Opus，具体以手机解码器的支持为准。
- **后台播放**：可在通知栏和锁屏上直接控制。
- **链路页**：显示源文件、解码器、AudioTrack 和 Android 混音器（mixer）报告的信息，以及输出路由。每个数值均标明是实测、推导还是估算，以及观测时间。在 Android 13 及以上版本中，还会显示系统报告的蓝牙编码、采样率和位深。
- **严格 USB 输出**（Android 14 及以上）：连接兼容的 DAC 时，向 Android 请求官方的 bit-perfect USB 模式。条件无法满足时，Vesqen 会停止播放并说明原因，不会自动切换回系统输出。
- **输出验证记录**：支持导入验证记录。只有由 Vesqen 验证签发方签名，且与应用版本、手机和系统、DAC、源格式、输出格式完全一致的记录，才会使链路页显示 `BIT-PERFECT VERIFIED`。
- **应用更新**：GitHub 版每天最多检查一次新版本，仅在你同意后下载，并核对文件的 SHA-256 和签名，安装时由 Android 请你确认。
- **设备报告**：遇到问题时，可以生成一份包含手机型号、Android 版本和输出路径的报告，查看完整内容后再选择分享、发送邮件或上传。
- **界面语言**：English、简体中文、繁體中文、日本語。

## 输出状态

| 状态 | 含义 |
| --- | --- |
| `SYSTEM MIXED` | Android 的常规播放路径，系统可能进行混音、重采样或添加系统音效。 |
| `BIT-PERFECT AVAILABLE` | 已连接的 USB DAC 提供匹配的 bit-perfect 混音配置，严格输出尚未启用。 |
| `BIT-PERFECT REQUESTED` | Vesqen 正在准备严格 USB 输出，并核对混音器和路由。 |
| `BIT-PERFECT ACTIVE` | Android 报告的 AudioTrack、混音器设置和路由均与文件一致。这是来自 Android 端的证据，并非外部测量结果。 |
| `BIT-PERFECT VERIFIED` | 一份来自外部测量的签名记录，与当前设备和格式的组合完全一致。 |
| 严格输出已停止 | 严格输出的条件无法满足，播放已停止。 |

状态仅依据证据显示，不会向更高等级提升：处于 ACTIVE 的路径不会被称为已验证，无损文件也不会被称为 bit-perfect。

播放器和自研 USB 输出的工作方式，见[技术说明](docs/TECHNICAL_OVERVIEW.zh-CN.md)。

## 下载与安装

- **GitHub Releases**：每个[版本](https://github.com/Sumire-no-kai/Vesqen/releases)均附有签名的 APK 及其 SHA-256，详细安装步骤请参阅官网[支持页面](https://vesqen.sumirenokai.com/zh/support/#install-title)。应用签名证书的 SHA-256 为
  `74:3E:96:FC:B7:1D:C5:81:88:49:68:19:A0:01:A2:7C:D8:8D:90:91:62:C5:AE:92:9C:87:BF:A2:9A:B8:62:93`，
  可使用 `apksigner verify --print-certs` 核对。GitHub 版和 Google Play 版使用同一签名密钥，通过任一渠道更新都会保留你的曲库。
- **Google Play**：正在进行封闭测试，获得 Google 批准后将公开上架。Play 版由 Google Play 负责更新，GitHub 版由应用自行更新。
- **系统要求**：Android 9.0 及以上。严格 USB 输出需要 Android 14 及以上版本和兼容的 USB DAC。Android 8.0 和 8.1 可继续使用 1.0.0-beta.3。

## 价格

Vesqen 1.x 免费。曲库、播放和链路功能永久免费。严格 USB 输出等高级功能在 2.0 之前免费使用；自 2.0 起提供 7 天免费试用，之后可一次性买断。不提供订阅，也没有广告。

## 计划

不注明具体日期，先后顺序可能根据反馈调整。详细内容和进展请参阅 [issue #163](https://github.com/Sumire-no-kai/Vesqen/issues/163) 和各[里程碑](https://github.com/Sumire-no-kai/Vesqen/milestones)。

- **2.0**：Vesqen 自研的 USB 输出，使未开放官方 bit-perfect 通路的手机也能实现严格直出（正在开发，目前尚无法保证）；严格 USB 输出保持每种音源的格式，包括将 16 位音源补零后送入 24 位通道；使用真实的 DAC 和外部测量设备进行逐样本验证，形成首条 `BIT-PERFECT VERIFIED` 记录；高级功能提供 7 天免费试用，之后可一次性买断。

## 隐私

自 2.0 起，GitHub 版可选择扫描共享存储空间，查找音乐及相关封面和歌词。此功能默认关闭，扫描结果只保存在设备上。权限和关闭方式见[隐私政策](docs/PRIVACY_POLICY.zh-CN.md)。

播放和曲库从不使用网络，曲库、歌单和播放次数均保存在应用的私有存储中，仅存在于你的手机上。自 1.0.0-beta.2 起，应用会在以下三种情况下使用网络，每一项均可关闭：每天最多一次、不包含任何标识符的使用统计（在欧盟、欧洲经济区、英国、中国大陆和韩国，仅在你同意后发送）；你自行选择上传的设备报告；以及 GitHub 版的更新检查。[隐私政策](https://vesqen.sumirenokai.com/zh/privacy/)（[English](https://vesqen.sumirenokai.com/privacy/)）列明了每一项发送的内容和保留期限，在应用的“设置 → 隐私政策”中也可查看。

## 已知限制

- 目前尚无任何手机和 DAC 的组合通过 bit-perfect 验证，因此还没有 `BIT-PERFECT VERIFIED` 记录。
- 严格 USB 输出尚未在真实的 DAC 上得到确认。许多手机即使运行 Android 14 及以上版本，也未开放 Android 的 bit-perfect 通路；目前测试过的 Android 14 及以上手机（vivo 和 iQOO，Android 15 和 16）均未开放。在这些手机上，严格模式会停止播放并说明原因。请将所有组合视为未经验证。
- Android 13 及以下版本没有官方的 bit-perfect 混音接口，因此无法使用严格 USB 输出。
- 即使手机开放了 bit-perfect 通路，目前播放大多数文件时严格 USB 输出也会停止：Vesqen 交给 Android 的是浮点音频，而 USB DAC 的 bit-perfect 格式为整数。该问题将与计划在 2.0 推出的 Vesqen 自研 USB 输出一并解决。
- 严格 USB 模式下切换曲目时会有短暂间隔，无缝专辑也不例外。
- 系统媒体库歌曲要读取同名 `.lrc` 文件，需要 Android 10 及以上版本，并添加包含这些歌曲的文件夹。在 Android 9 上，只有通过“添加音乐文件夹”加入的歌曲才会读取。
- 文件夹同时在系统媒体库和“添加音乐文件夹”中时，其中的歌曲会显示两次（[#267](https://github.com/Sumire-no-kai/Vesqen/issues/267)）。
- 8 位、浮点、A-law 和 µ-law 的 AIFF 文件无法播放。
- 在我们的 iQOO 9 测试机上，ALAC 文件无法播放，因为手机的高通解码器不接受 Vesqen 传入的配置数据。使用同款解码器的其他手机很可能也受影响。计划随 2.0 修复（[#270](https://github.com/Sumire-no-kai/Vesqen/issues/270)）。
- 在 Android 9 上，手机和 SD 卡上路径相同的文件夹仍会合并显示为一个文件夹。
- 蓝牙无法实现 bit-perfect。链路页可以说明 Vesqen 这一环节除开始播放、跳转或切换格式后的前 20 毫秒淡入外未改动音频，但手机仍会为蓝牙传输重新编码。
- Media3 在开始播放、跳转或切换格式后，会对前 20 毫秒做淡入，严格 USB 输出同样如此。严格输出的修复计划随 2.0 提供。
- Vesqen 在后台被系统停止后，重新打开应用即可恢复播放队列。我们测试过的手机仅将耳机按键发送给系统内置名单中的音乐应用，因此暂时无法直接通过耳机按键恢复播放；在 Android 13 及以上版本中，通知栏和锁屏上的播放按钮也无法使其恢复。
- 在 vivo 手机上，需要在系统的通知设置中为 Vesqen 开启“锁屏通知”，锁屏上才会显示 Vesqen 的播放控件。
- 部分手机厂商的系统会自行暂停音乐。例如在我们的 vivo 测试机上，使用音量键将媒体音量调至 0 约三分钟后，系统暂停了 Vesqen。
- 长时间播放和中断测试：接有线耳机播放 8 小时（Android 9）、关屏播放 4 小时（Android 15）、来电（Android 16 模拟器）、拔出有线耳机和断开蓝牙耳机（Android 15）均已通过。
- Vesqen 不支持将数据迁移至新手机，收藏、歌单和设置会保留在原手机上。
- 尚未在折叠屏上测试，高刷新率下的流畅度也尚未测量。TalkBack 和三键导航已在 Android 16 模拟器上检查，尚未在真机上测试。

每个版本的发布说明都会列出当时的限制，各版本的主要变化汇总在[更新日志](https://vesqen.sumirenokai.com/zh/changelog/)中。

## 反馈与支持

- **问题与疑问**：请发送邮件至 vesqen@sumirenokai.com，中文或英文均可。
- **讨论区**：如有使用疑问、手机与 DAC 的搭配经验或功能建议，欢迎在 [GitHub Discussions](https://github.com/Sumire-no-kai/Vesqen/discussions) 发帖交流。
- **错误报告与建议**：请[新建 issue](https://github.com/Sumire-no-kai/Vesqen/issues/new/choose)，并注明应用版本、手机型号、Android 版本、DAC 或耳机，以及文件格式。如为输出相关问题，请附上链路页截图。无需开启任何日志功能。
- **安全问题**：请按照 [SECURITY.md](SECURITY.md) 的方式私下报告，切勿公开发布。
- **支持开发**：如果 Vesqen 对你有所帮助，欢迎通过 [Buy Me a Coffee](https://buymeacoffee.com/edward_lee) 支持开发。赞助完全自愿，不会解锁任何功能。

## 从源码构建

需要 JDK 25、Android SDK Platform 36、NDK 30.0.16248370 和 CMake 4.1.2。Gradle Wrapper 会使用 Gradle 9.5.0 和 Android Gradle Plugin 9.3.2。`minSdk` 为 28，`compileSdk` 和 `targetSdk` 为 36，应用 ID 为 `io.github.sumirenokai.vesqen`。

```bash
./gradlew :app:testDebugUnitTest :usb-engine:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

在 Windows 上请改用 `.\gradlew.bat`。Debug 安装包按构建变体分别输出到 `app/build/outputs/apk/github/debug/` 和 `app/build/outputs/apk/play/debug/`（参阅[版本管理](docs/VERSIONING.md#build-flavors-and-channels)）。

日常预览和滑动性能检查请使用 Profile 构建：它不可调试，使用与 Release 相同的 R8 优化，并使用本机的调试密钥签名。

```bash
./gradlew :app:installProfile
```

每个经过优化的安装包都需保留对应的 `app/build/outputs/mapping/<variant>/mapping.txt`，以便还原崩溃堆栈。正式发布使用维护者的签名密钥，密钥不会进入仓库（[发布签名](docs/RELEASE_SIGNING.md)）。版本号来自 [`version.properties`](version.properties)（[版本规则](docs/VERSIONING.md)）。

## 文档

- 产品：[PRODUCT.md](PRODUCT.md)、[需求文档](docs/PRD.md)、[里程碑概览](docs/ROADMAP.md)
- 设计：[DESIGN.md](DESIGN.md)、[视觉识别](docs/brand/VISUAL_IDENTITY.md)、[重设计方向](docs/redesign/README.md)
- 技术设计：[技术说明](docs/TECHNICAL_OVERVIEW.zh-CN.md)、[USB 架构设计](docs/M7_USB_ARCHITECTURE.md)
- 工程：[架构审查](docs/ARCHITECTURE_REVIEW.md)、[工程案例](docs/ENGINEERING_CASEBOOK.md)、[开发日志](docs/DEVELOPMENT_LOG.md)、[Media3 淡入测试报告](docs/MEDIA3_FADE_IN_STUDY.zh-CN.md)
- 发布：[发布路线与排期](docs/LAUNCH_BACKLOG.md)、[测试版检查表](docs/M4_BETA_RELEASE.md)、[设备验收](docs/M4_DEVICE_ACCEPTANCE.md)

## 参与贡献与许可证

提出修改前请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。Vesqen 由 Sumire Studio 开发，采用 [Apache License 2.0](LICENSE) 发布。

Vesqen 的开发借助了 AI 编程助手（Codex 和 Claude Code）。我们同样欢迎借助 AI 工具完成的贡献；与其他修改一样，提交者需自行审阅并测试所提交的内容。
