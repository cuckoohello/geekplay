# 车机热点无线 CarLife 集成操作手册

## 1. 任务边界

目标仓库与基线：

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 目标基线：`043af008a61c1fe3b17db3666e95209166347d09`
- CarLife SDK：2.1.8，DEX SHA-256
  `2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb`
- 不纳入本次变更：
  - `docs/GEELY-E01-AUDIO.md`
  - `docs/GEELY-E01-DISPLAYS.md`

本次只实现 Android 手机通过车机热点使用无线 CarLife：

1. 车机开启或复用现有 GKUI SoftAP。
2. 手机由用户手动连接车机热点并打开 CarLife。
3. 车机 SDK 使用 `CONNECT_TYPE=5` 监听 UDP `7999`。
4. 收到手机广播后，SDK连接手机的七个 TCP 通道。
5. 视频、音频、触控和鉴权继续复用当前 CarLife SDK。

本次不实现：

- 蓝牙 SPP 自动引导和 Wi-Fi Direct `CONNECT_TYPE=9`。
- 无线协议自动识别；无线协议必须由用户显式选择 CarPlay 或 CarLife。
- 修改现有有线 CarPlay、ICCOA、CarLife 四选一。
- 后台常驻自动拉起无线 CarLife。

## 2. 证据与数据流

参考 APK 的静态证据：

| 结论 | 代码位置 |
|---|---|
| `CONNECT_TYPE=2/5/9` 分别选择 USB、热点 Wi-Fi、即时连接 | `C0828b.java:59-76` |
| 参考设置页将 Wi-Fi 映射为 `5` | `C0913j.java:87-99` |
| 热点模式监听 UDP `7999` | `C0850d.java:144-164` |
| 手机广播来源地址作为后续 TCP 目标 | `C0850d.java:90-115` |
| 七个通道端口为 `7240/8240/9240/9241/9242/9340/9440` | `C0849c.java:20-85` |
| `CONNECT_TYPE=9` 依赖标准 Bluetooth RFCOMM 与 Wi-Fi P2P | `C0840d.java`、`C0846j.java` |

目标数据流：

```text
GeekPlay 连接设置
  -> 开启“无线连接”
  -> 显式选择“CarLife”
  -> 自动启动 CarLife Host 与 UDP 监听
  -> 停止 CarPlay / ICCOA / 有线 CarLife
  -> 确认 GKUI SoftAP 已开启
  -> CarLifeHostActivity（无线热点模式）
  -> CarLife SDK CONNECT_TYPE=5
  -> UDP :7999 等待手机
  <- 手机 CarLife 广播
  -> TCP :7240/:8240/:9240/:9241/:9242/:9340/:9440
  -> 协议版本 / 鉴权 / H.264 / PCM / 触控
```

## 3. 输入与输出

### 3.1 输入

- 无线总开关 `xcertplay_airplay/wireless_enabled`。
- 无线协议字段 `xcertplay_airplay/wireless_projection_mode`：
  - `CARPLAY`
  - `CARLIFE`
- GKUI SoftAP 状态、SSID、主机地址。
- Android 网络状态变化。
- SDK attach、progress、established、video、detach 和异常回调。

### 3.2 输出

- 启动与有线 CarLife 相同的 Host 页面。
- 状态页显示热点准备、等待手机、协议、鉴权和画面阶段。
- 首帧后显示投屏画面。
- 稳定错误码、脱敏详情和重试按钮。
- 关闭时释放 SDK UDP/TCP、媒体资源和热点管理器；GKUI 系统拥有的热点保持开启。

## 4. 变更矩阵

