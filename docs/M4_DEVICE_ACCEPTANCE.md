# M4 验证矩阵与设备验收

本文件落实 [PRD M4](PRD.md) 的设备、证据、稳定性、性能和界面门禁。代码编译、单元测试、Android instrumentation 源码编译、`BIT-PERFECT ACTIVE`、DAC 屏幕采样率、听感或模拟录音都不能单独证明 `BIT-PERFECT VERIFIED`。

## 证据状态与不可变身份

每条组合记录只使用以下结果之一：`VERIFIED`、`FAILED`、`NOT_TESTED`、`MISSING_DEVICE`、`DEFERRED`。失败记录不删除或改写为通过；重新测试生成新的稳定 record id。

每次记录必须包含：应用版本名/code、已安装 base APK SHA-256、手机 manufacturer/model、Android API、ROM fingerprint SHA-256、DAC VID/PID/名称/USB descriptor version、源和 sink 的采样率/声道/PCM encoding、测试向量 SHA-256、时间、方法、采样信号点和证据位置。APK、ROM、DAC descriptor、源格式或 sink 格式任一变化，都必须重新判定，不能继承旧结果。

应用只接受由内置公钥明确标识的独立、版本化 verification issuer 签署的离线 registry；issuer 不得复用 Android APK 更新签名。envelope schema v2 必须携带稳定 `keyId`，未知 key、旧 keyless envelope 和错误签名均拒绝。导入不是 VERIFIED 开关：仅在严格 USB 状态为 `ACTIVE`、唯一物理 USB Audio Class 设备可识别且所有字段精确匹配时，播放器、Chain 与遥测才显示 `VERIFIED`。字段重复、未知字段、超出 256 KiB、组合不匹配和非 ACTIVE 状态同样 fail closed。诊断可导出稳定 record id、方法和测试向量哈希；证据位置按文本隐私策略脱敏。

## 记录准备与签名

1. 从 [payload 模板](m4/verification-payload.template.json) 复制到私有 QA 目录；不要把真实 ROM、签名材料或未审阅证据提交到仓库。
2. 生成合法的确定性 PCM 测试向量：

   ```powershell
   <python> tools/generate_m4_test_vectors.py --output <new-private-directory>
   ```

   数字采集完成后，在记录了两个显式对齐 frame offset 的前提下逐字节比较：

   ```powershell
   <python> tools/compare_m4_pcm.py --expected <vector.wav> --captured <digital-capture.wav> --expected-start-frame <n> --captured-start-frame <n> --frames <n> --output <new-result.json>
   ```

3. 填写组合记录，再校验并生成不可变 canonical payload：

   ```powershell
   <python> tools/m4_verification.py prepare --source <records.json> --output <new-payload.json>
   ```

4. 使用仓库外保存的专用 verification issuer 私钥签名；不得使用 APK 更新私钥。`keyId` 必须与应用内固定的公钥条目一致。密码只从 `VESQEN_KEYSTORE_PASSWORD` 与可选的 `VESQEN_KEY_PASSWORD` 环境变量读取，不能写进命令、仓库或日志：

   ```powershell
   java tools/M4VerificationSigner.java sign <payload.json> <issuer-keystore> <JKS-or-PKCS12> <alias> <key-id> <new-registry.json> --no-overwrite true
   ```

5. `tools/m4_verification.py inspect` 只检查 v2 envelope、`keyId`、Base64 和 payload 结构，并明确报告 `signatureCryptographicallyVerified=false`；密码学验签由 signer 自检和应用导入执行。v1 keyless registry 必须使用专用 issuer 重新签发，不能原样迁移。

首个 issuer 的稳定身份是 `vesqen.output_verification.2026_01`；固定 SPKI SHA-256 为 `35619e5cc562b23282aa5bce0aa4e6ba6221e40b97522d96d91ea5c07daf0db4`，当前自签证书 SHA-256 为 `649b405d38d2620a1f69733c2091bbae0917a3c615db72e4ca696d9c25b1149b`。迁移开发机时，只通过受控加密介质复制 PKCS12，并在目标机单独导入密码；迁移后重新核对两项指纹。私钥、PKCS12、密码和解密后的临时文件都不能进入 Git 或普通云同步。密钥轮换应新增 `keyId` 与公钥，并在仍需读取旧 registry 时保留旧公钥。

测试向量是整数算法合成的双声道 PCM，不含第三方录音，manifest 标为 CC0-1.0 并记录每个 WAV 的哈希、采样率、位深、声道、时长和字节数。数字采集必须位于能证明 Android 到 DAC 之间 PCM 的信号点，记录采集设备/固件/时钟/线缆与逐样本比较命令；模拟输出录音只能作为模拟链路观察，不能升级为数字 bit-perfect 证据。

## 当前矩阵（2026-09-08）

| 组合/门禁 | 状态 | 当前证据与关闭条件 |
| --- | --- | --- |
| Honor STF-AL00 / Android 9 / API 28 / 普通系统输出 | `PARTIAL_PASS` | 候选 APK 身份、签名 registry 存储/拒绝、55 项 UI、普通扬声器短流程、100 次 Chain 生命周期和数据保留已通过；Debug 启动/体积基线已采集。不具备 API 34 mixer，不能进入严格 USB 或 VERIFIED。详见下方执行记录。 |
| iQOO V2171A / Android 15 / API 35 / 无 DAC | `PARTIAL_PASS` | 最终候选的 registry/cache 3 项、无 DAC 严格模式 8 轮 fail-closed、55 个不同 UI 用例、100 次 Chain 生命周期、Profile 启动基线和覆盖安装数据保留已有证据；因没有 DAC，不能证明严格 USB `ACTIVE` 或 `VERIFIED`。详见下方执行记录。 |
| Android 14+ 手机 A × DAC A/B | `MISSING_DEVICE` | 需要真实 UAC 设备、支持/不支持格式、设置/读回/route、拔插与失败清理。 |
| Android 14+ 手机 B × DAC A/B | `MISSING_DEVICE` | 第二台现代手机不得由 Honor API 28 或模拟器替代。 |
| 至少一条外部数字逐样本组合 | `MISSING_DEVICE` | 需要有效签名记录并在精确组合上实际显示 VERIFIED。 |
| 8 h 普通播放 | `PASS`（Honor，有线耳机，亮屏） | 2026-10-09 跑满 8 小时，见下方执行记录。扬声器音量为 0 时，Honor 会冻结后台播放，见同一记录。 |
| 3×15 min 采样对比、30 min 诊断录制 | `PASS`（Honor） | 2026-10-10，见下方执行记录。 |
| 关屏长时播放、2 h 24/96 | `PASS`（iQOO，关屏，扬声器 1/15） | 2026-10-19 有效 4 小时 12 分钟，其中 3 小时 13 分钟用电池。所有者 2026-10-20 决定不再重跑 8 小时，按通过记。见下方执行记录。 |
| 8 h 严格播放 | `DEFERRED` | 需要真实 DAC。 |
| 来电中断 | `PASS`（模拟器，Android 16） | 2026-10-20 用模拟器的来电模拟测了三种情况，见下方执行记录。真机上没有拨打。 |
| 拔耳机（3.5 mm） | `PASS` | 所有者在 Honor 上实际拔过，播放暂停；2026-10-22 在模拟器上用系统广播复测，见下方执行记录。 |
| Bluetooth 断连 / OEM 中断矩阵 | 蓝牙断连 `PASS`（iQOO，WF-1000XM4）；OEM 矩阵 `DEFERRED` | 2026-10-23 耳机放回充电盒、关掉手机蓝牙两种断开，Vesqen 都先暂停、扬声器不出声；暂停时耳机连回来，保持暂停。见下方执行记录。同一次测试发现链路页的系统路由不随断连更新（#155）。OEM 矩阵暂缓。 |
| Library 根因修复与 Honor/iQOO A/B | 开放的 M3-R1 | M4 性能采集不关闭 M3 的业务根因和修复门禁。 |

## 短时稳定性与性能步骤

- 保留数据覆盖安装 app/test APK；测试前备份应用数据库和偏好，不卸载、不清数据、不修改手机音乐文件。
- 先执行签名 registry 的有效签名、错误签名不替换、重载持久化与 exact match instrumentation；旧 Android 必须覆盖实际运行，不以 compileSdk 推断兼容。
- 执行现有 `SpeakerPlaybackDeviceTest.playbackSwitchSeekPauseAndObserverRelease` 与 `SpeakerChainLifecycleDeviceTest.chainNavigationAndRecordingLifecycle`。它们覆盖切歌/seek/暂停、短诊断、100 次观察者或 Chain 生命周期、前后台和旋转；不替代长时或 USB 外设测试。
- 使用 `tools/collect_m4_baseline.py` 收集 3–20 次冷启动、APK 哈希/体积、meminfo、gfxinfo、CPU、battery 和 thermal 原始快照。Debug 必须显式 `--allow-debuggable` 且只能标为比较结果。
- Library/Chain 滑动分别使用 `tools/measure_library_scroll.py`，固定 APK、数据、刷新率、播放状态、温度与实际 XML viewport，每项至少三轮；报告所有轮次而非最好一轮。
- 手动覆盖 EN/ZH、320/360 dp、短横屏、1.0/1.3/1.5/2.0 字体、深浅主题、减少动效和完整 TalkBack 语音遍历。语义树通过不能单独宣布 TalkBack 体验通过。

## 最终关闭条件

- 本文所有 `MISSING_DEVICE`、关键 `NOT_TESTED` 与非用户明确暂缓项关闭；至少一条精确组合拥有有效外部数字证据和签名 registry，并由候选 APK 实际解析为 VERIFIED。
- 严格模式所有失败路径无错误 ACTIVE/VERIFIED，设备或 route 变化立即撤销；普通输出恢复必须由用户选择。
- M3-R1、M3 USB/旧系统/资源门禁和相关 M2 开放项逐项关闭或明确列为公开 Beta 限制，不通过更换里程碑名称消失。
- 最终候选的 unit/lint/Debug/Profile/Release/instrumentation compile、适用设备 runner、升级/数据保留、CI、签名与 APK 身份分别记录；合并和发布是独立状态。

## 执行记录

在最终候选产生后追加，不回写或删除早期失败：commit、版本、app/test APK 哈希、设备/ROM、runner 原文目录、通过/失败/跳过、人工步骤、用户数据恢复和仍开放风险。

### 2026-09-08 · Honor 旧系统候选

- 候选版本为 `0.4.0-beta.1` / versionCode `9`，核心提交为 `a555597`。最终本地与设备已安装 app APK 的 SHA-256 均为 `f5229e5c1fdf1123bd92d59e97f9192fabe1ca78d806b893de751f6aa8805715`；test APK 均为 `bd21f6541a15a2e152f5ca5cd46890685545fd93bcf4485cfc26277ff319581c`。设备是 HUAWEI/Honor `STF-AL00`、Android 9 / API 28，ROM fingerprint 仅以 SHA-256 `e93b23fb23b15a31bdeb39cd117aae98071e51358301f1af7d5c81862bbec436` 记录。
- registry 首轮 2 项在 API 28 因 `InputStream.readNBytes` 不存在而失败；原始失败保留在私有 `verification-repository.txt`。改为有界兼容读取后，独立 2/2 通过；随后包含有效签名、错误签名不替换、Settings 导入 fail-closed 和 150% 英文 Playback progress 的最终定向批次 4/4 通过。
- 最终 UI runner 55/55 通过；其中 About 首轮因新增设置行后入口位于视口外、VERIFIED 展示首轮因 Chain 摘要位于视口外而失败。测试改为执行真实滚动后分别定向复测通过，完整 55 项再跑通过，没有删减产品断言。最终 app 上的 registry/运行身份缓存 3/3、普通扬声器切歌/seek/暂停/观察者释放 1/1 通过；较早同功能候选上的 Chain 100 次进出、诊断、前后台、旋转、隐私和释放 1/1 通过。
- 一次把整个扬声器测试类误加入组合 runner，UI 55 项完成后进入首个 sampling soak 时被立即中断；该批次没有 `result.json`，不计整套通过，也没有继续执行用户暂缓的长时测试。随后独立 UI 55/55 和明确方法级扬声器短测 1/1 通过，原始中断目录保留。
- Debug 基线明确不是 Release 验收：采集时 app APK 哈希为 `7d5c3a8a...`，并非上面的最终 `f5229e5c...`；两者体积均为 24,721,095 bytes，小于 PRD 的 30 MB 预算。5 次 `ThisTime` 为 4299/4304/4291/4310/4380 ms，中位数 4304 ms。`TotalTime` 首次受系统恢复影响为 51489 ms，其余为 4304/4291/4310/4380 ms，中位数 4310 ms；不能丢弃首轮原始值后宣称全为约 4.3 秒。CPU、内存、gfx、battery 与 thermal 原始输出均保留，thermal 在该 ROM 上为空。Honor 上最终 APK 的 Release/Profile 性能基线仍须另采。
- 覆盖安装前后逻辑用户数据一致：40 首曲目、1 个来源、0 个歌单/条目；排除扫描瞬态 `seen_epoch` 后曲目字段摘要一致，来源身份/授权摘要一致。测试清空的播放队列偏好已从测试前备份精确恢复，最终 XML SHA-256 为 `92b21d976f0c1944fbd83307b2204d5eba84cd53877e3d818f7b6a7212f9b302`。设备端仅清理本轮明确创建的 `speaker-acceptance` 和两个 WAV；可从主机归档 `speaker-acceptance-device.tar` 恢复，用户音乐未改动。
- 以上 runner、备份和原始指标位于未提交的 `build/qa/m4-honor-20260908`。它们证明当前候选的 Honor/API 28 普通输出与软件路径，不证明 API 34 严格 USB、真实 DAC、外部数字逐样本、Release 性能、长时稳定性或完整 M4 验收。

