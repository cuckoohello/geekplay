# 0.2.64 连接页信息层级 — 2026-10-06

- 删除连接页底部混排的自动连接与无线设置区域，让有线、无线状态区完整占据
  主工作区。
- 无线设置改为 CarPlay 标题栏内的 56dp 设置图标；CarLife 模式隐藏该入口。
- 将“车机启动后打开”和“打开后自动连接 CarPlay”移至系统页的启动行为分组，
  保留原有偏好键和值。
- 800×480 紧凑视口改为有线、无线纵向滚动分区，避免协议按钮和标题被压缩。

# 0.2.63 无线协议二选一 — 2026-10-06

- 连接设置恢复为“有线/无线”两栏；无线共用一个总开关，只提供
  CarPlay、CarLife 两个显式协议选项，不做自动协议识别。
- 删除无线 CarLife 手动连接按钮；选择 CarLife 后开启无线，或以该配置冷启动
  GeekPlay，会直接开启车机热点并进入 UDP 自动发现等待页。
- 无线 CarPlay Host、蓝牙自动连接和普通连接策略均受协议选择约束，选择
  CarLife 后不会误启动无线 CarPlay。

# 0.2.62 车机热点无线 CarLife — 2026-10-06

- 新增独立的无线 CarLife 开关和手动连接入口；不改变有线
  CarPlay/ICCOA/CarLife 四选一及无线 CarPlay 设置。
- 复用 GKUI SoftAP，CarLife SDK 使用参考实现的 `CONNECT_TYPE=5`，通过
  UDP `7999` 发现手机并复用七路 TCP、鉴权、H.264、音频与触控能力。
- 无线连接页复用有线 CarLife 视觉结构，新增热点准备、手机发现、网络掉线阶段，
  以及 `CL-104`、`CL-206`、`CL-303` 稳定错误码和静默掉线 watchdog。

# 0.2.61 有线 CarLife — 2026-10-06

- 有线协议增加 CarLife；自动模式将 Huawei/Honor 路由到 CarLife，其余现有
  Android 厂商继续使用 ICCOA，显式 CarLife 模式对所有非 Apple 手机尝试 CarLife。
- 以固定 SHA-256 隔离加载 CarLife SDK 2.1.8，接入 AOA、协议版本、鉴权、
  心跳、H.264、触控及媒体/TTS/语音音频，并适配现代 USB 权限与 Receiver 规则。
- 新增与 ICCOA 一致的 CarLife 连接页、阶段进度、脱敏详情、稳定 `CL-*` 错误码、
  重试和三协议会话互斥；Apple、单接口 U 盘和未知 AUTO 设备保持静默边界。

# 0.2.60 ICCOA 联通与诊断 — 2026-10-06

- 修正 WFD M5/M6 顺序，先回复 `wfd_trigger_method: SETUP` 的 `200 OK`，
  再发送 SETUP；AAC capability 对齐参考实现为 `0000000F`。
- 不再宣告未实现的 OVM control、standby/resume、麦克风和 voice wake；
  MEDIA/SENSOR 可选通道失败不再终止基础投屏主链。
- 为 USB、AOA、AUTH、CERT、CONTROL、RTSP、RTP 和首帧阶段增加稳定错误码，
  失败详情附带 controller phase、RTSP 阶段及 RTP/TS/视频计数。

# 0.2.59 ICCOA 重试恢复 — 2026-10-06

- 修复有线 ICCOA 失败页重试时丢失 AOA 重枚举信任窗口，导致仍连接的 Android
  手机被误报为 `Recognized Android phone is no longer attached`。
- 重试后扫描瞬时为空时等待 USB attach 事件，10 秒后仍无匹配设备才报告断开；
  未知通用 AOA 配件的冷启动静默过滤保持不变。
- 新增有线 ICCOA 与原版 Carlink APK 的静态对照审查文档，记录视频、音频、
  心跳、OVM control 与配对私钥等后续完善项。

# 0.2.58 历史兼容清理 — 2026-10-05

- 删除未引用的连接证明、热点状态、旧导航音频别名、异常类型、资源文件及旧
  GOC 管理页面文案，保留当前一键修复与原厂恢复能力。
- 媒体输出只使用 `media_audio_stream_type`，热点模式只接受当前枚举，车机名称
  只读取 `carplay_vehicle_name`；旧键与旧 schema 不再迁移或回写。
- 删除旧主页、GOC 页面和旧设置分类的专用路由；旧版本遗留值升级后按当前平台
  默认值处理。Android 5.1、GKUI/GOC、legacy SoftAP 与协议运行时 fallback 保持不变。

# 0.2.57 车机名称与图标收敛 — 2026-10-05

- CarPlay 设置只保留车机名称与车机图标，不再向用户暴露制造商、型号和
  OEM 标签等协议字段。
- iAP2 与 AirPlay 对外声明的制造商和型号统一固定为 `GeekPlay`；车机名称
  同时用于 iAP2 名称、AirPlay 名称和图标标签。
