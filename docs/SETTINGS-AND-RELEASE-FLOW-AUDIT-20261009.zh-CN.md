# GeekPlay 设置归属与 R2 发布流程实施手册

日期：2026-10-09

## 1. 基线、边界与发布门禁

- 仓库：`cuckoohello/geekplay`
- 开发分支：`fix/carlife-cl207-profile-fallback`
- 目标基线：`9dfed08e7382609822bcf0d83d65667b27fb24aa`
- 当前版本：`versionName=0.2.94`、`versionCode=104`
- 本轮允许：修改代码、测试、文档，生成本地 APK，提交并推送到 Draft PR #7。
- 本轮禁止：合并 PR、创建或移动 tag、运行 R2 发布 workflow、覆盖
  `geekplay/latest.json`。
- R2 对象名目标：`release/geekplay/geekplay-<versionName>.apk`。文件名只包含产品名和
  版本号，不再包含 `releaseTag` 或功能后缀。
- 本地 APK 只保留在 Gradle 输出目录；不再由 `assembleDebug` 自动复制到仓库根目录。

## 2. 数据流

### 2.1 设置

```text
GeekPlayActivity 设置控件
  -> AirPlayPersistence / GKUI Settings.System
  -> 会话创建时读取
  -> CarPlayHostActivity / CarLifeHostActivity / CarLife session
  -> AirPlay、CarLife 或 Android/车机系统行为
```

设置归属以运行时消费者为准，不以旧偏好键中的 `carplay_` 名称或 UI 历史文案为准。
为兼容已安装版本，本轮不迁移已有偏好键。

### 2.2 发布说明

```text
common/src/main/assets/geekplay-release-notes.json
  -> 打包进 APK
  -> App“软件更新”显示当前已安装版本变更
  -> release-r2.yml 从已签名 APK 解出同一 JSON
  -> 按 APK versionName 选取发布说明
  -> create_update_manifest.py 生成 latest.json
```

发布说明只有一个来源。workflow 不再接收手工英文/中文发布说明，避免 APK 内文案与
`latest.json` 漂移。

## 3. 全量设置归属审计

