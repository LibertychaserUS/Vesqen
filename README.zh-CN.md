<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/assets/vesqen-mark-inverse.svg">
    <img src="docs/brand/assets/vesqen-mark-primary.svg" width="128" alt="Vesqen 标识">
  </picture>
</p>

<h1 align="center">Vesqen</h1>

<p align="center"><strong>Android 离线音乐播放器。每首歌，都有一份链路注记。</strong></p>

<p align="center">
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/latest"><img src="https://img.shields.io/github/v/release/Sumire-no-kai/Vesqen?color=7A4F00" alt="最新稳定版"></a>
  <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/Android-9.0%2B%20(API%2028%2B)-3DDC84?logo=android&amp;logoColor=white" alt="Android 9.0 及以上"></a>
  <a href="https://github.com/Sumire-no-kai/Vesqen/actions/workflows/android.yml"><img src="https://github.com/Sumire-no-kai/Vesqen/actions/workflows/android.yml/badge.svg?branch=master" alt="Android CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-536B1E" alt="许可证：Apache 2.0"></a>
</p>

<p align="center">
  <a href="https://vesqen.sumirenokai.com/zh/">官网</a> ·
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/latest">下载稳定版</a> ·
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1">2.0 公测版</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/changelog/">更新日志</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/status/">已知问题与计划</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/privacy/">隐私政策</a> ·
  <a href="https://vesqen.sumirenokai.com/zh/support/">支持</a>
</p>

<p align="center"><a href="README.md">English</a> · <strong>简体中文</strong></p>

Vesqen 是一款 Android 离线音乐播放器，无需账号即可播放本地音乐。链路页展示源文件、解码、处理和音频输出，并注明每项数据的来源和获取方式。

| GitHub 发布渠道 | 版本 | 主要内容 |
| --- | --- | --- |
| 稳定版 | [1.2.0](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v1.2.0) | 本地播放、曲库、歌词和链路页。严格 USB 输出使用 Android 官方通路。 |
| 公测版 | [2.0.0-beta.1](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1) | 新增 Vesqen 自有 USB 输出、DSD 转 PCM 播放和可选的全盘扫描。 |

2.0 公测版通过 GitHub 预发布，实机测试覆盖有限。从 1.2.0 覆盖安装可保留应用数据。若要退回 1.x，需先卸载 Vesqen，曲库记录、播放列表、收藏和设置会随之删除。

## 功能

<p align="center">
  <img src="docs/readme/now-zh.png" width="250" alt="正在播放：Maren Holt 的 Glass Harbor 的歌词">
  <img src="docs/readme/chain-zh.png" width="250" alt="链路页：SYSTEM MIXED 状态和置顶指标">
  <img src="docs/readme/library-zh.png" width="250" alt="曲库：歌曲列表和字母索引">
</p>

*截图来自 Vesqen 1.2.0。*

- **曲库**：通过 Android 媒体库查找音乐，也可以自行添加文件夹。支持按歌曲、专辑、艺术家、文件夹、流派和歌单浏览，支持收藏；播放队列可以编辑，下次打开时仍会保留。
- **格式**：无损格式 FLAC、ALAC、WAV、AIFF，以及 MP3、AAC、Ogg Vorbis、Opus，具体以手机解码器的支持为准。
- **后台播放**：可在通知栏和锁屏上直接控制。
- **链路页**：显示源文件、解码器、AudioTrack 和 Android 混音器（mixer）报告的信息，以及输出路由。每个数值均标明是实测、推导还是估算，以及观测时间。在 Android 13 及以上版本中，还会显示系统报告的蓝牙编码、采样率和位深。
- **严格 USB 输出**。1.2.0 需要兼容的 USB DAC 和提供 Android 官方 bit-perfect 通路的手机。官方通路仅适用于 Android 14 及以上版本。
- **输出验证记录**：支持导入验证记录。只有由 Vesqen 验证签发方签名，且与应用版本、手机和系统、DAC、源格式、输出格式完全一致的记录，才会使链路页显示 `BIT-PERFECT VERIFIED`。
- **应用更新**：GitHub 版每天最多检查一次新版本，仅在你同意后下载，并核对文件的 SHA-256 和签名，安装时由 Android 请你确认。
- **设备报告**：遇到问题时，可以生成一份包含手机型号、Android 版本和输出路径的报告，查看完整内容后再选择分享、发送邮件或上传。
- **界面语言**：English、简体中文、繁體中文、日本語。

## 2.0 公测版新增功能

- **Vesqen 自有 USB 输出**。当 Android 官方 bit-perfect 通路不可用时，Vesqen 可将 PCM 直接送往兼容的 USB Audio Class 设备，Android 9 至 13 也可使用。链路页显示送往 DAC 的格式、硬件音量和传输统计。
- **DSD 播放**。DSF 和 DSDIFF（`.dff`）曲目会转换为 PCM。链路页会标明转换。严格 USB 模式可继续播放并注明原因，也可设为遇到需转换的曲目时暂停。
- **曲库与播放**。GitHub 版可选择「扫描整个存储空间」，查找共享存储、SD 卡和 U 盘中的音乐、封面和同名歌词。公测版还合并了通过多个来源发现的重复曲目，修复了已测试的高通设备上的 ALAC 播放问题，并新增跨文件夹连续播放。