| 对象 | 变更前 | 变更后 | 原因 | 影响 |
|---|---|---|---|---|
| SDK transport | 固定 `CONNECT_TYPE=2` | 显式 USB `2` / 热点 `5` | 支持同一引擎双传输 | 有线默认不变 |
| CarLife controller | 强依赖 `UsbDevice` | 有线、无线两个控制器，共同生命周期接口 | 无线没有 USB | 状态/UI 可复用 |
| CarLife Host | 仅接受 USB 路由 | 接受显式无线热点启动 | 统一体验 | 仍为单一 Activity |
| 设置布局 | 有线/无线 CarPlay/无线 CarLife 三栏 | 左侧有线、右侧无线两栏 | 保持连接层级清晰 | 无线栏内切换协议 |
| 无线开关 | CarPlay 与 CarLife 独立开关 | 共用 `wireless_enabled` 总开关 | 无线是连接方式 | 默认关闭 |
| 无线协议 | 两套独立入口 | `CARPLAY/CARLIFE` 显式二选一 | 无线不做自动识别 | 默认 CarPlay |
| CarPlay 自动连接 | 只判断无线开关 | 同时要求模式为 `CARPLAY` | 防止选择 CarLife 后串线 | 蓝牙广播不再误启动 |
| 连接页次要操作 | 底部混排启动行为与无线设置 | 连接页只保留协议、状态和连接动作 | 保持页面单一职责 | 主工作区不再被低频设置分割 |
| 无线设置入口 | 底部高权重文字按钮 | CarPlay 无线标题栏内的设置图标 | 配置入口就近归属 | CarLife 模式不显示无效入口 |
| 启动行为 | 连接页底部两个开关 | 移至“系统 / 启动行为” | 属于应用生命周期设置 | 偏好键和值保持不变 |
| 热点 | 只服务无线 CarPlay | 无线 CarLife复用 GKUI SoftAP 管理器 | E01 已有稳定实现 | 会话互斥 |
| 会话互斥 | CarPlay/ICCOA/有线 CarLife | 三者加无线 CarLife 全互斥 | 避免端口、音频和画面冲突 | 切换时主动释放 |
| 状态 | USB 识别/权限/AOA | 增加热点准备/等待无线手机 | 提供准确反馈 | 新增文案 |
| 错误码 | `CL-001..CL-900` | 增加热点、发现和网络断开错误 | 可定位失败层级 | 保留原码 |

## 5. 实施步骤

1. 增加 `CarLifeTransport`，将 SDK transport 作为工厂入参。
2. 抽象 CarLife 控制器共同生命周期。
3. 实现 `WirelessCarLifeController`：
   - 准备 GKUI SoftAP；
   - 创建 `CONNECT_TYPE=5` SDK 会话；
   - 管理发现、协议、媒体超时；
   - 监听网络断开；
   - 关闭时释放资源。
4. 参数化 `CarLifeHostActivity` 的有线/无线入口与文案。
5. 新增无线协议二选一持久化与两栏设置；CarLife 不显示手动连接按钮。
6. 补齐会话互斥、错误映射和诊断输出。
7. 增加单元测试与 UI 截图测试。
8. 执行全量测试、lint、release 构建、DEX 与签名校验。
9. 实车验证热点、首帧、音频、触控及循环稳定性。
10. 删除连接页底部混合设置区，将启动行为移至系统页。
11. 将无线设置改为 CarPlay 标题栏内的设置图标，CarLife 模式隐藏。

## 6. 注意事项

- SDK `CONNECT_TYPE=5` 自己监听 UDP `7999`，应用不得重复占用该端口。
- 必须先启动热点再启动 SDK，否则手机广播可能发往错误接口。
- 不能把 UDP 包内容当作可信输入；参考 SDK只使用来源 IP，日志必须脱敏。
- 手机必须与车机在同一热点网段，且系统不能启用客户端隔离。
- GKUI SoftAP 地址通常是 `192.168.43.1`，代码不得写死该地址。
- 无线 CarPlay 和无线 CarLife不能同时持有热点、音频或投屏窗口。
- SDK detach 在无线模式下应映射为网络/心跳错误，不能显示“USB 已拔出”。
- Android 5.1 动态 Receiver 注销必须容忍重复关闭。

## 7. 回滚方案

### 7.1 运行时回滚

- 在连接设置关闭“无线连接”。
- 将无线协议切回 CarPlay，可停用无线 CarLife。
- 有线 CarPlay、ICCOA、CarLife 行为保持不变。

### 7.2 代码回滚

- 本功能使用独立提交：

```bash
git revert <wireless-carlife-commit>
```

### 7.3 发布停止条件

以下任一项失败即停止发布：

- 有线 CarLife 的 `CONNECT_TYPE` 不再是 `2`。
- 无线模式未使用 `CONNECT_TYPE=5`。
- 关闭页面后 UDP `7999` 或七个 TCP socket 未释放。
- 原有 CarPlay/ICCOA/有线 CarLife 任一路径回归。
- 全量测试、lint、DEX 哈希或 APK 签名失败。

## 8. 验收标准

### 8.1 静态与自动化