### 2026-09-08 · 最终本地软件门禁

- JDK 21 下 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleProfile :app:assembleRelease :app:assembleDebugAndroidTest` 通过：199 项 JVM 测试，0 failure/error/skip；Lint 0 error / 21 warning；182 个 Gradle 任务成功。
- 最终产物：Debug `f5229e5c1fdf1123bd92d59e97f9192fabe1ca78d806b893de751f6aa8805715`（24,721,095 bytes），Profile `140ecec5ade2b0b92036d052222f41c196fdc09ccacc423d438410ea207ebe0f`（15,963,112 bytes），unsigned Release `82e185ab1bf59ad92a59cc68fced8015b9691f8ad71b2b539f54a56aaffc237b`（15,954,892 bytes），test APK `bd21f6541a15a2e152f5ca5cd46890685545fd93bcf4485cfc26277ff319581c`（1,329,991 bytes）。unsigned Release 只证明构建，不是发布签名候选。
- Python 工具回归 13/13 通过；使用临时 RSA/PKCS12 key 完成 payload prepare、Java signer 自检与 registry inspect 冒烟。`inspect` 按设计只报告结构与 `signatureCryptographicallyVerified=false`，不冒充应用端验签。

### 2026-09-08 · iQOO 现代系统候选

- 设备是 vivo/iQOO `V2171A`、Android 15 / API 35，ROM fingerprint 仅以 SHA-256 `686b0eea4b6d4eb3edc2f73e383c04b3178894e375ae97f8160e0c82fbe5d19e` 记录。最终 Debug app/test APK 的 SHA-256 分别为 `f5229e5c1fdf1123bd92d59e97f9192fabe1ca78d806b893de751f6aa8805715` 与 `bd21f6541a15a2e152f5ca5cd46890685545fd93bcf4485cfc26277ff319581c`，均与本地候选一致。
- registry 与运行身份缓存 3/3 通过。无 DAC 严格模式定向用例 1/1 通过：连续 8 轮均未错误进入 `AVAILABLE`/`ACTIVE`，并且只有用户选择普通系统输出后才恢复播放；这证明 API 35 无外设时 fail closed，不证明真实 USB 路由。
- Chain 生命周期用例 1/1 通过，耗时 79.018 秒，覆盖 100 次进出、前后台、旋转、诊断、隐私和观察者释放。UI 首轮完成 54/55；首例因同 Activity 前台宿主竞争而未取得 Compose hierarchy。该缺失用例随后以独立 `MainActivity` 宿主在相同最终 APK 上 1/1 通过。再次把宿主应用到整套时第二例在断言前触发 vivo `startActivitySync` 后台启动超时，因此保留原失败，不把两批拼成一份全绿 runner；当前证据覆盖 55 个不同 UI 用例，但不存在单次 55/55 报告。
- 最终 Debug 的 5 次冷启动 `TotalTime` 为 1503/1605/1758/1748/1834 ms，中位数 1748 ms，只作可调试包比较。不可调试 Profile APK 哈希为 `140ecec5ade2b0b92036d052222f41c196fdc09ccacc423d438410ea207ebe0f`，5 次冷启动为 370/414/427/457/462 ms，中位数 427 ms、范围 370–462 ms；启动、APK 体积和资源快照不替代 Library/Chain 滑动、长时功耗或 Release 签名验收。
- 覆盖安装与测试前有 112 首曲目、1 个来源、0 个歌单/条目。测试前后排除扫描瞬态的曲目用户字段、来源身份/授权、歌单和条目摘要分别保持一致；最终又从有效 Debug 备份精确恢复。重新导出的 31 个私有文件逐文件 SHA-256 与测试前 31/31 一致，播放状态 XML 恢复为 `f9bf8cacb5ad2c76af909249a1ca8d3ee364026945df161fe3c099409ee8d13e`。两次因旧 Profile 不可调试而只包含 `run-as` 错误文本的 61-byte 文件明确判为无效备份，未用于恢复。
- 原始 runner、基线、有效备份与逐文件核对位于未提交的 `build/qa/m4-iqoo-20260908`。设备最终保留 `0.4.0-beta.1` / `9` Debug 包、应用进程停止且用户数据精确恢复；未修改用户音乐。没有连接 DAC，故真实 mixer attributes、AudioTrack USB route、拔插、外部数字逐样本和 `VERIFIED` 继续为硬件门禁。

### 2026-09-09 · 大字体动态证据布局复测

- M4 UI follow-up 在 Honor API 28 与 iQOO API 35 的字体比例 1.3 上复现了 Chain 核心证据列不等高：右列 `实测 · 未验证 · N 秒前` 会换行，且秒数变化可能动态改变卡片高度。根因是 1.3 仍走双列布局，并且 OEM 非线性字体缩放可能略低于名义值。提交 `24c5279` 将大字体边界留出 OEM 容差，统一核心事实、选择器、展开控件和指标值的堆叠规则，并让堆叠后的证据行占满可用宽度；没有截断置信度、验证状态或观测时间。
- 新增的 360 dp / 字体 1.3 / 120 秒证据年龄回归先以 `overflowWidth=true` 失败，修复后在 Honor 通过；随后 8 个定向 Chain 布局用例全部通过，覆盖 320/480 dp、字体 1.3/1.5/2.0、600 dp 指标列和 840 dp 高级布局。iQOO 上的 runner 再次受 vivo 前台 Activity 启动限制停滞，本次不计为 instrumentation 通过；改用真实应用、UI hierarchy 与截图人工复测。证据年龄从两位数进入三位数后，两个 AudioTrack 证据行仍分别保持 `[120,1475][960,1525]` 与 `[120,1706][960,1756]`，单行内容完整且卡片未跳高。
- 本地 199 项 JVM 测试通过，Lint 为 0 error / 21 个既有 warning，Debug 与 instrumentation APK 编译通过；PR CI 的 Debug/test、Profile、Release 均通过。系统栏颜色、默认字体动态年龄和已完成的 M4 矩阵不重复执行。复测结束后两台设备均恢复字体比例 1.0、浅色模式并停止应用；iQOO 31/31、Honor 4/4 个备份文件逐文件 SHA-256 匹配。长时播放、真实 DAC、外部数字逐样本和 `VERIFIED` 仍按上表保持开放或暂缓。

### 2026-09-10 · Library/Chain 修复的双机功能回归与受限 Beta 决定

- PR #27 已将 `ac64438` 合并为 `738da97`；修复 Library 跨页面/内部层级的滚动位置保存、集合消失时的状态冲突、Chain 数值位数变化导致换行。最终本地 unit/lint/Debug/androidTest 构建通过，PR CI 的 Debug/tests、Profile、Release 通过。
- 同一 Debug app APK SHA-256 为 `c14f91fe8dce10fd81a64a6d6f456e561c8ee558db7027efecd8263277a11ee5`，test APK 为 `5a1c93ba005c05e55ee7aeca826d42fef01647c0a81d1a3c42419779fb8486bf`。本轮补验前核对主机产物和两机安装 app 的 SHA-256，一致；Honor 安装 test 的 SHA-256 也与主机一致。
- iQOO Android 15 的最终独立 runner 为 6/6，通过记录沿用 `build/qa/ui-fix-20260910/final-targeted-after-review/`，本轮未重复执行。更早因 vivo 前台宿主确认而中断的批次不计通过。
- Honor STF-AL00 / Android 9 本轮接入时未安装 Vesqen，使用上述产物新装 app/test，没有卸载或清理任何用户应用；同样 6 项 runner 单批 6/6，0 失败/跳过，instrumentation 时间 17.052 秒。覆盖全部歌曲与喜欢独立位置、Settings 往返、集合消失与缩短后的索引夹紧，以及 360 dp RAW、600 dp RAW/AUTO 的核心和高级数值完整性/固定高度。原始记录在 `build/qa/limited-beta-20260910/honor-ui/`，测试后停止 Vesqen 进程。
- 上述是同一修复 APK 的双机功能证据；没有重跑快滑性能 A/B、长时、真实 USB、Release 签名或完整无障碍矩阵，不关闭这些门禁。
- 用户确认受限 Beta 发布到 GitHub Releases 和 Google Play 测试渠道，第二款 DAC 缺失公开列限，不再阻挡本次受限 Beta；真实 iQOO + JBL Flip 7 USB 短测仍待执行。长期发布密钥留到最后创建，尚未执行签名、tag、Release 发布或 Play 上传。

### 2026-09-16 · 发版候选详细复审与最终软件回归

- 本轮详细复审修复严格输出 PCM 闸门、Controller 断连后的证明撤销、MediaSession 命令能力、MediaStore 多卷身份迁移与歧义隔离、完整扫描清理边界、SAF provider 错误、播放历史整库刷新、播放列表 1+N 查询以及无关 Now 转场。完整发现和保留的架构债务见 [架构审查](ARCHITECTURE_REVIEW.md)。
- 本地完整软件门禁为 230 项 JVM tests 全部通过、Lint 0 errors / 26 warnings，Debug、Profile、未签名 Release 与 instrumentation APK 构建完成；Python 工具测试 13/13。本机构建使用 Oracle JDK 25.0.4.1；推送 `c6dd340` 后，GitHub Actions [Android CI #35057717601](https://github.com/Sumire-no-kai/Vesqen/actions/runs/35057717601) 在 Temurin JDK 21 下通过证据工具、unit/lint/Debug/test APK、Profile 和 Release，JDK 21 门禁独立关闭。
- iQOO V2171A / Android 15 上，曲库存储与迁移 11/11 通过，三个输出／断连 UI 用例通过，严格失败提示在 vivo 销毁 Activity 的合批失败后独立 1/1 通过。测试 APK 签名不一致时只替换 test 包，主应用未卸载或清数据；最终移除 test 包并恢复不可调试 Profile，设备与本地 Profile SHA-256 均为 `ac6a3ad2678279ac838e88e734b62ad09d9b20ab24bcab8eeb8de9279eb12177`。
- 这形成已推送且远端 CI 通过的软件冻结候选，但没有连接真实 DAC，不关闭严格路由／拔插、外部逐样本 VERIFIED、发布签名与同签名升级、完整 TalkBack／适配、长时矩阵或 M3-R1 双机性能门禁；没有创建 tag、Release 或商店产物。

### 2026-10-01 · beta.1 CI 签名 APK 的安装与同签名更新

对应 #42 的最后两项。

- 候选：[GitHub APK release #36811359590](https://github.com/Sumire-no-kai/Vesqen/actions/runs/36811359590)，工作流提交 `d9e20b6`，源码为 `release/1.0.0-beta.1` 的 `57daf836ed003e0e0c7c8794d4a4d0c9f083f164`。所有者批准签名后生成草稿 `v1.0.0-beta.1`。草稿里的 `Vesqen-1.0.0-beta.1.apk` 的 SHA-256 为 `5670977b4f68c648dbf46396cf06d3f188ef3993dc438e4da64b25ba79f9b396`，与当天在本机封板签名的 APK 逐字节相同（未签名包 SHA-256 `fd963c0cdf5d18874c97aa9400ff35525fc23414b0cef57d693bdac0ea3a8489`），所以 #42 里记录的 Honor 走查也是在这个文件上做的。
- 本机复核草稿附件：`SHA256SUMS` 一致；apksigner 只有一个签名者，证书 SHA-256 为 `743e96fcb71dc58188496819a001a27cd88d909162c5ae929c87bfa29ab86293`，v2、v3 验证通过；aapt 显示 1.0.0-beta.1 / 10、minSdk 26、9 项权限，没有 INTERNET，不可调试；16 KB 页对齐检查通过。
- iQOO Neo9 V2338A / Android 16（OriginOS 16，PD2338B_A_16.2.13.2）：13:21 先用 adb 全新安装同一字节的本机封板 APK，走查了授权、曲库扫描（108 首，与 MediaStore 中 `is_music=1` 的数量一致）、24 位 / 192 kHz FLAC 播放、正在播放页和曲目详情、链路页（源文件、AudioTrack pcm-float、路由、欠载 0 次），以及严格 USB 在没有 USB 输出设备时停止播放并提示、没有降级，再切回系统输出继续播放。通知栏的暂停、播放、下一首，后台播放 20 秒和媒体键都正常，没有崩溃或 ANR。当时记下的数据：收藏 1 首，该曲播放 2 次，队列 108 首停在第 2 首，输出模式为系统输出。
- 同一台 Neo9 上用 `adb install -r` 安装 CI 草稿 APK。vivo 安全守护只提示“外部来源应用”，确认后继续。更新成功：firstInstallTime 仍是 13:21:04，lastUpdateTime 为 13:51:11，设备上 base.apk 的哈希为 `5670977b…b396`。两项运行时权限保留；收藏、播放次数、队列位置和输出模式全部保留，曲库不需要重新扫描，没有崩溃。
- iQOO V2171A / Android 15：所有者同意后，卸载此前用 debug 密钥签名的 Profile 构建（会清掉它的测试数据），再全新安装 CI 草稿 APK，安全守护同样只提示外部来源。授权、扫描、播放、后台 15 秒、媒体键暂停、继续和下一首、前台通知、链路页（源文件 48 kHz / 16 位，AudioTrack pcm-float）都正常，没有崩溃或 ANR。
- 结论：安装、同签名覆盖更新和数据保留通过，Android 9（Honor）、15、16 都覆盖到了。这是第一个公开版本，所以这次覆盖更新是同一 versionCode（10 → 10）、同一签名的更新，验证的是证书一致时系统允许覆盖、应用数据保留；versionCode 增大的真实升级路径要到 beta.2 才能执行。真实 bit-perfect DAC、外部逐样本 VERIFIED、完整 TalkBack 和长时测试仍未覆盖，作为公开限制。

### 2026-10-09 · Honor 8 小时普通播放（#51）

- 构建：`deviceTest`，本地合并 master `929bd9b`、#106（`fef0ddb`，后台不再每帧重算正在播放页）和 #108（`61eb06d`，只向 Codec2 解码器请求浮点 PCM），合并提交 `271a42d`，APK SHA-256 `693b1f7185ae4f82d22b429062a7657fb259864b37937ac3984df29587789519`。#106 和 #108 都是这次长测前发现的问题，见下文。
- 设备：Honor STF-AL00 / Android 9，插电，屏幕常亮，前台是 Termux 或 SkyLink（另一个测试），Vesqen 在后台。
- 播放内容：曲库 106 首（94 首 FLAC，包括 16/24 位、44.1/48/96 kHz；11 首 MP3；1 首 WAV），列表循环。
- 记录：手机上的脚本每分钟记一次进程、CPU、内存、媒体会话、冻结状态、AudioFlinger 音轨、前台服务、通知、电池和屏幕；每 10 分钟记一次 AudioFlinger 的欠载计数。原始数据在未提交的 `build/qa/long-run/`，里面有曲名，不进仓库。

**结果（有线耳机，媒体音量 3/15）**：15:18 → 23:17，7.98 小时，469 条记录，相邻两条最长相隔 71 秒。

- 全程同一个进程，没有崩溃、重启或 ANR；没有一条记录处于冻结、未播放或音轨不活动状态。
- 换曲 142 次，曲库循环了一圈多，FLAC、MP3、WAV 之间的切换都覆盖到了。
- CPU 平均占一个核心的 12.4%，每小时在 11.4%–13.3% 之间；内存（PSS）每小时的中位数在 196–206 MB 之间，没有增长趋势。
- AudioFlinger 欠载计数 47 次快照全部为 `partial=0 empty=0`；电池温度 33–37 °C。
- 这个进程 12:01 启动后一直没有重启（14:51–15:17 被冻结，见下），到 10-10 08:16 仍在播放。

**扬声器音量为 0 时（同一构建，第 3 轮，12:01 起）**：连续播放 2.8 小时、换曲 47 次后，Honor 的系统冻结器把 Vesqen 放进了冻结组（`freezer.state=FROZEN`）：14:33 冻结 1 分钟后自动恢复，14:51 再次冻结后不再恢复，播放停止。当时屏幕亮着，音频焦点仍在 Vesqen。前一天关屏时，同样在扬声器音量为 0 的情况下约 50 秒就被冻结。插上耳机（媒体音量不为 0）后，第 4 轮跑满 8 小时没有一次冻结，推测是 EMUI 对“后台无声播放”的限制，没有系统日志可以直接证明。正常听歌时音量不为 0，所以不作为发布阻碍；关屏、音量不为 0 时的长时播放还没测。

**长测发现并修复的问题**

- #106：后台播放时主线程一直占一个核心的 30%–50%，原因是正在播放页的切换动画在界面停止后无法结束、每帧重算。修复前后，回归测试在 Honor 上分别为 5/5 失败和 5/5 通过；后台主线程 CPU 从 36% 降到 0.5%–2%。
- #107 / #108：在 Honor 上，只要开始解码 MP3 就会在系统的 ACodec 里崩溃（第一轮长测在 FLAC 24/48 → MP3 处崩溃），原因是向不能输出浮点的 OMX 解码器请求了浮点 PCM。beta.1 带着同样的设置。修复后，原来会崩的五种切换组合各 3/3 通过；iQOO（Android 15）上 24 位 FLAC 仍为浮点输出，MP3 正常。

**仍未覆盖**：严格播放 8 小时（需要真实 DAC）；2 小时 24/96 连续播放；3×15 分钟采样对比和 30 分钟录制；关屏或锁屏、音量不为 0 时的长时播放；蓝牙、有线耳机插拔、来电等中断。

### 2026-10-10 · Honor 采样对比和 30 分钟诊断录制（#51）

- 构建：master `917ebd6` 的 `deviceTest`，app APK SHA-256 `c285ed198268252864851d8e67780add3874b66292d9993a7bf5d1743cc6e730`，test APK `071e5a7126bccf4462e60db4736194ca664b428310b9c4b4a91b648c68a097d9`。应用代码与 8 小时长测的构建相同。
- 设备：Honor STF-AL00 / Android 9，经 USB 供电，有线耳机，屏幕常亮。测试期间用 `--foreground-host` 让测试应用留在前台，避免 Android 9 的系统冻结器冻结没有界面的测试进程。
- 用例：`SpeakerPlaybackDeviceTest#samplingComparisonSoak`（09:31–10:17）和 `#diagnosticRecordingSoak`（10:17–10:48），都是 1/1 通过。两者都循环播放生成的 24 位 / 48 kHz WAV，每 5 秒检查一次仍在播放、没有播放错误。下表的 CPU 是整个测试进程的 CPU 时间，其中包括每 5 秒一次的内存采集。