- GKUI 默认车机名称与图标继续使用 `GEELY`，普通 Android 默认使用
  `GeekPlay`；已有 OEM 标签首次升级时自动迁移为车机名称，旧偏好原值保留。

# 0.2.55 设置结构清理 — 2026-10-05

- 设置主分类统一为连接、画面、声音、驾驶与控制、系统；自动连接、开机启动与
  无线设置归入连接页。
- 新增显示校准、高级音频、CarPlay 身份、诊断与维护四个子页，将物理尺寸、
  安全区域、输出流、媒体缓冲、身份图标和诊断恢复工具按用途集中管理。
- 将全屏及顶部栏/底部栏开关合并为四档系统栏选项，继续复用原持久化字段，
  无需迁移既有设置。
- GPS 实时状态移入车机信息，驾驶与控制页只保留位置上报开关；删除无运行时
  消费者的调试日志开关及相关死代码。

# 0.2.54 统一页面主题 — 2026-10-05

- 设置页、有线/无线 CarPlay 连接页和有线 ICCOA 连接页统一使用同一套背景、
  侧栏、边框、强调色、正文、弱化文字和警告色常量。
- CarPlay 无画面背景同步为应用主背景色，消除连接阶段与投屏阶段的色调跳变。

# 0.2.53 ICCOA 关闭竞态闭环 — 2026-10-05

- 将认证服务、协议通道和 AOA multiplexer 的关闭状态改为不可逆，阻止
  close-before-start 及迟到 socket 发布重新占用旧会话资源。
- 媒体首帧与错误回调携带渲染会话代际；旧帧、旧错误和旧 codec 清理不再
  影响重试后的新连接。
- 会话密钥副本只在当前代际内发布，并在认证交接及所有关闭路径及时清零。

# 0.2.52 ICCOA 全链路加固与连接页品牌统一 — 2026-10-05

- 为 ICCOA USB、认证、控制和投屏状态机增加会话代际校验与分阶段超时，
  防止失败或重试后旧回调恢复已终止会话。
- 支持 USB Bulk OUT 短写续传，限制 AOA/UCar 单帧内存，并确保认证监听、
  RTSP、RTP、UIBC、编解码器和音频队列在关闭与重试时完整释放。
- 修复 MPEG-TS discontinuity、H.264 队列溢出恢复、AAC 能力声明和认证失败
  误删长期配对问题。
- 强制 CarPlay 与 ICCOA 会话互斥；仅 ICCOA 模式未连接 Android 手机时不再
  错误打开 CarPlay 页面，通用 AOA 配件不再由静态入口误接管。
- 补齐 Android 5.1 网络权限版本保护，并处理 Wi-Fi Direct 清理期间权限被撤销
  的异常路径，使 release lint 不再被既有权限告警阻断。
- 主设置页移除左上角 GeekPlay 标志；有线 CarPlay、无线 CarPlay 和有线
  ICCOA 连接页左栏统一显示 GeekPlay 图标与名称。

# 0.2.51 ICCOA AOA 会话恢复与诊断 — 2026-10-05

- 对已处于 AOA accessory 模式的遗留会话和重试路径执行一次 best-effort USB
  `resetDevice()`；当前 App 主动触发的正常 AOA 重枚举保持不变。
- 手机确认超时时显示已接收 AOA 帧数、已就绪及缺失的 RTSP/UIBC 端口，
  用于区分手机端未启动、单通道缺失和后续认证问题。
- 保留 AOA 8 字节 header 与 body 分两次 Bulk OUT 的参考实现边界。
- 首次改用 GeekPlay 本地专用正式发布证书签名；证书与旧 Debug 版本不同，
  首次迁移需卸载旧版后安装，后续版本必须保持同一正式签名。

# 0.2.28 Host network recovery — 2026-10-02

- Keep connection requests visible while Wi-Fi, hotspot, permission, configuration,
  or previous-session cleanup requires attention.
- Put recommended settings, permission, and GOC repair actions in the Host center
  column while keeping Retry now in the right column.
- Serialize recovery behind confirmed cleanup, reject stale notification/automatic
  launches after cancellation, and preserve the request across Host recreation.

# 0.2.27 GKUI navigation mixing — 2026-10-02

- Always request `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` for GKUI navigation
  playback, independent of the music-ducking switch.
- Read and write the GKUI `NAVI_MIX_SWITCH` system setting only from the
  navigation-audio settings UI; standard Android keeps the app preference.
- Keep standard Android behavior unchanged: disabled requests no navigation
  focus, while enabled requests duckable focus.

# 0.2.26 system-owned volume routing — 2026-10-02

- Remove every `Activity.setVolumeControlStream` call.
- Let Android/GKUI choose the hardware volume-key target exclusively from its
  active audio and focus policy.
- Keep playback stream selection and the fixed per-channel focus policy
  unchanged.