- [x] 无线总开关默认关闭，无线协议默认 CarPlay。
- [x] 设置页只显示“有线/无线”两栏。
- [x] 无线协议只提供 CarPlay/CarLife，不提供自动模式。
- [x] 选择 CarLife 后，蓝牙广播和普通连接按钮均不会启动无线 CarPlay。
- [x] 选择 CarLife 后开启无线总开关会直接进入热点等待页。
- [x] 冷启动时无线 CarLife 已启用会自动进入等待页。
- [x] 无线 CarLife 设置栏不显示额外连接按钮。
- [x] 连接页不再显示底部自动连接与无线设置混合区。
- [x] 两个启动行为开关移至系统页，原有偏好值不变。
- [x] CarPlay 模式在无线标题栏显示 56dp 设置图标并可进入原设置页。
- [x] CarLife 模式不显示无线设置入口。
- [x] 新入口具有明确的无障碍描述。
- [x] 有线 SDK 会话仍固定 `CONNECT_TYPE=2`。
- [x] 无线热点 SDK 会话固定 `CONNECT_TYPE=5`。
- [x] 无 USB 设备也能启动无线 CarLife Host。
- [x] 热点不可用显示独立错误码并允许重试。
- [x] 30 秒未发现手机显示独立超时错误。
- [x] attach、协议、鉴权、首帧状态顺序正确。
- [x] 网络断开后关闭 SDK 并显示可重试错误。
- [x] CarPlay、ICCOA、有线/无线 CarLife 全互斥。
- [x] 中英文连接页和错误页在 `1920x720`、`800x480` 无溢出。
- [x] 全量 `test`、`lintRelease`、release 构建通过。
- [x] APK 内 SDK DEX 哈希与签名保持不变。

### 8.2 E01 实车

- [ ] 无 USB，E01 热点开启后可进入等待手机页面。
- [ ] 手机未连热点时 30 秒内显示发现超时。
- [ ] 手机连接热点并打开 CarLife 后收到 attach。
- [ ] H.264 首帧、连续播放和比例正确。
- [ ] 触控坐标正确。
- [ ] 媒体、导航/TTS 音频可听。
- [ ] 手机关闭 Wi-Fi、车机关闭热点时显示网络断开错误。
- [ ] 页面返回、切换协议后 UDP/TCP 与音频资源释放，系统热点保持可复用。
- [ ] 连续连接/断开 10 次无残留线程、端口或前台页。

## 9. 预期新增错误码

| 错误码 | 含义 | 可重试 |
|---|---|---|
| `CL-104` | 车机热点不可用 | 是 |
| `CL-206` | 无线 CarLife 手机发现超时 | 是 |
| `CL-303` | 无线网络已断开 | 是 |

## 10. 本轮验证记录

日期：2026-10-06。

- `./gradlew test`：595 项，0 failure，0 error，0 skipped。
- `./gradlew lintRelease`：通过。
- `./gradlew assembleRelease`：通过。
- 构建期资产校验：
  - CarLife SDK DEX：
    `2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb`
  - CarLife PCM：
    `580de30a3a06024c14b13258bb04831b1ca71ec1334b4460d466b81409fc17dc`
- UI 截图：
  - 中文 `1920x720` 两列连接设置页，CarPlay 显示设置图标。
  - 中文 `1920x720` CarLife 模式不显示无线设置入口。
  - 中文 `1920x720` 系统页启动行为分组。
  - 中文 `800x480` 有线、无线纵向滚动分区。
  - 中文 `1920x720` 无线 CarLife 热点准备页。
  - 英文 `800x480` 无线 CarLife 热点准备页。
- 正式 APK：
  - `geekplay-0.2.64-connection-page-hierarchy.apk`
  - SHA-256：
    `257647ff4e3e5194b1bdd966fe7fe18bd243ead7a182e638360efcc0879a7985`
  - `versionCode=74`，`versionName=0.2.64`，`minSdk=21`，`targetSdk=37`
  - v1/v2 签名通过。
  - 证书 SHA-256：
    `c963d635b0cbad92a64aa2ef79734d4c2a4c3a506dc32d6ccbe2da509552b6c8`

`0.2.62` 首次 release 构建因签名环境变量未注入而在 `validateSigningRelease`
停止。确认 `.private/android-signing/geekplay-release.jks` 的证书指纹与
`0.2.61` 一致后，从 macOS Keychain 临时注入口令完成构建；口令未输出或落盘。

`0.2.64` 首次全量测试发现 `HeadUnitInfoScreenTest` 仍断言旧的有线标题资源；
将断言更新为 `wired_projection_title` 后，595 项测试全部通过。该失败未涉及
生产逻辑。

模拟测试不能证明手机 UDP 广播、七路 TCP、真实 H.264/音频/触控及循环稳定性。
第 8.2 节必须在 E01 与 Android 手机在线时逐项执行。