| 阶段 | 时长 | CPU（一个核心的百分比） | 内存 PSS（开始 / 结束 / 最大） | GC | 遥测样本 | 欠载和错误事件 |
| --- | --- | --- | --- | --- | --- | --- |
| 不采样 | 15.0 min | 12.5% | 197 / 203 / 205 MB | 1 次 | 不采样 | 不采样 |
| 每秒采样 | 15.0 min | 19.2% | 207 / 204 / 211 MB | 9 次，0.8 s | 836 | 0 |
| 每 0.25 秒采样 | 15.0 min | 21.0% | 206 / 208 / 211 MB | 32 次，3.2 s | 3321 | 0 |
| 诊断录制（每秒） | 30.1 min | 23.5% | 182 / 231 / 232 MB | 85 次，16.7 s | 1672 条快照 | 60 个事件，无丢弃 |

- 结束时三个采样阶段都确认没有观察者残留（`activeObservationCount` 回到 0），采样频率也随观察者结束而停止。
- 诊断录制在上限之内：最多 1800 条快照、4096 个事件，实际 1672 条快照、60 个事件，丢弃 0、事件序号缺口 0。导出的报告通过了私有内容检查（不含 `VESQEN_QA_PRIVATE`、`file://` 和缓存路径）。
- 观察：录制期间内存随保存的快照一起增长（5 分钟 208 MB，30 分钟 231 MB），在快照上限内有界。30 分钟录制导出的 JSON 约 50 MB，作为邮件附件偏大，以后可以考虑压缩格式。

### 2026-10-12 · beta.2 CI 签名 APK 从 beta.1 升级