| 页面 / 设置 | 持久化或系统字段 | 归属 | 运行时证据 | 处理 |
| --- | --- | --- | --- | --- |
| 连接 / 总协议范围 | `projection_protocol_mode` | 应用系统 | `ProjectionProtocolMode` 同时约束两种协议入口 | 保留在系统页 |
| 连接 / 有线开关 | `wired_enabled` | 双协议 | `GeekPlayActivity.buildWideConnectionSettings` 路由 CarPlay 与 CarLife USB | 保留 |
| 连接 / 有线协议 | `wired_projection_mode` | 双协议 | `UsbProjectionDeviceClassifier` 选择 CarPlay/CarLife | 保留 |
| 连接 / 无线开关 | `wireless_enabled` | 双协议 | 同一开关启动 CarPlay 或 CarLife 无线会话 | 保留 |
| 连接 / 无线协议 | `wireless_projection_mode` | 双协议 | `WirelessProjectionMode.CARPLAY/CARLIFE` | 保留 |
| 连接 / CarPlay 网络方式 | `wireless_hotspot_mode` | CarPlay 独享 | CarPlay hotspot/P2P backend | 保持协议上下文 |
| 连接 / CarLife 网络方式 | `wireless_carlife_network_mode` | CarLife 独享 | `WirelessCarLifeController` hotspot/P2P 路由 | 保持协议上下文 |
| 连接 / 热点凭据 | `manual_hotspot_*` | 当前所选无线协议 | 两协议的手动热点保存入口共用凭据 | 文案改为投屏通用 |
| 连接 / 已连接与记住设备 | 两套 CarPlay/CarLife 设备键 | 各协议独享 | 两套设备列表和自动连接入口分离 | 保留明确协议名称 |
| 驾驶 / E01 原车语音键唤醒 Siri | `steering_wheel_siri_enabled` | CarPlay 独享 | `GeelyVrKeyReceiver` 只调用 CarPlay Siri | 放入“CarPlay 控制” |
| 驾驶 / 右舵车 | `right_hand_drive` | CarPlay 独享 | 写入 AirPlay `rightHandDrive` | 放入“CarPlay 控制” |
| 驾驶 / 日间行车灯 | GKUI RPC，无 App 偏好 | 车机系统 | `E01DaytimeRunningLightController` | 保持“车辆灯光” |
| 驾驶 / HUD 导航提示 | `hud_enabled` | 双协议 | `CarPlayController` 与 `AndroidCarLifeHudFactory` 均读取 | 放入“投屏集成” |
| 驾驶 / 位置上报 | `location_reporting_enabled` | 双协议 | iAP2 location 与 CarLife GPS module 均读取 | 保持手机通用文案 |
| 驾驶 / 可学习方控 | `steering_wheel_key_mappings` | 双协议 | `CarPlayHostActivity` 与 `CarLifeHostActivity` 均消费 | Siri 命令改称“语音助手” |
| 画面 / 昼夜模式 | `carplay_theme_mode` | 双协议 | CarPlay dark mode；CarLife `98424` 发送 0/1 | 放入“投屏窗口” |
| 画面 / 系统栏 | `hide_top_bar`、`hide_bottom_bar` | 双协议 | 两个 Host 均调用 `applyProjectionSystemBars` | 放入“投屏窗口” |
| 画面 / 图标与文字大小 | `ui_scale_percent` | CarPlay 独享 | 仅 `CarPlayHostActivity` 计算 AirPlay canvas | 放入“CarPlay 画面” |
| 画面 / 分辨率 | `display_scale_tenths` | CarPlay 独享 | 仅 AirPlay display 协商读取 | 放入“CarPlay 画面” |
| 画面 / 帧率 | `display_fps` | CarPlay 独享 | 仅 AirPlay `maxFPS` 与帧调度读取 | 放入“CarPlay 画面” |
| 画面 / 流畅视频 | `smooth_video` | CarPlay 独享 | 仅 CarPlay Surface/pacing 路径读取 | 放入“CarPlay 画面” |
| 画面 / HEVC | `hevc_enabled` | CarPlay 独享 | 仅 AirPlay codec 协商读取 | 放入“CarPlay 画面” |
| 显示校准 / 物理尺寸 | `display_physical_size_basis`、`display_width_physical_mm` | CarPlay 独享 | 仅 AirPlay display physical size 使用 | 子页明确标记 CarPlay |
| 显示校准 / 安全区域 | `safe_area_*` | CarPlay 独享 | 仅 AirPlay viewArea/safeArea 使用 | 子页明确标记 CarPlay |
| 显示校准 / HEVC 软件解码 | `hevc_software_decoder` | CarPlay 独享 | 仅 `CarPlayHostActivity` 读取 | 子页明确标记 CarPlay |
| 声音 / 媒体传输 | `media_audio_transport` | CarPlay 独享 | 仅 CarPlay AirPlay/蓝牙声明读取 | 标记“CarPlay 音频传输” |
| 声音 / 电话传输 | `phone_audio_transport` | CarPlay 独享 | 仅 CarPlay AirPlay/蓝牙声明读取 | 标记“CarPlay 音频传输” |
| 声音 / 导航压低音乐 | App 偏好或 GKUI `NAVI_MIX_SWITCH` | 双协议 | CarPlay 已读取；CarLife TTS 当前硬编码 MAY_DUCK | CarLife 改为读取同一策略 |
| 高级音频 / 媒体输出流 | `media_audio_stream_type` | 双协议 | CarPlay sink 与 `CarLifeProjection` 均读取 | 放入“投屏输出声道” |
| 高级音频 / 语音助手输出流 | `assistant_audio_stream_type` | 双协议 | CarPlay Siri 与 CarLife VR 均读取 | 放入“投屏输出声道” |
| 高级音频 / 导航输出流 | `navigation_audio_stream_type` | 双协议 | CarPlay navigation 与 CarLife TTS 均读取 | 放入“投屏输出声道” |
| 高级音频 / 电话输出流 | `phone_audio_stream_type` | CarPlay 独享 | CarLife 没有电话 PCM channel 消费者 | 独立放入“CarPlay 电话” |
| 高级音频 / 主媒体缓冲 | `main_media_audio_buffer_duration_ms` | CarPlay 独享 | 仅 CarPlay media sink 读取 | 标记 CarPlay |
| 高级音频 / AAOS 映射 | `advanced_audio_channel_mapping` | CarPlay 独享 | 仅 CarPlay AirPlay 类型到 AAOS 总线映射读取 | 标记 CarPlay |
| 系统 / 开机启动 | `auto_start_on_boot` | 应用系统 | 启动接收器行为，与协议无关 | 保留 |
| 系统 / 打开后自动连接 | `geekplay.auto_connect` | 双协议 | 按启用的协议和传输方式启动 | 保留投屏通用文案 |
| 系统 / 语言 | `app_language` | 应用系统 | 两个 Host 和设置页均包装 Context | 保留 |
| 系统 / CarPlay 车机显示 | `carplay_vehicle_name`、图标文件 | CarPlay 独享 | iAP2/AirPlay identity 使用 | 保留明确 CarPlay 名称 |
| 诊断 / 媒体性能 | `media_metrics_enabled` | CarPlay 独享 | 仅 `CarPlayHostActivity` 创建 overlay | 标记 CarPlay |
| 诊断 / 音频诊断 | `audio_diagnostics_enabled` | CarPlay 独享 | 仅 `CarPlayMediaEngine` 读取 | 标记 CarPlay |
| 诊断 / 车机信息、报告、GOC 恢复 | 无或车机状态 | 应用/车机系统 | 不改变协议会话设置 | 保留 |
| 系统 / 软件更新 | manifest URL | 应用系统 | `AppUpdateManager` | 增加当前 APK 内置变更 |

