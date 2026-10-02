# 上游迁移验证记录

基线、来源、操作步骤、变更矩阵和回滚见 `UPSTREAM-MIGRATION-20261001.zh-CN.md`。
所有命令在独立工作区执行，使用本机 Android SDK；开发机结果不代表真车稳定性。

## Step5：无线控制期限

- 范围：`Iap2WirelessControlClient.run`，保留 E01 车辆状态上报。
- 静态问题：原 60 秒 deadline 在鉴权后仍约束控制循环；退出后调用者拆除 AirPlay。
- 新增用例：通过真实 iAP2 内存双向链路完成建链，越过建链期限后仍回复 0x4301 并转发未知帧；无响应手机仍在建链阶段超时。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*Iap2WirelessControlClientTest'`，退出码 0，7 个用例通过，`all-pass`，无测试修正。
- 上述缺陷为源码和上游修复证据，未对原版本执行红测，不标记为“原版本测试实锤”。

## Step5：双向隧道和交接

- 范围：Type-130 双向桥接、SETUP flush 顺序、无线会话归属和资源关闭。
- 新增用例：SETUP 响应在启动回调执行时已可从 TCP 对端读取；事件通道未就绪时有界返回；回包后才接入 relay；分片读取和超时；回包前 TEARDOWN 取消 relay；出站消息和关闭后拒绝发送。
- 状态用例：无 Wi-Fi 证据不能保活；有 RECORD/首帧时无需 Type-130；请求和 tunnel-ready 以任意顺序到达时正确释放蓝牙；仅请求为临时证据；旧会话不能设置证据或结束当前会话。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*CarPlayMediaEngineTest' --tests '*WirelessHandoffStateTest' --tests '*Iap2WirelessControlClientTest' --tests '*AirPlaySessionIapTest'`，退出码 0，22 个用例通过，`all-pass`。
- 修改资源关闭的并发边界后重新验证，新增 TCP 顺序用例后再次验证，均退出码 0；没有降低断言。
- 完整 GOC/Android 网络驱动、后台回调时序和长时间保活仍需真车验证。收到真实 AirPlay 结束或已建立的 iAP2 隧道失败时仍报告失败并释放资源。

## Step5：H.264 解码配置回退

- 范围：`AndroidMediaSink.VideoDecoder.configureDecoder`；DiPlay `260a5a0` 的调优格式 → 最小格式 → 软件解码器序列。
- API 21 适配：API 29 起使用 `isSoftwareOnly`，早期系统仅识别已知平台软件 codec 名称；`KEY_PRIORITY` / `KEY_LOW_LATENCY` 保留 API 版本判断。H.265 继续使用原单次配置路径。
- 新增用例：每个回退层级成功；创建失败和所有层级失败；配置失败后的释放；释放失败保留原始错误；致命错误立即抛出；旧系统 codec 名称识别和去重。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*VideoDecoderFallbackTest' --tests '*MediaCodecSupportTest' --tests '*VideoDecodeQueueTest' --tests '*VideoReferenceChainTest'`，退出码 0。实际执行的三个测试类共 15 个用例通过（引用链用例位于队列测试，仓库没有单独的 `VideoReferenceChainTest` 类）。
- 增补释放失败场景后重跑，退出码 0，`all-pass`，没有编译或用例失败。
- 测试验证选择顺序、资源所有权和字节转换；车机厂商 MediaCodec 的实际配置/画面效果仍需真机确认。

## Step5：接收与播放诊断