- 候选：[GitHub APK release #38213613584](https://github.com/Sumire-no-kai/Vesqen/actions/runs/38213613584)，源码和工作流都是 `master` 的 `76781ec82e3605891e0af20d08500005756d9a07`，所有者批准签名后生成草稿 `v1.0.0-beta.2`。`Vesqen-1.0.0-beta.2.apk` 的 SHA-256 为 `36954f80d0bfa94fe1bddd00fe43700d875affa36a1e8ba54c25ecc6908e70a0`（未签名包 `02c8e784…ef12`）。同一次运行产出的未签名 Play 版 AAB（`unsigned-play-bundle`）SHA-256 为 `b89f24e63f8891cc2bf697c68fd4f8fb03c1d6e3b7ec3672ac9526e865043521`。
- 本机复核草稿附件：`SHA256SUMS` 和 `release-manifest.json` 一致；apksigner 只有一个签名者，证书 SHA-256 为 `743e96fc…6293`，v2、v3 验证通过；aapt 显示 1.0.0-beta.2 / 11，带 `INTERNET` 和 `REQUEST_INSTALL_PACKAGES`（GitHub 版）。Play 版 AAB 的 Manifest 里没有 `REQUEST_INSTALL_PACKAGES` 和更新安装界面。两个构建都配置了线上统计地址。
- Honor STF-AL00 / Android 9：设备上原有 10-01 安装的正式 beta.1（base.apk 哈希 `5670977b…b396`）。升级前收藏 1 首（05. 前前前世），播放到 3:09 后暂停，输出模式为系统输出。用 `adb install -r` 安装草稿 APK：versionCode 10 → 11，firstInstallTime 仍是 2026-10-01 12:18:56，设备上 base.apk 哈希为 `36954f80…e70a0`。首次打开显示使用统计说明（征求同意的地区），选了"不发送"，避免验收数据进入线上统计。新界面下曲库完整，收藏 1 首保留，队列（第 93 / 106 首）和进度 3:09 保留，`<unknown>` 显示为"未知艺术家"（#32）。从 3:09 继续播放到 3:18，前台服务正常，暂停正常；链路页、设置里的"更新"组和"使用统计：关"都正常。
- iQOO V2171A / Android 15：设备上原来没有正式包，先安装 GitHub 上公开的 beta.1（哈希 `5670977b…b396`），授予音乐和通知权限，扫描出 112 首（与 MediaStore 中 `is_music=1` 的数量一致）。播放"ありがとう、神様"并收藏，暂停在 0:18。安装草稿 APK 时，vivo 安全守护只提示"外部来源应用"。升级成功：versionCode 10 → 11，firstInstallTime 不变（18:42:41），base.apk 哈希为 `36954f80…e70a0`，两项运行时权限保留。同样选"不发送"。收藏 1 首、队列（第 97 / 112 首）和进度 0:18 保留，不需要重新扫描；继续播放、前台服务、媒体键暂停正常，链路页显示源文件 FLAC 192 kHz。
- 两台手机在升级之后都没有崩溃记录；唯一一次进程退出是安装更新本身（`PACKAGE UPDATED`）。
- 没有覆盖：官网的 `updates/beta.json` 要在发布后才上线，所以这次没有验证应用内检查更新能否拿到线上版本文件。应用内的下载、核对、安装流程已在 #68 中用本地文件验证（2026-10-10），发布后再补查一次"检查更新"。#72 蓝牙和扬声器各播一首仍未做。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过，覆盖 Android 9 和 15。

### 2026-10-14 · beta.3 CI 签名 APK 从 beta.2 升级

> 2026-10-15 作废：本节的候选 `0c77c95`（APK `83d0b86a…546b`）在代码审查后撤下，草稿已删除，发布的是下面 2026-10-16 一节的重新签名版本。本节的设备观察（包括耳机键恢复的结论）仍然有效。

- 候选：[GitHub APK release #38484502335](https://github.com/Sumire-no-kai/Vesqen/actions/runs/38484502335)，源码和工作流都是 `master` 的 `0c77c9533d42db07e2dd854bafdb831867f31c0c`，所有者批准签名后生成草稿 `v1.0.0-beta.3`。`Vesqen-1.0.0-beta.3.apk` 的 SHA-256 为 `83d0b86a3f15c63a7256aa7d3b581bd5487125a03b88313fee227cb55bcd546b`（未签名包 `f1c22eb0…365b`）。同一次运行产出的未签名 Play 版 AAB（`unsigned-play-bundle`）SHA-256 为 `f0beb7aed8556ec420b6f33fd01137850af6d407ca4a656ddba5fc07c36695b1`。R8 映射（`release-mapping`）里 GitHub 版 `mapping.txt` 为 `68eaf405…2080`，Play 版为 `577ea576…8b3c`。
- 本机复核草稿附件：`SHA256SUMS` 和 `release-manifest.json` 一致；apksigner 只有一个签名者，证书 SHA-256 为 `743e96fc…6293`，v2、v3 验证通过，zipalign 通过；aapt 显示 1.0.0-beta.3 / 12，带 `INTERNET` 和 `REQUEST_INSTALL_PACKAGES`（GitHub 版），激活链接只接受 `vesqen-api.sumirenokai.com`。Play 版 AAB 的 Manifest 里没有 `REQUEST_INSTALL_PACKAGES`、更新安装界面和激活链接。
- Honor STF-AL00 / Android 9（无线 adb）：设备上原有 GitHub 版 beta.2（base.apk 哈希 `36954f80…e70a0`，升级前备份到 `build/qa/device-backups/`）。升级前第 93 / 106 首“05. 前前前世”暂停在 3:17，已收藏，输出为系统输出。用 `adb install -r` 安装草稿 APK：versionCode 11 → 12，firstInstallTime 仍是 2026-10-01 12:18:56，设备上 base.apk 哈希为 `83d0b86a…546b`。打开后没有再显示使用统计说明（beta.2 时已回答），也没有崩溃提示；曲库完整，队列、进度 3:17 和收藏保留。从 3:17 继续播放到 3:23，前台服务正常，暂停正常。设置“播放输出”卡片里的“高级功能”一行显示“2.0 前免费”，点进去是 2.0 之前免费的说明，没有激活码入口（发布版在收费开关打开前不显示）。
- 崩溃提示（#113）：`adb shell am crash` 之后重新打开，出现“Vesqen 上次意外退出了”。“查看并发送”打开设备报告，默认勾选“最近的错误”和“崩溃记录”。预览里的崩溃记录只有 `android.app.RemoteServiceException` 和各帧的类名、方法、行号，没有异常消息和文件路径；Android 9 没有系统退出记录（`UNSUPPORTED_ANDROID_VERSION`）。没有上传。
- 耳机键恢复（#52）在这台 Honor 上不成立。Vesqen 播放时是系统的媒体按键会话，但系统没有记住它（`Last MediaButtonReceiver: null`），保存下来的按键接收者一直是网易云音乐。用 `am kill` 结束 Vesqen 后，`input keyevent 87`（下一首）被系统发给网易云并把它拉起，网易云没有播放，随后结束了它的进程。从最近任务划掉 Vesqen 后，记住的仍是网易云，所以没有再发播放键。Media3 1.11 在 Android 12 以下运行时把按键交给播放服务，只有会话正常释放时才换成 #52 的广播接收器；这台手机上两种情况都没有让系统记住 Vesqen。
- 界面测试：iQOO V2171A / Android 15 上的“Vesqen Test”（`.devicetest`，由 `0c77c95` 构建，app/test APK SHA-256 为 `a3bae9a4…b06f` / `eeee0d77…401a`）。`VesqenAppTest` 新增和改动的 15 项全部通过：崩溃提示 4 项、严格 USB 首次说明和试用结束 2 项、激活码 1 项、使用统计说明 3 项、空曲库 2 项、扫描后停在顶部 1 项、大字号设备报告按钮 2 项。`PlaybackResumptionDeviceTest` 1 项通过。vivo 的外部来源确认要在手机上点“继续安装”；点过之后包已装好，但 adb 和 Gradle 的安装命令一直不返回（`ShellCommandUnresponsiveException`），所以改为核对设备上的 APK 哈希后直接运行 `am instrument`。fast_freezer 冻结过一次测试进程，按 `build/qa/run-vivo.sh` 的办法把 `ComponentActivity` 拉到前台。
- 耳机键恢复（#52）在 iQOO 上也不成立（2026-10-15，“Vesqen Test”，所有者同意先停掉当时占着媒体按键会话的 `com.phoenix.read`）。从曲库点歌播放后，系统记住的按键接收者是 Media3 的 `MediaButtonReceiver`（`Last MediaButtonReceiver` 显示这个组件）。暂停、回到桌面，用 `run-as … kill -9` 结束进程后：
  - `input keyevent 87`（下一首）没有发给 Vesqen，而是被 vivo 的 `com.vivo.media.FeatureService.handleMediaButtonEventTransfer` 转给网易云音乐。网易云被拉起并开始播放，大约 13 秒后用 `am force-stop` 停掉；从这以后，系统记住的接收者变成了网易云。
  - 重新从界面播放、暂停、结束进程，记住的接收者又回到 Vesqen 后，`input keyevent 126` 和 `cmd media_session dispatch play` 都没有唤起 Vesqen，也没有唤起别的应用。
  - 广播记录里只有发给网易云的两条 `MEDIA_BUTTON`，系统一次也没有把按键广播发给 Vesqen 的接收器。所以在这台 vivo 上，按键怎么分发由 vivo 自己决定，不看 Android 记住的接收者。
  - 杀掉进程后，系统安排 1 秒后重启 `PlaybackService`（`am_schedule_service_restart`），但进程没有起来。
- 原因（2026-10-15，[#129](https://github.com/Sumire-no-kai/Vesqen/issues/129)）：两台手机都只给系统内置名单里的应用分发媒体按键。
  - iQOO：vivo 另存一份 `vivo_media_button_receiver`，只记 `vivo_audio_policy_media_session_applist` 里的应用（网易云、i音乐、Spotify 等）。i音乐一播放两份记录都换成它；Vesqen 播放时只有 Android 的记录变。
  - Honor：EMUI `third_app_filter.xml` 的 `mediasession` 名单（华为音乐、网易云、Spotify 等）。华为音乐播放本地歌曲时记录立刻换成它；Vesqen 播放时不变。
  - 实验包给 Vesqen 的会话补上和这些应用相同的广播 PendingIntent 接收器，两台手机的记录仍然不变，所以与接收器类型无关。实验应用已卸载，iQOO 的 Vesqen Test 已换回上面的 beta.3 测试包。两台手机记住的应用现在分别是 i音乐和华为音乐（原来都是网易云）。
- 没有覆盖：其他厂商和原生 Android 上的耳机键恢复；连接蓝牙和重启时保持安静；没有 DAC 时的严格 USB；应用内更新器，要等发布和官网 `updates/beta.json` 上线后再测。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 9）。耳机键恢复在两台测试机上都不成立，beta.3 的发布说明不把它列为新功能，只写进已知限制。

### 2026-10-16 · beta.3 重新签名的 APK 从 beta.2 升级

- 候选：代码审查修复（PR #130）合并后，在 `master` 的 `f48fece4d0d0c7f743299c880f00b66e0806fc0d` 上手动运行 [GitHub APK release #38726792266](https://github.com/Sumire-no-kai/Vesqen/actions/runs/38726792266)，所有者批准签名后生成新草稿 `v1.0.0-beta.3`（之前 `0c77c95` 的草稿已删除，没有公开过，也没有留下标签）。`Vesqen-1.0.0-beta.3.apk` 的 SHA-256 为 `ffb512f6bb01e2c2819752a9d60f93adc507fb29aaa7d815ac331263ab01ee86`（未签名包 `6da46ab2…ae0a`）。同一次运行产出的未签名 Play 版 AAB 为 `2c4715a6ffe0a4bb90f54006dc503c10165846dc70aea0c5f7f2850bba7c2c9d`；R8 映射里 GitHub 版 `mapping.txt` 为 `f6a41d0b…5408`，Play 版为 `9bad8480…7763`。
- 本机复核草稿附件：`SHA256SUMS` 和 `release-manifest.json` 一致；apksigner 只有一个签名者，证书 SHA-256 为 `743e96fc…6293`，v2、v3 验证通过，zipalign 通过；aapt 显示 1.0.0-beta.3 / 12，带 `REQUEST_INSTALL_PACKAGES`（GitHub 版）。Play 版 AAB 的 Manifest 里没有 `REQUEST_INSTALL_PACKAGES`、更新安装界面和激活链接。草稿正文来自 `f48fece` 的发布说明：耳机键恢复只在已知限制里，两处 SHA-256 已填好。
- Honor STF-AL00 / Android 9（无线 adb）：卸载旧草稿，装回公开的 beta.2（base.apk `36954f80…e70a0`），使用统计选“不发送”，授权后扫描出 106 首。播放第 93 首“05. 前前前世”，收藏后暂停在 0:44。用 `adb install -r` 安装新草稿：versionCode 11 → 12，firstInstallTime 不变（2026-10-16 11:46:26），设备上 base.apk 哈希为 `ffb512f6…ee86`。打开后没有统计说明和崩溃提示；曲库完整，队列（第 93 / 106 首）、进度 0:44 和收藏保留，输出为系统输出。从 0:44 继续播放到 0:50，前台服务和 Media3 的媒体通知正常，暂停正常。“高级功能”一行显示“2.0 前免费”，页面是 2.0 之前免费的说明。
- 崩溃提示：`adb shell am crash` 后重新打开，出现“Vesqen 上次意外退出了”。“查看并发送”打开设备报告，生成后点“分享”，在系统分享面板返回取消；重新生成的报告里那条崩溃记录（`android.app.RemoteServiceException`）仍在，符合 PR #130 的改动：只有上传成功才删除。没有上传。
- 结束后 Honor 回到原来的前台应用（SkyLink），Termux 一直在运行。
- 没有覆盖：和 2026-10-14 一节相同（耳机键恢复在测试机上不可用、蓝牙和重启、无 DAC 时的严格 USB）；应用内更新器要等发布和官网 `updates/beta.json` 上线后再测。PR #130 的设备测试结果见该 PR。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 9）。
- 发布后的应用内更新器（2026-10-16，Honor，USB）：官网 `updates/beta.json` 上线 beta.3 后，卸载再装回公开的 beta.2（`36954f80…`），统计选“不发送”，扫描 106 首，第 93 首收藏后暂停在 0:20。“设置 → 更新 → 检查更新”找到 1.0.0-beta.3 并显示完整版本说明；点“下载”后提示第一次安装要允许 Vesqen 安装应用，“安装”打开系统的“安装外部来源应用”页，所有者打开开关。再点“安装”，系统安装器查验后转到华为应用市场的安装检查页（提示“应用备案状态未知”，下面夹着其他应用推荐），点“继续安装”。安装完成：versionCode 11 → 12，安装来源记为 `io.github.sumirenokai.vesqen`，base.apk 哈希为 `ffb512f6…ee86`，与发布附件一致；队列（第 93 / 106 首）、进度 0:20 和收藏保留，“更新”一节显示“已是最新版本”。结束后 Honor 回到 SkyLink。


### 2026-10-17 · #72 蓝牙耳机和手机扬声器各播 FLAC、MP3（PR #134）

- 构建：PR #134 分支合入 `master` 后的 `8a8e4b6`，`githubDeviceTest` 版，APK SHA-256 `be7aee97…9581`。手机 iQOO V2171A / Android 15，系统输出模式。
- 手机扬声器（2026-10-16，同一分支合入前的 `5adfa4f`）：FLAC 24/192 显示“没有改动音频，无损。”；MP3（What's your name？，`c2.android.mp3.decoder`，AudioTrack pcm-16）显示“没有再改动音频。”，修复前是“暂时无法判断：无法识别的格式。”。`AppSegmentDeviceTest` 修复前后都通过。
- 蓝牙耳机（Sony WF-1000XM4，A2DP）：
  - 没有“附近的设备”权限时，“系统这一段”写“有损或未知，取决于蓝牙编码。”，下面是权限说明和“显示蓝牙编码”按钮；置顶的“输出”卡片显示“蓝牙”和“需要‘附近的设备’权限”。所有者在系统对话框里允许后，把耳机放回盒子再拿出重连，编码随之出现。
  - FLAC（Aira，24 位 192 kHz，`c2.android.flac.decoder`，AudioTrack 192 kHz pcm-float）：“Vesqen 这一段”显示“没有改动音频，无损。”；“系统这一段”显示“系统报告的编码：LDAC · 96 kHz · 32-bit。有损或未知，取决于这个编码。”；“输出”卡片显示 LDAC、96 kHz · 32-bit。系统这次没有报告 LDAC 的码率档位，所以不显示 kbps。
  - MP3（What's your name？，320 kbps、44.1 kHz，AudioTrack 44.1 kHz pcm-16）：“Vesqen 这一段”显示“没有再改动音频。”，编码同上。
  - `AppSegmentDeviceTest`（会话控制器把速度改成 1.25、应用音量改成 50%，结论都撤回，恢复后再出现）：1/1 通过，4.8 秒。测试本身不记录路由；运行前后系统的活动输出设备都是 `bt_a2dp`。
- 私有证据：忽略目录 `build/qa/72-bluetooth-20261017/`，含上述截图和测试原始输出，未上传。
- 没有覆盖：Honor（OMX 解码器）上的有损音源；设备上的 AAC SBR（单元测试覆盖规则）。
- 结论：#72 的真机验收（两种路由、两种音源、速度和音量撤回结论）通过。

### 2026-10-19 · iQOO 关屏 24/96 长时播放（#51）

- 构建：master `14b6624` 的 Play profile 包（R8，安装后按 APK 自带的 profile 编译），APK SHA-256 `f5724710…ffb8`。
- 设备：iQOO V2171A / Android 15，无线 adb。扬声器，媒体音量 1/15；Vesqen 在后台，屏幕关闭。18:54 开始，19:53 拔掉电源，之后用电池。
- 曲目：《打上花火》24 位 / 96 kHz FLAC，单曲循环。
- 记录：手机上的脚本每分钟记一次进程、CPU、内存、媒体会话、cgroup 冻结状态、前台服务、电量和屏幕。原始数据在未提交的 `build/qa/long-run-iqoo/`。

**结果**：18:54 → 23:06，4 小时 12 分钟，其中 3 小时 13 分钟用电池。

- 每条记录都是 PLAYING，进度一直在走；没有被冻结（`cgroup.freeze=0`），前台服务一直在，没有崩溃。
- CPU 约占一个核心的 22%–24%，其中约 2/3 是系统的 FLAC 解码器，ExoPlayer 各线程约 9%，主线程约 0.4%。
- 内存 PSS 稳定在 81–85 MB。
- 电量 90% → 74%，拔掉电源后的约 3 小时用了约 15%。

**23:09 的暂停**：23:06 有人点亮屏幕，用音量键把媒体音量调到 0，再熄屏；183.8 秒后播放暂停。2026-10-20 早上按同样的顺序复现了两次（183.1 秒、183.3 秒）。atrace 的 binder 记录显示，暂停前 system_server 里 vivo 的音频线程（`VivoAudioPlayba…`）直接给 Vesqen 的媒体会话发了一组媒体按键（`ISessionCallback.onMediaButton`，按下和抬起），Vesqen 照常暂停。暂停时音频焦点仍在 Vesqen，logcat 里也没有按键记录。熄屏状态下静音 14 分钟没有触发。暂停由 vivo 系统发起，与 Vesqen 无关。

- 结论：关屏、音量不为 0 的长时播放和 2 小时 24/96 通过。所有者 2026-10-20 决定不再重跑满 8 小时。
- 没有覆盖：8 小时严格播放（要接 DAC）；vivo 静音后暂停的确切条件，以及其他播放器是否同样会被暂停。

### 2026-10-20 · 来电中断（模拟器，#51）

- 构建：GitHub 版 Debug，代码与 master `aa5333d` 相同，装在 Android 16 模拟器（`vesqen-check`，Google APIs）上。曲目是生成的 4 分钟 44.1 kHz WAV 测试音，测完已删除。
- 方法：`adb emu gsm call / accept / cancel` 模拟来电、接听和挂断，每一步记录媒体会话状态、音频焦点栈和通话状态。

| 情况 | 响铃或通话中 | 挂断后 |
| --- | --- | --- |
| 响铃后对方挂断（未接） | 暂停；Telecom 以 `GAIN_TRANSIENT` 拿走焦点，Vesqen 为 `LOSS_TRANSIENT` | 焦点回到 Vesqen，自动接着播放 |
| 接听、通话 10 秒后挂断 | 响铃和通话期间都暂停，进度不动 | 从原位置接着播放 |
| 先手动暂停再来电并接听 | 保持暂停 | 保持暂停，不会自己开始播放 |

- 结论：来电中断通过。暂停和恢复走 Media3 的音频焦点处理，Vesqen 没有自己的通话逻辑。
- 没有覆盖：真机来电（测试手机不能自动拨打）；各厂商系统可能另有处理，例如 vivo 静音后会直接给会话发暂停（见 2026-10-19 一节）。

### 2026-10-22 · 拔耳机（#51）和 vivo 锁屏控件（#148）

**拔耳机**

- 实机：所有者之前在 Honor（Android 9）上接有线耳机播放，然后拔掉，播放暂停，没有改用扬声器外放。
- 复测：Android 16 模拟器，GitHub 版 profile 构建。播放中用 root 发出系统拔耳机时的广播 `android.media.AUDIO_BECOMING_NOISY`：2 秒内从 PLAYING 变为 PAUSED，10 秒后仍是 PAUSED，没有自己恢复。Vesqen 在 `PlaybackService` 里开启了 Media3 的 `setHandleAudioBecomingNoisy(true)`。
- 结论：拔耳机通过。

**vivo 锁屏控件**

- iQOO 9（Android 15，OriginOS），Vesqen Profile（10-17 的构建，adb 安装）。播放时锁屏上没有任何播放控件，复现了 #148。
- Vesqen 的媒体通知本身正常：前台服务，类别 transport，可见性 PUBLIC，渠道重要性 LOW（静默），渠道的锁屏可见性没有覆盖（`-1000`）。
- vivo 的应用通知设置里另有"提醒方式"：悬浮通知、锁屏通知。Vesqen Profile 这两项都没勾。勾上"锁屏通知"后，锁屏立即出现 Vesqen 的播放卡片（歌名、艺人、封面，以及上一首 / 暂停 / 下一首）。测完已关回。
- 同一台手机上从 Google Play 装的 Vesqen 两项都开着，但它的通知设置记录为用户改过（`userSet=true`），所以不能说明 Play 安装默认开。通过浏览器下载、系统安装器安装的 APK 默认是什么，这次没测。
- 结论：应用里修不了。这是 vivo 按应用单独管理的开关，应用没有接口去打开它。1.0 的已知限制和官网写明打开的位置。

### 2026-10-23 · 蓝牙断连（#51）

- iQOO 9（Android 15），Google Play 装的 1.0.0-beta.3（`io.github.sumirenokai.vesqen`），耳机 Sony WF-1000XM4。beta.3 之后播放代码只改过链路页的有损判断（`5adfa4f`），断连暂停走的是同一段代码。
- 方法：所有者操作手机和耳机；adb 每秒读一次 `dumpsys media_session` 里 Vesqen 的播放状态和 `dumpsys audio` 里 STREAM_MUSIC 的输出设备，只记变化（原始记录在被忽略的 `build/qa/bt-disconnect-2026-10-23.log`）。

| 情况 | 记录 | 结果 |
| --- | --- | --- |
| 播放中把耳机放回充电盒 | 18:46:01 暂停，18:46:02 输出从 `bt_a2dp` 变为 `speaker` | 先暂停再切到扬声器，没有外放 |
| 暂停时耳机连回 | 18:46:24 输出回到 `bt_a2dp`，之后 33 秒一直暂停 | 不会自己开始播放；手动播放从原位置接着放，走蓝牙 |
| 戴着耳机，播放中在控制中心关蓝牙 | 18:50:26 暂停，18:50:27 输出变为 `speaker` | 先暂停，没有外放（排除入耳检测的影响） |
| 暂停后关蓝牙、再开蓝牙 | 18:57:53 输出变为 `speaker`，18:58:09 回到 `bt_a2dp`，之后 74 秒一直暂停 | 不会自己开始播放 |
| 用扬声器播放中打开蓝牙 | 18:55:39 输出变为 `bt_a2dp`，一直在播 | 声音转到耳机，继续播放（Android 和主流播放器的常规做法） |

- 这款耳机有入耳检测：摘下或戴上时会发暂停或播放键，Vesqen 在前台时都能收到（18:45 的几次来回切换）。
- 结论：蓝牙断连通过。
- 同时发现：关掉蓝牙、用扬声器播放时，链路页第 05 步"路由"仍显示 WF-1000XM4（"实测 · 未验证"），切歌后也不变。`dumpsys media_router` 里系统会话选中的是内置扬声器，MediaRouter2 服务端没有 Vesqen 的 router 记录。记为 #155，1.0 之前修。
- 修复验证（PR #157，Vesqen Test 用 `32bff93` 构建，同一台手机和耳机，22:00–22:04）：链路页打开时 MediaRouter2 服务端出现 Vesqen Test 的 router 记录；关蓝牙后"路由"一两秒内变为 Phone，编码一行清除；切歌后仍是 Phone；蓝牙连回后变回 WF-1000XM4 并重新显示 LDAC；离开链路页后 router 记录消失。没有覆盖有线或 USB 耳机插拔，以及 Android 11–13。记录在被忽略的 `build/qa/route-155-verify-2026-10-23.log`。

### 2026-10-25 · 1.0.0 CI 签名 APK 从 beta.3 升级

- 候选：`master` 推到 `24d95a1`（1.0.0 / 13）后自动运行的 [GitHub APK release #40146206361](https://github.com/Sumire-no-kai/Vesqen/actions/runs/40146206361) 在签名步骤失败（"APK signature scheme v2 did not verify"），没有生成草稿。原因是 #149 把最低版本提到 Android 9 后，apksigner 对 minSdk 28 的 APK 默认只验证 v3。`e43e7fc` 改为按 API 24 验证，签名和发布两处仍会检查 v2。随后在 `master` 的 `e43e7fc9412dcbc94aafe4f18490fce7aec93b4c` 上手动运行 [#40147593974](https://github.com/Sumire-no-kai/Vesqen/actions/runs/40147593974)，所有者批准签名后生成草稿 `v1.0.0`。`Vesqen-1.0.0.apk` 的 SHA-256 为 `5f21a0bc03ff06d58f6ecab5c115645b84cec7e8c77bee9a5dd3b377800e70dd`（未签名包 `6ed899a5…7ce2`）。同一次运行产出的未签名 Play 版 AAB 为 `d75cd3e8315a3d077f225e9ef84f4a0ed99c605c83dc0f0f061ed9f3d0b083af`；R8 映射里 GitHub 版 `mapping.txt` 为 `399ecbf7…d55b`，Play 版为 `809b9a73…7bc2`，都保存在被忽略的 `build/release/1.0.0/`。
- 本机复核草稿附件：`SHA256SUMS`、`release-manifest.json` 和中英文发布说明里的 SHA-256 一致；apksigner 只有一个签名者，证书 SHA-256 为 `743e96fc…6293`，按 API 24 验证时 v2、v3 都通过；zipalign 通过；aapt 显示 1.0.0 / 13，minSdk 28，带 `INTERNET` 和 `REQUEST_INSTALL_PACKAGES`，有更新安装界面和只接受 `vesqen-api.sumirenokai.com` 的激活链接。Play 版 AAB 的 Manifest 里没有 `REQUEST_INSTALL_PACKAGES`、更新安装界面和激活链接。
- Honor STF-AL00 / Android 9（无线 adb）：装的是公开的 beta.3 GitHub 版（10-16 由应用内更新器装上，base.apk `ffb512f6…ee86`）。队列在第 93 / 106 首“05. 前前前世 (original ver.)”，已收藏，暂停在 0:20，链路注记为 WAV 24/48 · SYSTEM MIXED。用 `adb install -r` 安装 1.0.0：versionCode 12 → 13，firstInstallTime 不变（2026-10-16 12:22:47），设备上 base.apk 哈希为 `5f21a0bc…70dd`。打开后曲库完整，队列、进度 0:20、收藏和链路注记保留。从 0:20 播放到 0:29（`dumpsys media_session` 为播放中），链路页显示 SYSTEM MIXED“由 Android 管理的播放”，置顶指标为源文件 WAV、交给系统 48 kHz，每 1 秒更新。暂停在 1:00，Honor 回到原来的前台应用 Termux。
- iQOO 9 V2171A / Android 15（USB）：装的是 Google Play 的 beta.3（安装来源 `com.android.vending`，base 加两个 split）。所有者决定改装 GitHub 版 1.0.0，原来的三个 APK 备份在被忽略的 `build/qa/device-backups/2026-10-25-iqoo-play-beta3/`。队列在第 6 / 112 首“brave heart”，暂停在 0:21，链路注记为 FLAC 24/192 · SYSTEM MIXED；原来没有收藏，安装前收藏了这首。`adb install -r` 后 vivo 安全守护提示应用来自外部来源，勾选后继续安装：versionCode 12 → 13，firstInstallTime 不变（2026-10-13 15:37:21），两个 split 换成单个 base.apk，哈希为 `5f21a0bc…70dd`，安装来源变为空（adb）。Play 的应用签名证书和 GitHub 版相同，所以可以直接覆盖。打开后队列、进度 0:21、收藏和链路注记保留。播放到 0:30，链路页显示“Observation is live”、SYSTEM MIXED，源文件 FLAC 24-bit · 192 kHz，交给 Android 192 kHz pcm-float。暂停在 0:39，取消测试用的收藏，回到桌面。
- 没有覆盖：应用内更新器（要等发布和官网 `updates/` 上线后再测）、浏览器下载后用系统安装器安装、iQOO 改装后 vivo 的锁屏通知开关（#148）、蓝牙和重启。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 9 从 GitHub 版 beta.3 升级，Android 15 从 Play 版 beta.3 升级）。
- 发布后的应用内更新器（2026-10-25，`vesqen-check` 模拟器，Android 16，无声音）：官网 `updates/stable.json` 和 `beta.json` 上线 1.0.0 后，在模拟器上装公开的 beta.3（`ffb512f6…ee86`），统计选“不发送”，授权后扫描出 2010 首测试曲目。播放后测试曲目很短，beta.3 自己连播到第 17 首后停止；重新打开时恢复到第 16 首的结尾（显示 0:00 / 0:00），收藏了这首。“设置 → 更新 → 检查更新”找到 1.0.0 并显示版本说明，“下载”完成；“安装”打开系统的“安装未知应用”页，模拟器窗口的点按没有传到系统，所有者在终端用 `appops set … REQUEST_INSTALL_PACKAGES allow` 打开了这项许可。再点“安装”，系统安装器询问是否更新，点“更新”。安装完成：versionCode 12 → 13，安装来源记为 `io.github.sumirenokai.vesqen`，base.apk 哈希为 `5f21a0bc…70dd`；曲库（2010 首）和收藏保留，“更新”一节显示“已是最新版本”，“关于 Vesqen”为 1.0.0。队列恢复到第 17 / 2010 首：beta.3 存下的是第 16 首结尾的位置，1.0 的 `817fc90` 让离曲目结尾不到一秒的位置从下一首继续，所以这是预期结果。

### 2026-10-27 · 1.0.1 CI 签名 APK 从 1.0.0 升级

- 候选：`master` 推到 `12fec0105de14e2e3195f69b9b4f0dbf60630aed`（1.0.1 / 14）后自动运行的 [GitHub APK release #40466988556](https://github.com/Sumire-no-kai/Vesqen/actions/runs/40466988556)，所有者批准签名后生成草稿 `v1.0.1`。`Vesqen-1.0.1.apk` 的 SHA-256 为 `db8149feaa2baf1f84fa2802b5bf1562bc6f3f1354e87bc833a30a81b0206d1a`（未签名包 `b6072855…c874`）。同一次运行产出的未签名 Play 版 AAB 为 `d86e23d81cf6bfd60c58e7fae92ba4f6ead7b7147546d1d5bf648ed0b64aa29d`；R8 映射里 GitHub 版 `mapping.txt` 为 `bab67d3d…b6e6`，Play 版为 `2aab98c2…3f5a`，都保存在被忽略的 `build/release/1.0.1/`。
- 本机复核草稿附件：`SHA256SUMS`、`release-manifest.json` 和发布说明里的 SHA-256 一致；apksigner 只有一个签名者，证书 SHA-256 为 `743e96fc…6293`，按 API 24 验证时 v2、v3 都通过；`zipalign -P 16` 通过；aapt 显示 1.0.1 / 14，targetSdk 36，带 `INTERNET` 和 `REQUEST_INSTALL_PACKAGES`。
- iQOO 9 V2171A / Android 15（USB）：装的是 GitHub 版 1.0.0（10-25 改装）。队列在第 6 / 112 首“brave heart”，暂停在 0:40，没有收藏，统计为开启，输出为系统输出。`adb install -r` 后 vivo 安全守护提示应用来自外部来源，勾选后继续安装：versionCode 13 → 14，firstInstallTime 不变（2026-10-13 15:37:21），lastUpdateTime 为 2026-10-27 18:45:26，设备上 base.apk 哈希为 `db8149fe…6d1a`。打开后曲库完整，队列仍在第 6 / 112 首，进度 0:39（和升级前差 1 秒），设置保留。
- iQOO 上的 #164 / #175：在 `/sdcard/Music/Vesqen QA 1.0.1/` 放 4 首 8 kHz 单声道静音 WAV（31–34 秒）、一个 `Sub/` 子文件夹和 `.nomedia`（不进 MediaStore），用“添加音乐文件夹”经系统文件夹选择器加入，曲库显示“1 个导入的文件夹”、4 首。收藏 QA Track 2 并完整播放一遍。播放这个文件夹的队列时，用 `mv` 把 QA Track 2 改名为“QA Track 2 renamed.wav”，再“重新扫描曲库”：正在播放的 QA Track 4（第 4 / 4 首）没有停止，进度继续走，没有跳回第一首；队列里那一项显示为“QA Track 2 renamed”。
- Honor STF-AL00 / Android 9（无线 adb）：装的是 GitHub 版 1.0.0（10-25 由 `adb install -r` 升级，base.apk `5f21a0bc…70dd`）。队列在第 93 / 106 首“05. 前前前世 (original ver.)”，已收藏，暂停在 1:00 / 4:37，链路注记为 WAV 24/48 · SYSTEM MIXED。`adb install -r` 后 versionCode 13 → 14，firstInstallTime 不变（2026-10-16 12:22:47），lastUpdateTime 为 2026-10-27 20:28:14，设备上 base.apk 哈希为 `db8149fe…6d1a`。打开后曲库完整，队列、进度 1:00、收藏和链路注记保留。从 1:00 播放（`dumpsys media_session` 为播放中，位置 66.3 秒），链路页显示 SYSTEM MIXED“由 Android 管理的播放”，置顶指标为源文件 WAV、交给系统 48 kHz，每 1 秒更新。暂停在 1:33，Honor 回到原来的前台应用 Termux。
- iQOO 上接着检查（20:32 起）：收藏列表里是“QA Track 2 renamed”，详情显示“Played 1 time”。再用 `mv` 把它移进 `Sub/` 并重新扫描：详情的文件夹变为“Vesqen QA 1.0.1/Sub”，收藏和播放次数保留（#164）。
- 随机播放（#158）：在文件夹里播放 QA Track 3（第 2 / 3 首）后打开随机，标题变为第 1 / 3 首，当前曲目继续播放；队列列出播放顺序（Track 3、Track 1、Track 4）。对 `Sub` 里的曲目选“下一首播放”，它排在当前曲目之后；对另一首选“添加到队列”，它排在最后。把 Track 4 上移一位后连按两次“下一首”，依次播放 Track 4 和 QA Track 2 renamed，和队列一致。关闭随机后回到列表顺序，模式依次为全部循环、单曲循环、顺序播放。
- 播完后重新打开（#170 P2）：顺序播放模式下从文件夹最后一首开始播放，播完后会话为 STOPPED、停在结尾；划掉通知，`am force-stop` 后重新打开，显示第 1 / 3 首 QA Track 1、0:00。
- 抽查：专辑列表和歌曲列表按同一规则排序，拉丁字母和中日文标题按读音排在一起（#167）。移除文件夹的确认对话框中，两个按钮的可点区域高 144 px，按 480 dpi 计为 48 dp（#162）。
- 清理：在“管理音乐来源”里移除测试文件夹，删除 `/sdcard/Music/Vesqen QA 1.0.1/`。媒体音量为静音，借此从歌曲列表重新播放第 6 / 112 首“brave heart”，暂停在 0:50（原来是 0:39），回到桌面。
- 没有覆盖：#160（MediaStore 重建期间的匹配）、同名不同艺术家专辑和分碟文件夹的分组（手机曲库里没有这样的专辑）、应用内更新器（要等发布和官网 `updates/` 上线后再测）、浏览器下载后用系统安装器安装、蓝牙和重启。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 9 和 Android 15 都从 GitHub 版 1.0.0 升级）；#164、#175、#158 和 #170 P2 在 iQOO 上的行为符合发布说明。
- 发布后（2026-10-27 20:44，[Publish run #40483022708](https://github.com/Sumire-no-kai/Vesqen/actions/runs/40483022708)）：`v1.0.1` 为 Latest，附件 APK 的 SHA-256 为 `db8149fe…6d1a`。官网 `c1caef0` 上线后，线上 `updates/stable.json` 和 `beta.json` 与仓库文件一致，指向 1.0.1。1.0.0 和 1.0.1 之间 `app/src/github` 与 `tools/github_update_manifest.py` 没有改动，完整的应用内更新流程沿用 1.0.0 时在模拟器上的结果；这次只在 iQOO 的 1.0.1 上点“检查更新”，读到线上的清单后显示“已是最新版本”。没有再从 1.0.0 通过应用内更新器升级。

### 2026-10-31 · 1.1.0 CI 签名 APK 从 1.0.1 升级

- 候选：`master` 推到 `0a77a8fb49973e04dc6dd00dfd8cf349ec1fb642`（1.1.0 / 15）后自动运行的 [GitHub APK release #41155704819](https://github.com/Sumire-no-kai/Vesqen/actions/runs/41155704819)，所有者批准签名后生成草稿 `v1.1.0`。`Vesqen-1.1.0.apk` 的 SHA-256 为 `68a4830a17fe6e9532cd0e4acbaa62560d01a4c6730f14928b3e7f1dd6ae246d`（未签名包 `ab4b27b3…bd3f`）。运行的最后一步"draft"报失败（"Expected exactly one release for this version"）：创建草稿后立即列出 Release 时还查不到这个新草稿。随后在本机重新核对：只有一个 `v1.1.0` 草稿，三个附件与签名产物逐字节一致，发布说明中的 SHA-256 已填入。发布流程从草稿下载并再次校验，不依赖这次运行的结果，因此没有重跑。R8 映射（GitHub 版、Play 版）和未签名的 Play 版 AAB 保存在被忽略的 `build/release/1.1.0/`。
- 本机复核签名包：apksigner 只有一个签名者，证书 SHA-256 为 `743e96fc…6293`，按 API 24 验证时 v2、v3 都通过；aapt 显示 1.1.0 / 15，包名 `io.github.sumirenokai.vesqen`。
- iQOO 9 V2171A / Android 15（USB）：装的是 GitHub 版 1.0.1（versionCode 14，base.apk `db8149fe…6d1a`，备份在被忽略的 `build/qa/device-backups/2026-10-31-iqoo-1.0.1/`）。队列在第 6 / 112 首“brave heart”，暂停在 0:50 / 4:12，链路注记为 FLAC 24/192 · SYSTEM MIXED，安装前收藏了这首。`adb install -r` 后 vivo 安全守护提示应用来自外部来源，勾选后继续安装：versionCode 14 → 15，firstInstallTime 不变（2026-10-13 15:37:21），lastUpdateTime 为 2026-10-31 12:50:44，设备上 base.apk 哈希为 `68a4830a…246d`。打开后曲库完整，队列、进度 0:50、收藏和链路注记保留，Now 顶栏为 1.1.0 的布局（歌词、队列、更多）。
- iQOO 上的 1.1.0 功能检查（媒体音量先调到 0，结束后恢复为 4）：
  - 歌词（#169）：
    - 这首歌只在 MediaStore 中，歌词区域显示“No lyrics”、同名 `.lrc` 的说明和“Import lyrics”。
    - 经系统文件选择器导入 `/sdcard/Download/` 中的测试歌词后，Now 直接切到歌词，0:50 的一行加粗居中；播放到 0:57 时高亮移到 0:55 的一行。曲目信息显示歌词来源“Imported”。
    - 在 `/sdcard/Music/Vesqen QA 1.1.0/` 放两首 8 kHz 静音 WAV、同名 `QA Lyrics.lrc` 和 `.nomedia`，经“Add music folder”和系统文件夹选择器加入。播放 QA Lyrics 时显示同名文件的歌词，0:13 时 0:10 的一行加粗，曲目信息显示“Same-name .lrc file”。
    - 深色、字号 2.0、应用语言简体中文时，歌词区域、顶栏和运输控制都可见，长的链路注记以省略号结尾。横屏时歌词在左、控制在右，运输控制完整；这时顶栏只显示按钮，标题和艺术家不显示。
  - 进程结束后恢复：开启随机后队列为第 1 / 112 首（brave heart 在前，其后依次为桜高軽音部的歌曲、Aoharu、深海少女、Time Flows Ever Onward），暂停在 1:12，曲目信息显示“Played 4 times”。`am kill` 因前台服务未结束进程，改用 `am force-stop`。重新打开后随机顺序的前 5 首相同，位置 72.6 秒；继续播放再暂停后仍为“Played 4 times”。
  - 清空队列（#187）：
    - 第一次点“Undo”时提示已超时（截图查看用了十几秒），原 112 首的队列没有恢复。这不算缺陷。
    - 从歌曲列表新建队列后，随机保持开启，所选歌曲为第 1 / 112 首。
    - 清空后 1.5 秒内点“Undo”：队列、当前歌曲和位置 29.35 秒恢复，保持暂停。
  - 清理：
    - 移除测试文件夹，删除测试文件和导入的歌词，取消测试收藏。
    - 关闭随机，回到按列表顺序。
    - 恢复字号 1.0、浅色模式、应用语言跟随系统和媒体音量 4。
    - 队列为从歌曲列表重新开始的第 6 / 112 首，暂停在 0:05，回到桌面。
- Honor STF-AL00 / Android 9（无线 adb，所有者同意后重启了共用的 adb 服务，事先通知了使用 Termux 的会话）：
  - 升级前：装的是 GitHub 版 1.0.1（base.apk `db8149fe…6d1a`，备份在 `build/qa/device-backups/2026-10-31-honor-1.0.1/`）。队列在第 93 / 106 首“05. 前前前世 (original ver.)”，已收藏，暂停在 1:33 / 4:37，链路注记为 WAV 24/48 · SYSTEM MIXED。
  - 升级：`adb install -r` 后 versionCode 14 → 15，firstInstallTime 不变（2026-10-16 12:22:47），lastUpdateTime 为 2026-10-31 13:07:45，设备上 base.apk 哈希为 `68a4830a…246d`。
  - 升级后：曲库、队列、进度 1:33、收藏和链路注记保留。歌词区域（中文界面）显示“没有歌词”、同名 `.lrc` 的说明和“导入歌词”。清空队列后立即“撤销”，恢复到第 93 首、93.4 秒。`am force-stop` 后重新打开，恢复到同一首和同一位置。没有播放声音。
  - Termux：测试前后 com.termux、nginx、cloudflared 和 termux-api 的进程号不变；com.termux.api（Termux:API 的应用进程）的进程号由 25566 变为 31541，测试没有操作它。结束时 Termux 回到前台。
- 没有覆盖：
  - 清除媒体存储后对不上的记录（#159、#139）及其提示（#185）。会让手机上其他应用引用的媒体编号失效，没有在共用手机上做；这部分由 PR #182、#185、#195 的设备测试覆盖。
  - 真机 TalkBack（已知限制）。
  - 日文和繁体中文界面。
  - 应用内更新器（要等发布和官网 `updates/` 上线后再测）。
  - 蓝牙和重启。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 15 和 Android 9 都从 GitHub 版 1.0.1 升级）；歌词、进程结束后恢复（含随机顺序和播放计数）、清空队列的撤销和新队列沿用播放模式在 iQOO 上的行为符合发布说明。
- 发布后（2026-10-31 13:18，[Publish run #41159406928](https://github.com/Sumire-no-kai/Vesqen/actions/runs/41159406928)）：`v1.1.0` 为 Latest，标签指向 `0a77a8f`，附件 APK 的 SHA-256 为 `68a4830a…246d`。官网 `4f2044e` 上线后，线上 `updates/stable.json` 和 `beta.json` 与发布运行生成的文件逐字节一致，指向 1.1.0。两台测试手机都已是 1.1.0，没有再测应用内更新器。

### 2026-11-01 · 1.1.1 CI 签名 APK 从 1.1.0 升级

- 候选：`master` 合并 PR #234 到 `4b25eb50af2b6026839dcfc341885e1992625b95`（1.1.1 / 16）后自动运行的 [GitHub APK release #41280612520](https://github.com/Sumire-no-kai/Vesqen/actions/runs/41280612520)。所有者批准签名后，生成草稿 `v1.1.1`；这次 `draft` 一步也通过了。`Vesqen-1.1.1.apk` 的 SHA-256 为 `457cf571…eb7c`，与 `SHA256SUMS` 和 `release-manifest.json` 一致。
- 本机复核签名包：apksigner 只有一个签名者“Vesqen App Signing v1”，证书 SHA-256 为 `743e96fc…6293`；aapt 显示 1.1.1 / 16，包名 `io.github.sumirenokai.vesqen`。
- iQOO 9 V2171A / Android 15（USB）：
  - 升级前：装的是 GitHub 版 1.1.0（versionCode 15，base.apk `68a4830a…246d`，与发布的 1.1.0 一致，备份在被忽略的 `build/qa/device-backups/2026-11-01-iqoo-1.1.0/`）。“正在播放”为第 5 / 112 首“brave heart”，暂停在 0:07 / 4:12，链路注记为 FLAC 24/192 · SYSTEM MIXED。
  - 升级：`adb install -r`，点过 vivo 的安装检查页。versionCode 15 → 16，firstInstallTime 不变（2026-10-13 15:37:21），lastUpdateTime 为 2026-11-01 18:35:34，设备上 base.apk 的哈希为 `457cf571…eb7c`。
  - 升级后：曲库、队列位置、进度和链路注记都与升级前相同。没有开始播放。
- Honor STF-AL00 / Android 9（无线 adb）：
  - 升级前：装的是 GitHub 版 1.1.0（base.apk `68a4830a…246d`，备份在 `build/qa/device-backups/2026-11-01-honor-1.1.0/`）。这是同日清除媒体存储之后 1.1.0 第一次打开，扫描后队列为第 93 / 106 首“05. 前前前世 (original ver.)”，已收藏，暂停在 1:33 / 4:37，链路注记为 WAV 24/48 · SYSTEM MIXED。也就是说，1.1.0 在媒体库重建后保留了队列和收藏。
  - 升级：`adb install -r`，versionCode 15 → 16，firstInstallTime 不变（2026-10-16 12:22:47），lastUpdateTime 为 2026-11-01 18:37:36，设备上 base.apk 的哈希为 `457cf571…eb7c`。
  - 升级后：曲库、第 93 / 106 首、1:33 / 4:37、收藏和链路注记都与升级前相同，仍为暂停。
  - Termux：测试前后 com.termux、nginx、cloudflared、termux-api 和 com.termux.api 的进程号与启动时间都不变。结束时 Termux 回到前台。
- 同日用测试版完成的检查（PR #234 和 #237 的评论中有详细记录）：
  - 两台手机的设备测试：iQOO 76 项全部通过；Honor 的 11 个测试类全部通过，其中 4 项需要 Android 10 及以上而跳过。
  - iQOO 上的日文和繁体中文界面。
  - Honor 上清除媒体存储（#159、#139）：106 首歌的编号、播放次数和收藏全部保留。
  - iQOO 上的蓝牙编码（#213）：运行中连接时显示正确；先连耳机、后启动 Vesqen 再切换编码时的问题（#231 K9）已由 PR #237 修复并验证。
  - 模拟器上用系统文件夹选择器做 D20 的真实重建：添加的文件夹自动加回并扫描。
- 没有覆盖：
  - 真机 TalkBack（需要所有者操作，留作已知限制）。
  - 应用内更新器（要等发布和官网 `updates/` 上线后再测）。
  - 重启。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 15 和 Android 9 都从 GitHub 版 1.1.0 升级）。

### 2026-11-04 · 1.2.0 CI 签名 APK 从 1.1.1 升级

- 候选：`master` 的 `2756c197a5f9fdca471d84219da1c3a4a1c1f952`（1.2.0 / 17）推送后自动运行的 [GitHub APK release #41776600837](https://github.com/Sumire-no-kai/Vesqen/actions/runs/41776600837)。所有者批准签名后，生成草稿 `v1.2.0`。`Vesqen-1.2.0.apk` 的 SHA-256 为 `172110fc…8af3`，与 `SHA256SUMS` 和 `release-manifest.json` 一致。
- 本机复核签名包：apksigner 的证书 SHA-256 为 `743e96fc…6293`；aapt 显示 1.2.0 / 17，包名 `io.github.sumirenokai.vesqen`。
- iQOO 9 V2171A / Android 15（USB）：
  - 升级前：装的是 GitHub 版 1.1.1（versionCode 16，base.apk `457cf571…eb7c`，与发布的 1.1.1 一致，备份在被忽略的 `build/qa/device-backups/2026-11-04-iqoo-1.1.1/`）。打开时显示使用统计提示，选了“不发送”。“正在播放”为第 5 / 112 首“brave heart”，暂停在 0:07 / 4:12，链路注记为 FLAC 24/192 · SYSTEM MIXED。
  - 1.1.1 上的跳转问题（#261 V36）：在恢复的暂停队列上拖动进度条，界面显示 1:58，播放器的位置仍是 7199 毫秒，日志为 `Controller isn't allowed to call command= 5`。
  - 升级：`adb install -r`，点过 vivo 的安装检查页。versionCode 16 → 17，firstInstallTime 不变（2026-10-13 15:37:21），lastUpdateTime 为 2026-11-04 16:28:02，设备上 base.apk 的哈希为 `172110fc…8af3`。
  - 升级后：第 5 / 112 首、0:07 / 4:12、未收藏和链路注记都与升级前相同，仍为暂停。
  - 跳转：同样拖动后，播放器的位置变为 118097 毫秒，保持暂停，没有丢弃命令的日志。点按播放后从 1:58 继续。
  - 新功能：封面和歌词切换正常。两个真实音乐的 AIFF（16/44.1、24/192）正常播放。曲目详情和完整信息显示 AIFF、192.0 kHz、24-bit、无损、9216 kbps。在队列中长按拖动，把“Alive”从第 4 首移到第 6 首。
  - 语言：用 `cmd locale` 切到日文和繁体中文，看了曲库页和设置页，包括严格 USB 的 20 毫秒淡入说明。之后恢复为跟随系统。
- Honor STF-AL00 / Android 9（无线 adb）：
  - 升级前：装的是 GitHub 版 1.1.1（base.apk `457cf571…eb7c`，备份在 `build/qa/device-backups/2026-11-04-honor-1.1.1/`）。第 93 / 106 首“05. 前前前世 (original ver.)”，已收藏，暂停在 1:33 / 4:37，链路注记为 WAV 24/48 · SYSTEM MIXED。
  - 升级：`adb install -r`，versionCode 16 → 17，firstInstallTime 不变（2026-10-16 12:22:47），lastUpdateTime 为 2026-11-04 16:24:33，设备上 base.apk 的哈希为 `172110fc…8af3`。
  - 升级后：第 93 / 106 首、1:33 / 4:37、收藏和链路注记都与升级前相同，仍为暂停。
  - 跳转：拖动后播放器的位置变为 159469 毫秒（2:39），保持暂停，点按播放后从这里继续。点按歌词区域后回到封面。
  - Termux：测试前后 Termux 用户下的服务进程号和启动时间都不变。结束时 Termux 回到前台，电量 38%，温度 32.0 °C。
- 发现的问题：iQOO 上所有 ALAC 文件都放不了（#270，#261 V37）。根因是高通解码器不接受 Media3 传入的配置数据。所有者决定 1.2.0 记为已知限制，随 2.0 修复。
- 同日的总回归（模拟器 `vesqen-check`，Android 16，`80c936df`）：512 项设备测试中 2 项失败，12 项按条件跳过。两项失败的原因和 V36 的修复记在 #261；`fc403e4d` 上这两项和相关测试都在新进程里单独通过，完整设备测试没有重跑。单元测试 1583 项通过，lint 0 错误。CI 在 `fc403e4d` 和发版运行上通过。
- 没有覆盖：
  - 签名版上的歌词定位和同名歌词（需要添加文件夹）。这两项 2026-11-03 至 11-04 在 Profile 版上检查过（#261），设备测试也覆盖，此后的代码改动不涉及。
  - `StrictUsbStartupDeviceTest` 和 `StrictUsbSpeakerDeviceTest` 在有 USB 主机的 Android 14 及以上手机上的结果（iQOO 的测试包归 USB 开发使用）。
  - 真实 DAC、真机 TalkBack 和真机三键导航（留作已知限制）。
  - 应用内更新器（要等发布和官网 `updates/` 上线后再测）。
  - 重启和蓝牙。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 15 和 Android 9 都从 GitHub 版 1.1.1 升级）。
- 发布后（2026-11-04 16:55，[Publish run #41782148820](https://github.com/Sumire-no-kai/Vesqen/actions/runs/41782148820)）：`v1.2.0` 为 Latest，标签指向 `2756c19`，附件 APK 的 SHA-256 为 `172110fc…8af3`。官网 `a9b3797` 推送后，更新文件来自发布运行生成的 `update-manifests-1.2.0`。

### 2026-12-06 · 2.0.0-beta.1 CI 签名 APK 从 1.2.0 升级

- 第一次候选：`master` 的 `d61ecd22`（2.0.0-beta.1 / 1000）推送后自动运行的 [GitHub APK release #47598673792](https://github.com/Sumire-no-kai/Vesqen/actions/runs/47598673792)，APK `8ba28aaf…d10e`。在 iQOO 上从 GitHub 版 1.2.0 覆盖升级后，`READ_MEDIA_AUDIO` 被系统收回，曲库显示“暂无可播放的音乐”，重新授权后数据完整。原因是 2.0 新增 `android:requestLegacyExternalStorage`（#465）。所有者选择去掉该声明（`9826490c`），草稿删除，附件存于被忽略的 `build/qa/release-2.0.0-beta.1/withdrawn-d61ecd22/`。
- 候选：`master` 的 `9826490c8fb17fe1785d1545e3dfeb89792b4368`（2.0.0-beta.1 / 1000）手动运行的 [GitHub APK release #47619551814](https://github.com/Sumire-no-kai/Vesqen/actions/runs/47619551814)，所有者批准签名。APK SHA-256 `53565b600e4ef5fd2535cbeeda763cae8be793523583536b57ad5fa8c232bb6d`，与 `SHA256SUMS`、`release-manifest.json` 和草稿正文一致；apksigner 证书 SHA-256 `743e96fc…6293`；aapt 显示 2.0.0-beta.1 / 1000，合并清单中没有 `requestLegacyExternalStorage`。
- iQOO 9 V2171A / Android 15（USB 和无线 adb）：
  - 升级前：卸载第一次候选，重装 GitHub 版 1.2.0（base.apk `172110fc…`，与发布的 1.2.0 一致，备份在被忽略的 `build/qa/device-backups/iqoo-2026-12-06-before-beta1-upgrade/`）。首次启动时不发送使用统计，在应用内允许读取音乐（`READ_MEDIA_AUDIO` granted，`USER_SET`）和通知。曲库扫描出 112 首。Aira 播放至结束一次；Alive 收藏后暂停在 2:47，为队列第 2 / 112 首；收藏 Ambiguous Morality；新建歌单 Beta1Check 并加入 Aira。
  - 升级：`adb install -r`，点过 vivo 的安装检查页。versionCode 17 → 1000，firstInstallTime 不变，设备上 base.apk 的哈希为 `53565b60…bb6d`。
  - 升级后：`READ_MEDIA_AUDIO` 和 `POST_NOTIFICATIONS` 仍为 granted。第一次打开即显示完整曲库，不需要重新授权；收藏 2 首、歌单 Beta1Check 1 首、Aira“已播放 1 次”、第 2 / 112 首 Alive 停在 2:47 且已收藏；系统输出、使用统计关、艺术家拆分和分隔符、自动检查更新均保留；新默认值为自动跳过开启、全盘扫描关闭。
  - 系统输出：播放、拖动进度、下一首、暂停正常，媒体会话无错误，日志无播放错误。
  - 严格 USB（JBL Flip 7，USB Audio Class 1，48 kHz）：切换时显示高级功能说明，第一次播放显示 USB 直接输出说明和系统授权框；48 kHz / 24 位 FLAC 接管 DAC，链路页为 `BIT-PERFECT ACTIVE`、送往 DAC 24 位 / 48 kHz、欠载 0 次、硬件音量 −30.1 dB；拖动进度正常；下一首 48 kHz WAV 沿用同一次接管；队列末尾的 96 kHz FLAC 释放 DAC 并弹出“播放已停止”，只有“保留严格模式”和“切换为系统输出”（#461）；重新播放 WAV 再次接管，暂停后 0.8 秒归还 DAC（#454）。听感未单独记录。测试后输出模式改回系统输出。
  - 其他观察：手机上的 Vesqen Test 也处在严格模式，插入 JBL 后系统弹出“打开 Vesqen Test 来处理 JBL Flip 7”，已取消，属于测试机同时装两个应用的情况。首次严格播放时弹出 vivo 的“息屏播放”说明，选择“暂不设置”。
  - 文案：严格 USB 的高级功能说明（`premium_strict_intro_body_not_charging`）仍写“正在开发 Vesqen 自有的 USB 输出……计划在 2.0 推出，但目前尚无法保证”，已与 beta.1 不符；“2.0 前免费”的说法与“2.0 测试版期间免费”也不完全一致。
- Honor STF-AL00 / Android 9：本次未测（#465 的系统规则在 Android 9 上不适用；该机由其他会话托管服务）。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 15，从 GitHub 版 1.2.0 升级），升级后读取音乐的权限保留。

### 2026-12-06 · 2.0.0-beta.1 第三个候选从 1.2.0 升级

- 第二个候选（`9826490c`，APK `53565b60…bb6d`）通过上节的验收，但严格 USB 的高级功能说明仍写自有 USB 输出“正在开发”。所有者决定先改文案（`ac48336c`，`premium_strict_intro_body_not_charging`、`premium_status_not_charging`、`settings_premium_not_charging`，四种语言），草稿删除，附件存于被忽略的 `build/qa/release-2.0.0-beta.1/withdrawn-9826490c/`。
- 候选：`master` 的 `ac48336c22cef9a13bd1f55994d702cc8e667d05`（2.0.0-beta.1 / 1000）手动运行的 [GitHub APK release #47623738831](https://github.com/Sumire-no-kai/Vesqen/actions/runs/47623738831)，所有者批准签名。APK SHA-256 `6c718c4eace32d6e87f0226ae1d5014b01736b37b9fcb921319030ddcf96c8ec`，与 `SHA256SUMS`、`release-manifest.json` 和草稿正文一致；证书 SHA-256 `743e96fc…6293`；aapt 显示 2.0.0-beta.1 / 1000，合并清单中没有 `requestLegacyExternalStorage`。
- iQOO 9 V2171A / Android 15（无线 adb，常驻的 5037 服务报 `No route to host`，改用单独的 5046 服务）：
  - 升级前：卸载第二个候选，重装 GitHub 版 1.2.0（`172110fc…`），不发送使用统计，在应用内允许读取音乐和通知，扫描出 112 首；Aira 播放至结束一次；Alive 收藏后暂停在 2:49（第 2 / 112 首）；收藏 Ambiguous Morality；新建歌单 Beta1Check 并加入 Aira。
  - 升级：`adb install -r`。第一次被 vivo 中止（`INSTALL_FAILED_ABORTED`），原因是手机上的 Vesqen Test 仍为严格模式，系统弹出“打开 Vesqen Test 来处理 JBL Flip 7”挡住了安装确认；取消后重装成功。versionCode 17 → 1000，firstInstallTime 不变，设备上 base.apk 的哈希为 `6c718c4e…c8ec`。
  - 升级后：`READ_MEDIA_AUDIO` 仍为 granted，第一次打开即显示完整曲库；收藏 2 首、歌单 Beta1Check 1 首、Aira“已播放 1 次”、第 2 / 112 首 Alive 停在 2:49 且已收藏、系统输出均保留。
  - 新文案：设置中“高级功能”显示“测试版免费”；高级功能页首行为“2.0 测试版期间高级功能免费，不计入试用期。”；选择严格 USB 时的说明为新文案。高级功能页另一句“2.0 起，高级功能可以免费试用 7 天……”仍是旧说法，留到 beta.2。
  - 严格 USB（JBL Flip 7）：USB 直接输出说明和系统授权框后接管 DAC，48 kHz / 24 位 FLAC 为 `BIT-PERFECT ACTIVE`，硬件音量 −30.1 dB；暂停后 0.65 秒归还 DAC。改回系统输出后播放正常。拖动、换曲和 96 kHz 拒绝已在上一候选上验证，本候选与上一候选只差字符串。
- 结论：安装、versionCode 增大的同签名升级和数据保留通过（Android 15，从 GitHub 版 1.2.0 升级），升级后读取音乐的权限保留。