## 4. 变更矩阵

| 对象 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| Debug 构建产物 | `assembleDebug` 强制执行 `mirrorApkToRepositoryRoot`，根目录同名文件会让构建失败 | 只生成到 `mobile/build/outputs/apk/debug/` | 根目录镜像属于旧的手工交付流程 | 本地构建可重复；不覆盖已有根目录 APK |
| APK 文件名 | `geekplay-<version>-<releaseTag>.apk` | `geekplay-<version>.apk` | R2 对象按版本唯一，功能标签不再参与发布身份 | R2 URL 简化；同版本不同字节仍被拒绝 |
| R2 发布说明 | workflow_dispatch 手工输入，缺省生成占位句 | 从已签名 APK 内的 JSON 读取当前版本 | APK 与更新清单使用同一来源 | 缺失、重复或空说明时发布失败 |
| App 当前版本说明 | 只显示远端新版本说明 | 软件更新区同时显示当前已安装版本变更 | APK 自描述，离线可查 | 不触发网络访问 |
| 画面分组 | 双协议与 CarPlay 独享项混在“中控画面” | “投屏窗口”与“CarPlay 画面”分开 | 明确作用域 | 偏好键和值不变 |
| 显示校准 | 名称未说明协议 | “CarPlay 显示校准” | 物理尺寸/安全区只参与 AirPlay 声明 | 行为不变 |
| 音频分组 | 传输、共享输出、CarPlay 缓冲混排 | “CarPlay 音频传输”“投屏导航”“投屏输出声道”“CarPlay 电话/媒体调优” | 运行时消费者不同 | 偏好键和值不变 |
| CarLife 导航焦点 | TTS 始终 MAY_DUCK | 使用同一导航混音策略；GKUI 仍始终 MAY_DUCK | 让共享设置真实生效 | 标准 Android 关闭时 CarLife TTS 不抢焦点 |
| 方控语音命令 | 共享映射显示为 Siri | 显示为“语音助手” | CarLife 实际发送 VOICE_START/STOP | E01 专用 Siri 开关仍明确为 CarPlay |
| 权限和 Wi-Fi Direct 文案 | 部分只写 CarPlay/iPhone | 对共享入口使用投屏/手机通用措辞 | 同一入口已支持 CarLife | 不改变权限请求 |
| CarPlay 诊断开关 | 放在通用“诊断”内 | 分组/文案明确为 CarPlay 诊断 | 当前无 CarLife 消费者 | 不扩展诊断行为 |

## 5. 实施步骤

1. 删除 `MirrorApk` 类型、`mirrorApkToRepositoryRoot` 任务和 `releaseTag`，统一 Gradle
   输出名。
2. 新增并校验 APK 内置发布说明 JSON；为解析、版本匹配、重复版本和空说明补测试。
3. 在软件更新区显示当前版本说明；release workflow 从 APK 解出并验证同一文件。
4. 按第 3 节重排设置分组与文案，不重命名偏好键，不清空用户设置。
5. 将 CarLife TTS 的音频焦点改为同一导航策略，保留 GKUI 固定 duck 规则。
6. 更新 Robolectric 设置测试、Python 发布清单测试和构建文档。
7. 生成 1920×720 与 800×480 设置截图，逐页检查截断、重叠、滚动与分组。
8. 执行全量单测、lint、debug/release 构建及 APK 内容、签名和 SHA-256 验证。
9. 只提交并推送当前开发分支，更新 Draft PR #7；不执行发布动作。

## 6. 注意事项

- `carplay_theme_mode` 等历史键名保持不变，UI 归属修正不等于数据迁移。
- CarLife 昼夜消息只发送协议值 0/1；自动模式在车机端解析成当前日/夜状态。
- GKUI 的导航设置写入精确字段 `Settings.System["NAVI_MIX_SWITCH"]`，目标值
  `0=直通`、`1=自动混音`；运行时音频焦点仍固定为 MAY_DUCK。
- 发布说明 JSON 不包含密钥、证书、设备标识或运行日志。
- workflow 必须先验证 APK、内置发布说明、签名、MFi 资产和公网 APK 字节，再替换
  `latest.json`。
- 已存在的根目录历史 APK 不删除、不覆盖，也不加入 Git。

## 7. 回滚方案

### 7.1 代码回滚