完整改动与硬件限制见 [2.0.0-beta.1 发布说明](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1#中文)。

## 输出状态

| 状态 | 含义 |
| --- | --- |
| `SYSTEM MIXED` | 音频经 Android 常规播放路径输出，系统可能进行混音、重采样或添加音效。 |
| `BIT-PERFECT AVAILABLE` | 可使用兼容的 USB 输出通路，严格输出尚未生效。 |
| `BIT-PERFECT REQUESTED` | Vesqen 正在准备 USB 输出并核对所选通路的设置。 |
| `BIT-PERFECT ACTIVE` | 使用 Android 官方通路时，AudioTrack 格式、混音器设置和路由一致。使用 Vesqen 自有通路时，USB 输出已配置并正在向 DAC 发送音频。 |
| `BIT-PERFECT VERIFIED` | 一份经过签名的外部测量记录与当前应用构建、手机及系统、DAC、源格式和输出格式完全一致。 |
| `STRICT OUTPUT STOPPED` | 严格输出无法继续，播放已暂停或停止。 |

对于转换后的 DSD 等可继续播放的曲目，2.0 公测版会显示「本曲未严格输出」并说明原因。确认 DAC 的最终输出需要外部测量。

播放器和自有 USB 输出的工作方式，见[技术说明](docs/TECHNICAL_OVERVIEW.zh-CN.md)。

## 下载与安装

- **GitHub Releases**。日常使用可选择[最新稳定版](https://github.com/Sumire-no-kai/Vesqen/releases/latest)，体验 2.0 功能可下载[公测版](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1)。各版本提供签名 APK 和 SHA-256 校验值。安装步骤见官网[支持页面](https://vesqen.sumirenokai.com/zh/support/#install-title)。
- **应用更新**。1.2.0 检查稳定版更新。加入公测需从 GitHub 安装公测 APK，之后可在应用内接收后续公测版。Google Play 保留 1.x 系列，并负责其分发版本的更新。
- **系统要求**。Android 9.0 及以上，严格 USB 输出需要兼容的 USB 设备。Android 8.0 和 8.1 可使用 [1.0.0-beta.3](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v1.0.0-beta.3)。

GitHub 和 Google Play 版使用同一应用签名密钥。可使用 `apksigner verify --print-certs` 核对证书。

`74:3E:96:FC:B7:1D:C5:81:88:49:68:19:A0:01:A2:7C:D8:8D:90:91:62:C5:AE:92:9C:87:BF:A2:9A:B8:62:93`

## 试用与计划

1.x 和 2.0 公测版的全部功能均可免费使用。曲库、播放、系统输出和链路功能始终免费。2.0.0 正式版将为严格 USB 输出等高级功能提供 7 天免费试用，从首次使用时开始计算，之后可一次性购买解锁。应用无订阅和广告。

2.0.0 计划扩大 USB DAC 测试范围，并通过外部设备进行逐样本测量，形成首条输出验证记录。进展见[已知问题与计划](https://github.com/Sumire-no-kai/Vesqen/issues/163)和[里程碑](https://github.com/Sumire-no-kai/Vesqen/milestones)。

## 隐私

从 2.0 公测版起，GitHub 版可选择扫描共享存储空间，查找音乐及相关封面和歌词。Android 10 可单独添加音乐文件夹。此功能默认关闭，扫描结果只保存在设备上。权限和关闭方式见[隐私政策](docs/PRIVACY_POLICY.zh-CN.md)。

播放和曲库从不使用网络，曲库、歌单和播放次数均保存在应用的私有存储中，仅存在于你的手机上。自 1.0.0-beta.2 起，应用会在以下三种情况下使用网络，每一项均可关闭：每天最多一次、不包含任何标识符的使用统计（在欧盟、欧洲经济区、英国、中国大陆和韩国，仅在你同意后发送）；你自行选择上传的设备报告；以及 GitHub 版的更新检查。[隐私政策](https://vesqen.sumirenokai.com/zh/privacy/)（[English](https://vesqen.sumirenokai.com/privacy/)）列明了每一项发送的内容和保留期限，在应用的“设置 → 隐私政策”中也可查看。

## 已知限制

- **稳定版 1.2.0**。严格 USB 输出依赖 Android 官方 bit-perfect 通路，许多手机未提供该通路。格式、播放和曲库的限制见 [1.2.0 发布说明](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v1.2.0)。
- **公测版 2.0.0-beta.1**。自有 USB 输出已在运行 Android 15 的 iQOO 9 和 JBL Flip 7 USB 扬声器组合上测试，UAC2 和异步 DAC 的实机测试仍待补充。DSD 会转换为 PCM 播放，Android 10 暂不支持「扫描整个存储空间」。详情见[公测版发布说明](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1#中文)。
- **输出验证**。目前没有任何手机与 DAC 的组合取得外部 bit-perfect 验证记录。手机会为蓝牙传输重新编码音频。

两个发布渠道的详细情况见官网[已知问题与计划](https://vesqen.sumirenokai.com/zh/status/)。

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