# 0.2.25 per-channel audio focus — 2026-10-02

- Remove the user-facing shared audio-focus switch and its persisted setting.
- Never request audio focus for CarPlay media; always request transient focus
  for phone and Siri on both GKUI and standard Android.
- Remove local response to external duck events and stop limiting preview
  tracks to 50% volume.

# 0.2.24 navigation focus policy — 2026-10-02

- Match the GE13 AMap two-mode behavior exposed by GeekPlay: direct mode uses
  original mode 1 semantics without requesting Android audio focus, while
  ducking mode uses `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` (3).
- Remove the unused transient-pause mode from navigation policy.
- Stop reading or writing the GKUI `NAVI_MIX_SWITCH` system setting and remove
  the associated privileged permission and OEM-only diagnostics.

# 0.2.21 platform-independent AMap HUD broadcast — 2026-10-02

- Renamed the HUD output adapter to `AmapHudBroadcastBridge`.
- Matched AMap Auto by sending `AUTONAVI_STANDARD_BROADCAST_SEND` as an implicit broadcast.
- Removed the GKUI runtime gate so the HUD switch works on any compatible Android head unit.
- Updated the HUD setting copy to describe the AMap in-car broadcast protocol.

# 0.2.20 head-unit hotspot credential interaction — 2026-10-02

- Open a prefilled hotspot name/password dialog when standard Android users select the head-unit hotspot, including when it is already selected.
- Save credentials and switch modes only after validation and explicit confirmation; cancellation leaves all prior values unchanged.
- Keep GKUI selection automatic without showing the manual credential dialog.
- Remove hotspot-channel controls and diagnostic display; standard Android now uses automatic band/channel detection internally.

# 0.2.19 hotspot and navigation routing correction — 2026-10-02

- Present exactly two wireless network choices on every head unit: head-unit hotspot and Wi-Fi Direct.
- Route the head-unit hotspot choice to automatic GKUI SoftAP control or manual standard-Android setup without exposing implementation details.
- Keep the selectable navigation stream range 0..18 on all head units.
- Continue restricting only Alfus, `NAVI_MIX_SWITCH` and hidden volume-control calls to GKUI.

# 0.2.18 generic Android head units — 2026-10-02

- Added one capability profile that isolates GKUI-only GOC, Root, navigation-audio, voice-key and diagnostic paths.
- Split wireless networking into GKUI legacy SoftAP, standard Wi-Fi Direct and user-owned manual hotspot modes.
- Added Android 6-12 location and Android 13+ Nearby Wi-Fi permission handling for Wi-Fi Direct.
- Routed standard Android navigation audio through public guidance attributes and audio focus while retaining the E01 custom stream path.
- Added generic Android Siri key mappings and kept the Geely VR broadcast restricted to GKUI.
- Changed unset standard-Android identity defaults and the default icon to GeekPlay while preserving GKUI defaults and saved user values.
- Kept the E01 HUD implementation unchanged and did not add a generic HUD.

# 0.2.17 dual Bluetooth backends — 2026-10-02

- Added session-stable wireless Bluetooth routing: GKUI system Bluetooth selects GOC, otherwise a standard Android adapter selects RFCOMM.
- Added bonded phone discovery, connected-device ordering, the iAP2 RFCOMM UUID, a 15-second connection timeout and a bounded close-aware byte stream.
- Required iAP2 link readiness before GOC compatibility validation can pass.
- Added Android 12+ Nearby devices permission handling and standard Bluetooth auto-connect broadcasts.
- Restricted ECARX HUD, E01 vehicle status and GOC firmware repair to the GKUI/GOC path.
- Preserved Android 5.1, the existing Wi-Fi/AirPlay/Type-130 handoff and local MFi packaging.

# Geely Android 5.1 wired branch

- Targeted the mobile APK at Geely Android 5.1+ head units (`minSdk 21`).
- Removed Android Auto, Android Automotive and unused Compose packaging.
- Added API 21-compatible USB, media, VPN, notification, location and pairing-code paths.
- Retained wired USB CarPlay and local software MFi authentication only.

# 0.1.0 release restored — 2026-09-25

- Rebuilt and signed the APK locally with explicitly supplied runtime authentication assets.
- Restored release downloads; no app behavior or version-code change from 0.1.0.
- Accessory identity remains in the APK only. No credential files enter Git or the source archive.
- Retained generated test identities and public-source credential checks.
- Source/CI builds omit runtime identity assets by default; local packaging requires an explicit external directory.

# Source reset — 2026-09-25

- Withdrew the 0.1.0 APK and removed its release tag.
- Reset the public branch after preserving restricted local incident records.
- Removed static synthetic test private keys; generate test identities at runtime.
- Removed automatic private-asset packaging and disabled the old release build script.
- Added a build guard rejecting credential asset files.
- Replaced the download site with a five-language suspension notice.

The APK was subsequently rebuilt and restored as described above. Existing copies cannot be recalled by a Git history reset.