- 范围：DiPlay `b946745` 的 RTP 连续性/接收间隔/处理耗时与播放队列时间线，xcertplay `0c583ef` 的 FPS/本机视频延迟曲线和 PCM/硬件时间戳估算，`9b3f53b` 的独立音频诊断开关。
- E01 适配：保留 API 21 的三参数 `AudioTrack.write` 与旧构造路径；`underrunCount`、路由设备和缓冲帧数按 SDK 检测；厂商时间戳/诊断接口异常不终止音频。播放头按无符号 32 位计数展开。旧/重复 RTP 包不覆盖前进序列对应的时间戳。
- 诊断默认关闭。新增统计仅输出计数/耗时；移除视频首包原文字节和 event command 原文 trace，iAPSendMessage 仅记录类型、序号、长度。既有显式文件标记控制的音频 capture 不由本开关启用。
- UI：「设置 → 诊断」新增媒体延迟监视器、音频诊断；监视器每 200ms 刷新，显示 30 秒曲线。视频是 sink 收帧到交给 Surface 的本机耗时，硬件音频是 AudioTrack 时间戳估算，均不是端到端延迟。
- 新增用例：RTP 回绕/丢包/重复/乱序/无序号、五秒窗口和关闭输出、unsigned 时间戳、日志回调异常隔离；真实 UDP 加密音频收发与关闭摘要；帧率窗口、无效时钟数据、PCM 和可选硬件估算、有限环形历史、开关重置、播放头回绕与写入错误/丢包；设置默认关闭和独立持久化。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*StreamReceiveStatsTest' --tests '*MediaMetricsMonitorTest' :common:testDebugUnitTest --tests '*CarPlayFeaturePersistenceTest' --tests '*DiagnosticRedactorTest'` 首轮 19 个用例退出码 0；补充真实 UDP 与整理接收方法后同命令 20 个用例退出码 0，`all-pass`。无编译/用例失败，未调整期望绕过问题。
- 曲线的真实帧率、厂商时间戳精度和欠载数据需真车确认；UI 截图统一在末轮验收。

## Step5：音频隔离、输出预览与共享焦点

> 本节记录迁移时的历史实现。自 0.2.25 起，共享焦点开关已删除：媒体不申请焦点，
> 电话/Siri 固定申请 transient 焦点，导航独立使用原厂模式 1/3。

- 范围：DiPlay `e0aa67a`。接收器、反馈、capture、renderer、microphone 按 `session/type/audioType` 独立管理；替换同一用途时同步屏蔽旧 receiver 的迟到回调，session 关闭仅释放自己的资源。活动通知按 type 聚合，避免一个用途停止时误撤销 E01 导航焦点；UDP 接收缓冲增至 512 KiB，capture 文件增加唯一后缀。
- 输出：媒体 0 自动、1–10 标准 STREAM；导航沿用 E01 0–18 与默认 10，不把导航 0 重新解释为自动。显式导航路由在较新 Android 也使用 legacy AudioTrack；不支持的 ROM 路由回退到 usage。保留 E01 导航测试音、Alfus、方控；汽车映射下 compatibility 属于媒体，default/alert 属于导航，与该上游一致。
- 焦点：默认关闭，所有非导航输出共用一次请求；API 21 使用兼容的经典 AudioManager 接口，电话 > Siri > 音乐；导航继续独立的 E01 焦点/混音策略。试听自动或选定媒体输出，暂停页面/另开试听会停止并释放 Track 和焦点，投屏连接期间禁止试听。
- 新增用例：真实加密 UDP 验证多用途/多 type/跨 session 并存、反馈归属、局部 teardown、同用途替换、无效 SETUP 不撤销有效流、电话/Siri 麦克风独立启停；活动通知聚合、共享焦点/优先级/duck/拒绝/异常/关闭，以及输出设置上下界与持久化。
- 生成 → 验证命令：`:shared:testDebugUnitTest --tests '*CarPlayMediaEngineTest' --tests '*AndroidMediaSinkStateTest' --tests '*AudioFocusCoordinatorTest' --tests '*AudioChannelMappingTest' --tests '*NavigationAudioRouteTest' --tests '*StreamReceiveStatsTest' :common:testDebugUnitTest --tests '*CarPlayFeaturePersistenceTest' --tests '*NavigationAudio*Test'`。
- 第 1 轮退出 1，`test-infra-error`：3 个新增音频 SETUP 测试命中 JVM stub 的 `Log.i not mocked`。添加仓库既有 Robolectric 4.17 测试依赖；第 2 轮退出 1，`test-infra-error`：该版本不提供 API 21。改用仓库现有 API 29 环境，第 3 轮退出 0，shared 25 + common 24 = 49 个用例通过。未修改行为断言绕过生产问题；原版本没有执行红测，不宣称测试实锤旧缺陷。
- API 21 尚未运行设备验证；最终 lint 检查 API 可用性，不能把 API 29 的 Robolectric 运行记成 API 21 验收。
- 试听专项：`:common:testDebugUnitTest --tests '*AudioChannelPreviewTest'` 首轮退出 1，测试替身的旧 `getStreamType()` 返回 -1；改为校验 AudioTrack 最终使用的 usage（媒体 / SYSTEM 提示音），并精确比较本次焦点监听器。第 2 轮退出 0，2 个用例通过：自动/指定输出确实收到 PCM、取消释放 Track/本次焦点、焦点拒绝报错并释放。没有弱化路由和资源断言。该组累计 51 个通过用例。