- 在未提交状态下，仅反向应用本轮涉及文件的补丁；不得清理用户其他改动。
- 提交后使用新的反向提交恢复，不改写 Draft PR 分支历史。
- 设置 UI 回滚不需要迁移数据，因为偏好键和值保持不变。
- CarLife 导航焦点回滚点为 `AndroidCarLifeAudioRenderer` 的 TTS `focusGain` 参数。

### 7.2 发布回滚

- 本轮不发布，因此不产生 R2 远端回滚。
- 后续正式发布若 APK 上传前失败：R2 无变化。
- APK 已上传但 `latest.json` 尚未替换：客户端仍看到旧版本。
- `latest.json` 已替换后需回滚：用上一保留版本的已验证元数据覆盖
  `geekplay/latest.json`；不得覆盖不可变版本 APK。

## 8. 验收清单

### 8.1 静态与单测

- [x] `git rev-parse HEAD` 的开发基线可追溯，远端分支同步。
- [x] 运行代码与构建脚本无 `MirrorApk`、`mirrorApkToRepositoryRoot`、`releaseTag`。
- [x] debug/release APK 均名为 `geekplay-0.2.94.apk`。
- [x] APK 包含且仅包含一份 `assets/geekplay-release-notes.json`。
- [x] 内置清单恰有一个 `0.2.94` 条目，中英文说明均非空。
- [x] Python manifest 测试验证 `latest.json.releaseNotes` 来自内置清单。
- [x] CarLife TTS：标准 Android 关闭/开启分别为无焦点/MAY_DUCK；GKUI 始终
  MAY_DUCK；媒体无焦点、语音助手 TRANSIENT 不变。
- [x] CarLife 昼夜首次 Established 发送一次，状态变化发送，重复状态不发送，载荷
  只出现 0/1。
- [x] 所有设置项均能对应第 3 节的消费者，不存在无运行时消费者却声称双协议的文案。

### 8.2 UI

- [x] 1920×720：连接、驾驶、画面、声音、系统及全部子页逐页截图。
- [x] 800×480：同上逐页截图并验证可滚动到最后一项。
- [x] “投屏窗口”只放双协议窗口项；“CarPlay 画面/校准”只放 CarPlay 项。
- [x] 音频共享输出与 CarPlay 独享传输、电话、缓冲、AAOS 映射分组清晰。
- [x] 可学习方控显示“语音助手”，E01 专用开关仍明确是 CarPlay/Siri。
- [x] 中英文文本无截断、无重叠、无控件高度跳动。

### 8.3 构建与 APK

- [x] `python3 -m unittest scripts/test_create_update_manifest.py`
- [x] `./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest`
- [x] `./gradlew :mobile:lintDebug :mobile:assembleDebug`
- [x] 使用本地 release 签名输入执行 `:mobile:lintRelease :mobile:assembleRelease`
- [x] `apksigner verify --verbose --print-certs` 指纹为固定发布签名线。
- [x] APK 内 `offline-mfi/identity.pk8`、`certificate.p7b` 与本地输入逐字节一致。
- [x] APK 不包含 JKS、PKCS#12、PEM 或额外私钥容器。
- [x] 记录最终 APK SHA-256、大小、版本号和文件路径。

### 8.4 发布门禁

- [x] Draft PR #7 保持 Draft。
- [x] 未创建 tag、未合并、未运行 `release-r2.yml`。
- [ ] E01 实车完成连续三次无线 CarLife 重连且无 `CL-207/CL-208` 后，才可另行请求发布。

## 9. 阶段性本地验收结果

以下记录对应设置归属与发布链路阶段；后续设置侧栏和性能提交会改变 APK 内容与内嵌
Git revision，最终分支产物以 Draft PR #7 的最新验证记录为准。

- Python 发布清单测试：6 项通过。
- Android 单元测试：`common` 457 项、`shared` 352 项，0 failure、0 error。
- Debug 与 release lint：0 error。
- Debug APK：`mobile/build/outputs/apk/debug/geekplay-0.2.94.apk`，
  SHA-256 `e22963fe3d885fc6e4be0fdf0ced5ab78a6a2d136ecb4d30b73c1508d8a984a2`。
- Release APK：`mobile/build/outputs/apk/release/geekplay-0.2.94.apk`，
  `7,936,202` bytes，SHA-256
  `153e995b23ba28b3879b68acaba310c3e3ea114e4ea8a50b81e53b45db1c537f`。
- 两个 APK 均为 `com.shihab.geekplay`、`104 / 0.2.94`、`minSdk 21`，
  v1/v2 签名通过，证书 SHA-256 为
  `1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871`。
- Release APK 内更新地址为
  `https://pub-3a716fcb07b84097b5d38cf6137cded1.r2.dev/geekplay/latest.json`。
- 截图输出位于 `common/build/reports/settings-*.png`；已人工查看中英文
  1920×720 与 800×480 关键页面。
- GitHub Android checks 运行 `37880644100` 成功；PR #7 继续保持 Draft。