## Step5：主媒体缓冲

- 范围：xcertplay `7eb08ff` + `17c9243`，连同遗漏的 `MainMediaAudioBuffer` 源文件和边界规则迁移。100–1000ms、100ms 步进、默认 100ms，夹取上下界后按最近档位取整；只作用于 type 100/102、audioType=media，保持最新 xcertplay 的明确范围。
- 结合 DiPlay 的主媒体预缓冲/容量余量策略：配置值作为起播蓄积量，容量另留 200ms，仍遵守原系统最小容量；电话、Siri、导航、compatibility 和其他 type 继续原小缓冲。主媒体确实发生欠载且输入/硬件队列均排空时只暂停重新蓄积，不 flush、不重置播放时钟。API 21/22 无 underrun 计数，使用输入队列与已播放 PCM 均排空的条件。
- API 21 适配：预缓冲使用 API 21 已提供的 ByteBuffer 非阻塞写；较新系统另按实际容量下调起播阈值。如果 ROM 提供小于请求值的容量而返回零写入，已蓄积数据直接起播后继续写，避免暂停状态下写满阻塞。设备实际容量/欠载和该兼容路径仍需真机验证。
- 新增用例：所有 10 档、半档取整、极值夹取、PCM16 大整数不溢出、无效格式、系统容量下限、小/未知/正常容量起播阈值、非媒体/其他 type 不受影响、排空/非排空重缓冲与播放头回绕；持久化键与读写档位一致。Robolectric AudioTrack 集成验证 300ms 主媒体在 200ms PCM 时不播放、补至 300ms 才播放，1000ms 设置不延迟电话/Siri/导航/其他 type。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*MainMediaAudioBufferTest' --tests '*AndroidMediaSinkAudioTest' --tests '*MediaMetricsMonitorTest' :common:testDebugUnitTest --tests '*CarPlayFeaturePersistenceTest'`，首轮退出码 0，shared 13 + common 9 = 22 个用例通过，`all-pass`，无修正。

## Step5：定位连续上报

- 范围：DiPlay `82bf357`、`1c72c0b`、`a2527b1`。每次 `WirelessRun` 独享请求状态，蓝牙记录订阅、Wi-Fi 无需再次收到 START 即继续；有线与无线共用上报器，每条链路最多每秒尝试一次，首次请求立即发送。E01 本地 provider、Calendar 时间实现与车辆状态报告保持原样。
- 补足上游单向 STOP 的边界：任一链路 STOP 都清除共享请求，另一条在下一次 tick 停止，即使 provider 仍缓存旧位置；Wi-Fi 自己收到 START 后同样服从远端 STOP。重复 START 不绕过节流；重新 START 可明确恢复。只记录请求参数 ID，不输出坐标。蓝牙退出不停止另一条仍使用的 provider，仍由 controller 统一关闭。
- 新增用例：蓝牙请求记录、Wi-Fi 接管/迟到请求、独立会话隔离、双向 STOP、Wi-Fi 自己 START 后的远端 STOP/显式重启、突发 tick/重复 START、精确 999/1000ms 边界、有线节流、空位置/无 provider/启动失败与重试、未知帧和损坏选择参数；真实内存双向 iAP2 验证两个控制客户端顺序接管且第二个无需 START。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*Iap2Location*Test' --tests '*Iap2WirelessControlClientTest' --tests '*Iap2WiredControlClientTest' --tests '*Iap2VehicleStatus*Test'`，首轮退出码 0，27 个用例通过，`all-pass`，无修正。上游 USB 复用属于定位组范围，保留 wired 的 deadline 和 finally 释放。

## Step6：完整验证与页面检查

- 覆盖率：项目和用户均未设置数值门禁，`EXEC_SOURCE` 为空；依 bits-unit-test-gen 规则将 `CHECK_COV_MODE` 设为 `skip`，不生成伪精确覆盖率数字。
- 完整命令：`:shared:testDebugUnitTest :common:testDebugUnitTest :mobile:lintDebug`，退出码 0。shared 225 项、common 112 项，共 337 项测试全部通过，无失败、错误或跳过。
- lint 报告：`mobile/build/reports/lint-results-debug.html`，0 error、3 warning。两条来自 Gradle 缓存内测试依赖的 `TrustAllX509TrustManager`，一条是未修改的 `mobile/src/main/AndroidManifest.xml:5` 缺 Android 12 `dataExtractionRules`；均不属于本迁移生产代码。
- 1920×720 Robolectric Native 页面验证：音频输出/试听/共享焦点、主媒体缓冲、原 E01 导航声道以及媒体延迟/音频诊断控件均存在、可滚动到完整可见区域，截图非空且逐张人工检查无文字截断和控件重叠。
- 截图：`common/build/reports/migration-audio-output.png`、`migration-audio-buffer.png`、`migration-audio-navigation.png`、`migration-diagnostics.png`。它们是开发机 API 28 UI 渲染，不冒充 API 21 真机截图。
- `adb devices -l` 无设备；API 21 实机兼容、厂商 AudioTrack/MediaCodec、GOC/热点以及 30 分钟无线稳定性仍待真车。
- GOC 保持性：`E01GocFirmwareManager.kt` 和 `gocsdk-spp-uuid128-v2` 相对 `66917a9` 无差异；完整任务同时执行 `verifyGocPayload`，SHA-256 门禁通过。

## Step7：合回与发布验证

- bits-unit-test-gen：`utree flush` 退出码 0；本轮有有效新增测试，`FAILED_REASON` 为空。非 Flux/PIPELINE 执行，不生成额外 HTML/defects 文件。
- 合回：原工作区 `feat/e01-wireless-on-7b3667c` 在 `66917a9` 且 clean；以 `git merge --ff-only feat/e01-upstream-migration-20261001` 合回，未覆盖 staged/unstaged 内容。发布配置提交为 `a8e1212`。
- APK：`geekplay-0.2.12-upstream-wireless.apk`，8,823,814 bytes，SHA-256 `e852412eafac711aa08872bb25b36a019ca2dd62db0c4139161a0a91ddcc54de`。
- manifest：包名 `com.shihab.geekplay`，`versionCode=22`，`versionName=0.2.12`，`minSdk=21`，`targetSdk=37`。
- 签名：`apksigner verify --verbose --print-certs` 退出码 0，v1=true、v2=true，单一 Android Debug signer。
- 本地鉴权：APK 仅包含 `assets/offline-mfi/identity.pk8` 和 `certificate.p7b` 两个鉴权文件，分别与 `.private/auth-assets/offline-mfi/` 来源逐字节一致；不记录或提交其内容。
- GOC：APK 内 `assets/e01-goc/gocsdk-spp-uuid128-v2` SHA-256 为 `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
- 公开树：`python3 scripts/check_public_tree.py` 通过，无凭据容器、私钥块或 APK 被 Git 跟踪。

## 仍待真车

- API 21 E01 上的固定热点与 Wi-Fi Direct 各稳定运行至少 30 分钟。
- 音乐、导航、Siri、电话、方控、HUD、返回系统页面，以及主动断连后的重连。
- 厂商 AudioTrack 声道/焦点/欠载表现、H.264 MediaCodec 回退、媒体诊断时间戳精度。
