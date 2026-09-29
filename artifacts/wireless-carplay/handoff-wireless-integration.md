# Handoff: E01 wireless CarPlay integration — 2026-09-29 (round 3)

## 2026-09-29 round 3 完成状态

**代码对齐 origin/main 骨架完成，编译单测全绿**（tag `pre-origin-align-2026-09-29` → `352cce2`）：

| Phase | 状态 | Commit |
|---|---|---|
| 1. 拆 wirelessprobe / 精简 settings.gradle | ✅ 完成 | `34fdd79` |
| 2. MFi 保持 E01 现状 (no-op) | ✅ 完成 | — |
| 3. 拉 hotspot scaffolding + CarPlayRuntimeConfig | ✅ 完成 | `34fdd79` |
| 4. 拉 Iap2WirelessControlClient + iap2/transport 依赖 | ✅ 完成 | `352cce2` |
| 5. CarPlayController.startWireless 接线（**协议编排**） | ✅ 完成 | `352cce2` |
| 6. AirPlayPersistence keys + HostActivity Wireless UI 段 + createRuntimeConfig 分派 | ✅ 完成 | `d7a9cb7` |
| 6b. iPhone BT 地址 Auto-detect（ECARX Binder） | ✅ 完成 | `a6d880a` |
| 6c. 热点 SSID/PSK Auto-detect + Auto-enable（反射 WifiManager @hide） | ✅ 完成 | `68dd11f`+`6aeee70` |
| 6d. Wi-Fi P2P persistent group backend + mode toggle | ✅ 完成 | `710cb5e` |
| **7. AirPlay 媒体流接入 startWireless** | ✅ 完成 | (this round) |
| **8. CarPlayBonjour 广播 `_carplay._tcp` / `_airplay._tcp`** | ✅ 完成 | (this round) |
| 9. Wireless 分支重连/分类错误/close 泄漏修复 | ✅ 完成 (stage-tagged fail + terminal 分派；HostActivity backoff 复用) | — |
| 10. 验收 `:shared:testDebugUnitTest :common:testDebugUnitTest :mobile:assembleDebug` | ✅ 全绿 | — |
| 11. **实车联调** | ❌ **完全未做** | — |
| 12. 1920x720 三栏 UI + 有线/无线/HUD/方控 Siri 独立开关 | ✅ 开发机完成 | (this round) |

## 2026-09-29 UI 与连接策略

- 设置页统一使用三栏：分类、设置内容、上下文详情；各内容栏在窄屏独立滚动。
- `DiPlayActivity` 三栏页是唯一设置实现；`CarPlayHostActivity` 的不可达 legacy 菜单和
  `DiPlayActivity` 的旧单列设置页已删除。低频原设置迁入“高级”分类。
- 有线与无线 CarPlay 使用独立持久化开关。两者同时开启时，有 USB iPhone
  则选择有线，否则选择无线；不会抢占已经活跃的会话。
- 无线详情页提供“车机固定热点”和“Wi-Fi Direct”选择。Wi-Fi Direct 使用分组建立后
  返回的真实 SSID 生成 iAP2 Identification，不再错误依赖固定热点 SSID。
- HUD 归入“显示与仪表”，默认开启；关闭时不创建 `EcarxHudBridge`。
- 方控 Siri 默认开启；关闭后不拦截 GE13 语音键广播，由原车语音助手继续处理。
- 连接中和失败状态使用三栏状态面；第一帧视频出现后状态面完全隐藏，CarPlay 保持
  1920x720 全屏。返回使用标准 `KEYCODE_BACK`，三指下滑继续作为设置入口。
- 详细设计、变更矩阵、验收与回滚见 `docs/E01-UI-REDESIGN.md`。

## 车机运行时状态（2026-09-29 用户已操作）

- `/system/bin/gocsdk` **已被替换为 v2 补丁**（sha256 `e2b71f11…6428c54c`，size 2,841,668）；`init.svc.gocsdk=running`；`/dev/socket/goc_spp` 由 init 拉起后默认可用。
- **不再需要**手动 stop init.svc.gocsdk + 跑 `/data/local/tmp/gocsdk-spp-uuid128-v2`。
- Reboot **不会**恢复原版；`gocsdk-original`（sha256 `10e594df…f952`）只留在开发机备份，回滚需要手动 `dd` 写回。

## 策略更新（用户 2026-09-29 决策）

**结构对齐 origin/main + E01 适配层**：
1. 一次性把 origin/main 的无线 + 有线 CarPlay 代码结构拉过来，仅保留 E01 需要的模块。
2. **不带过来**：BYD HUD 全套（`hud/Byd*`, `assets/byd-hud-icons/*`）、CH341 I2C（`transport/Ch341*`, `transport/{I2c,LinuxI2c}Transport.kt`, `jni/*i2c*`, `jni/*hotspot*`）、`BluetoothRfcommDuplexStream`、`automotive/` 子模块、`network/{LocalOnlyHotspotManager,LegacyHotspotRadio,LocalOnlyHotspotInterfacePolicy,WifiP2pGroupManager,LocalOnlyHotspotRadioInfo,P2p*,TcpLiveness}.kt`、`mfi/MfiAuthenticationClient.kt`（I2C 硬件）/`MfiRuntime.kt`。
3. **带过来**：`orchestration/{ManualHotspotConfig,ManualHotspotValidation,WirelessConnectionProof,WirelessHandoff,MfiTargetConfig}`、`network/{ManualHotspotManager,WirelessHotspotManager,HotspotInterfaceBssid,CarHotspotStatus,CarPlayBonjour}`、`mfi/{MfiSelfCheck,LocalMfiAuthenticationClient,Iap2MfiAuthenticationClient,MfiAuthenticator,RemoteMfiAuthenticationClient}`、`transport/{Iap2WirelessControlClient,Iap2WirelessCarPlayEndpoint,Iap2WirelessIdentification}`、`orchestration/CarPlayController` 的 wireless 分支代码、`common/CarPlayHostActivity` 的 wireless UI。
4. **保留当前 E01 独有**：`GocSppTransport`（当作 wireless backend）、`EcarxHudBridge`、`UsbDeviceId`、`MfiSession`。实验性的 `AirPlayIapRelayController` 已在 `6be1159` 删除。
5. **E01 适配点**：`CarPlayController.startWireless` 里的 SPP backend 工厂改为直接用 `GocSppTransport.connect(bluetoothAddress)`，不走 `BluetoothRfcommDuplexStream`。
6. **删除 wirelessprobe 模块**（AA00 探针已完成使命）。
7. **验收只到开发机**：`./gradlew :shared:testDebugUnitTest :common:testDebugUnitTest :mobile:assembleDebug lint` 全绿。实车联调等下次上车。

## Identity 打包

- 已存机制：`mobile/build.gradle.kts` 通过环境变量 `DIPLAY_AUTH_ASSETS_DIR` 引入 assets。
- 本地开发：`export DIPLAY_AUTH_ASSETS_DIR=$PWD/.private/auth-assets`；`common/DiPlayBootstrap.kt` 首次运行把 `assets/offline-mfi/*` 拷到 `filesDir/offline-mfi/`。
- `.private/` 仍 gitignore，无需改动。

## 关键决策要点

- 不再修改 `wirelessprobe`；主 App `common/CarPlayHostActivity` 是唯一无线入口。
- 有线路径**零改动业务**，仅在 controller 层引入 wireless 分支代码不影响 wired 分支。
- Manifest 权限：全量对齐 origin/main（`ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `NEARBY_WIFI_DEVICES`, `BLUETOOTH_CONNECT`, `BLUETOOTH` maxSdk30, `BLUETOOTH_ADMIN` maxSdk30 等）；Android 5.1 上高版本权限自动 no-op。

## 历史事实（已完成，仅参考）

- v2 gocsdk sha256 `e2b71f11…6428c54c` 生成 + 隔离验证 + 实车 SPP_CONNECT_IND result=0。
- wirelessprobe AA00 探针跑通（09:34:47）；GocSppTransport EAGAIN 归为 null 已加入 v2。
- 前次盘点显示 origin/main 是 BYD 0.2.6，与 E01 生态不兼容，故按"结构对齐 + E01 适配"处理，而非 rebase。

## 回滚

- gocsdk：写回 `gocsdk-original` 到 `/system/bin/gocsdk`（需要 `dd` + `stop init.svc.gocsdk`）。
- 代码：本轮所有 commit 都在 `feat/e01-wireless-prep` 上，前置 tag 已打；`git reset --hard <tag>` 可完全回退。

## 不做

- Do not delete or overwrite the on-device v2 gocsdk. Do not touch `/system` from code.
- Do not send Wi-Fi credentials, MFi bytes or pairing records over any external network.
- Do not commit anything under `.private/`.
- Do not import BYD-only modules; do not add automotive/i2c/JNI hotspot code.

## Repository state

- Branch: `feat/e01-wireless-prep`; Phase 12 follows `6be1159`
  (`pre-origin-align-2026-09-29` remains the pre-alignment tag).
- Reference upstream: `origin/main` = `e6135d3`.

---

## Archive (round 1 & round 2 — 保留仅供追溯)

以下章节记录了 2026-09-28 到 2026-09-29 期间的分阶段决策。当前有效策略以文件顶部 round 3 为准。若发生冲突，round 3 覆盖 archive 内容。

### Decisions locked by the user (round 1)

1. `ap0` parameters will be entered manually via the App. Use origin/main's
   `ManualHotspotConfig` machinery.
2. Keep USB and add Wireless in parallel. Do not touch the USB path in this branch.
3. AA00 boundary is lifted for the wireless entry. Full `AA00 → AA01 → AA02 → AA03 → AA05` +
   `RequestAccessoryWiFiConfiguration` + CarPlay start-session are allowed. MFi private key
   material never leaves the device.
4. Local software MFi identity lives at `.private/auth-assets/offline-mfi/` (`identity.pk8`,
   `certificate.p7b`). Package the pair into the APK so `LocalMfiAuthenticationClient.load` can
   consume it after first-run extraction. No key material may enter git or logs.
5. Integration is a cherry-pick onto the current branch, not a rebase-to-main.

## Device state to preserve

- `/data/local/tmp/gocsdk-spp-uuid128-v2` still running (PID tree `11810/11811/11951`).
- `init.svc.gocsdk` remains `stopped`; head-unit reboot restores stock.
- Enhanced diagnostic APK installed: SHA `58669437f5747cbcf0f3e250b96c21bee91a79839fe8764f44f1e486e9d92e09`.
- iPhone bluetooth is currently paired; keep it paired between attempts.

## First deliverables of the next context

1. Read-only inventory of the wireless-related files in `origin/main` that are missing on this
   branch. Priority list (verify each path on origin/main before cherry-picking):
   - `orchestration/ManualHotspotConfig.kt`, `WirelessHandoff.kt`, `MfiTargetConfig.kt`.
   - `network/WirelessHotspotManager.kt`, `HotspotInterfaceBssid.kt`, updated `CarPlayBonjour.kt`.
   - `mfi/MfiSelfCheck.kt`, `RemoteMfiAuthenticationClient.kt`.
   - `orchestration/CarPlayController.kt` diffs for wireless dispatch.
   - `common/CarPlayHostActivity.kt` diffs for wireless entry.
   - Their tests under `shared/src/test/java/com/shilapi/xcertplay/**`.
2. Change matrix (`前/后/原因/影响`) covering the files above, with an explicit column for
   "keeps GocSppTransport" and "requires new manifests/permissions" and "credential surface".
3. Cherry-pick plan: split into small, reviewable commits. Prefer `git checkout origin/main --`
   for individual files rather than `git cherry-pick <sha>` when a single commit mixes unrelated
   changes.
4. Package `.private/auth-assets/offline-mfi/*` as an APK asset (name-locked, read-only) plus a
   first-run copy to app-private storage. Verify with `LocalMfiAuthenticationClient.load` unit
   test.
5. Wireless entry wiring: give `wirelessprobe` a "Full Wireless CarPlay" button that reuses
   `GocSppTransport` → `Iap2Session.openWireless` → `Iap2WirelessControlClient` +
   `LocalMfiAuthenticationClient`; leave the existing "Probe to AA00" button intact.
6. Do not touch the USB `CarPlayHostActivity` flow in this pass. Follow-up may hook the same
   client behind the main App entry.

## Acceptance criteria for the wireless attempt

- iPhone reaches CarPlay start-session (`0x5701`) or the run stops with a clear typed failure.
- No MFi private key, certificate bytes, Wi-Fi PSK, pairing record or raw iAP2 payload lands on
  disk outside `.private/`; APK-embedded identity remains within app-private storage.
- HFP/A2DP survives before/during/after the run.
- v2 gocsdk workers do not restart.

## Rollback

- Uninstall the new wirelessprobe APK to restore the previously installed one.
- Kill temporary gocsdk processes; reboot restores stock `/system/bin/gocsdk`.
- Local git operations stay on this branch; every cherry-pick commit references the origin/main
  SHA in its trailer so we can revert precisely.

## Open questions before code changes

- Confirm origin/main's chosen entry class for wireless start (likely `CarPlayController` +
  `Iap2WirelessControlClient`). Cherry-pick the minimum set that satisfies its compile deps.
- Confirm packaging strategy for `.private/auth-assets/offline-mfi/`: option A) copy the two
  files into `wirelessprobe/src/main/assets/offline-mfi/` (still private per Android app-data
  sandbox); option B) via Gradle `sourceSets` linking to `.private/`. Prefer B so `.private/`
  stays out of git.

## Do not do

- Do not delete or overwrite the existing v2 gocsdk. Do not touch `/system`.
- Do not send Wi-Fi credentials, MFi bytes or pairing records over any external network.
- Do not commit anything under `.private/`.

---

## 2026-09-29 盘点更新 (round 2)

### origin/main 无线路径的真实形态
- `origin/main` (e6135d3) 是 **BYD 0.2.6 版本**，主体走 `BluetoothRfcommDuplexStream`（标准 `BluetoothSocket.createRfcommSocketToServiceRecord`）+ CH341 I2C MFi 硬件。
- `origin/main` **已经删除** `GocSppTransport.kt`、`GocSppTransportTest.kt`、`MfiSession.kt`、`MfiAuthenticator.kt`（换成 `MfiAuthenticationClient` I2C 类）、`AirPlayIapRelayController.kt`、`UsbDeviceId.kt`。
- `origin/main` **新增**：BYD HUD 全套 (`BydHudProtocol/BydClusterBridge/BydStandaloneSession/BydNavigationOutputs/...`)、`shared/src/main/assets/byd-hud-icons/*`、CH341 传输 (`Ch341*`)、`local_hotspot_radio` JNI、`ManualHotspotManager/LocalOnlyHotspotManager/WifiP2pGroupManager/LegacyHotspotRadio`、`automotive/` 子模块。
- `wirelessprobe` 模块**只在当前分支存在**，origin/main 上不存在，因此**不需要 cherry-pick**，由本分支继续自建。
- 用户已授权：**方案 B（只拿无线必需模块）** + **方案 D（Gradle sourceSets link .private）**。

### 结论
- 只 cherry-pick 无线必需的少量文件（含单测），跳过 BYD HUD/CH341/automotive/BluetoothRfcommDuplex/JNI 全套。
- 保留当前分支 `GocSppTransport` + `MfiAuthenticator/LocalMfiAuthenticationClient/Iap2MfiAuthenticationClient` 三件套，作为 SPP 通路与 MFi 抽象。
- 保留 `AirPlayIapRelayController.kt`、`UsbDeviceId.kt`、`MfiSession.kt` 等 origin/main 已删但当前分支仍在用的文件。

### 变更矩阵 (方案 B 详版)

| 文件 | 前 (当前分支) | 后 (从 origin/main 取) | 原因 | 影响 | 保 GocSpp? | 新权限/清单? |
|---|---|---|---|---|---|---|
| `shared/src/main/java/com/shilapi/xcertplay/orchestration/ManualHotspotConfig.kt` | 不存在 | 新增（含 `ManualHotspotBand`/`ManualHotspotSecurity`/`ManualHotspotCredentials` 枚举与校验） | 提供"手动填 SSID/passphrase/band/channel"数据类，被 ManualHotspotManager 与 Iap2WirelessControlClient 需要 | 编译新增依赖 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/orchestration/ManualHotspotValidation.kt` | 不存在 | 新增 | 校验 SSID/passphrase 长度、字符集 | 编译新增依赖 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/network/WirelessHotspotManager.kt` | 不存在 | 新增（interface + WirelessHotspotInfo/Backend） | Manager 抽象 | 编译新增 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/network/HotspotInterfaceBssid.kt` | 不存在 | 新增 | Wi-Fi 网卡 BSSID/interface 探测（读 `getifaddrs`） | 编译新增 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/network/CarHotspotStatus.kt` | 不存在 | 新增 | 简单 data class：hotspot 已启动 / IP / SSID / freq | 编译新增 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/network/ManualHotspotManager.kt` | 不存在 | 新增 456 行 | 手动模式实现 `WirelessHotspotManager`；读现有 SoftAp 配置，不启停 | 编译新增；依赖 `ACCESS_WIFI_STATE/NEARBY_WIFI_DEVICES` 权限 | 是 | **是**（加 3 项权限） |
| `shared/src/main/java/com/shilapi/xcertplay/mfi/MfiSelfCheck.kt` | 不存在 | 新增 55 行 | 启动自检：加载 identity → 签名一次 → 抛出 typed 异常 | 编译新增 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/mfi/Iap2MfiAuthenticationClient.kt` | 简版（10 行差异） | 补 BAA 分支（`accessoryCertificateBody`） | 允许 remote/BAA 认证 (未来备份) | 兼容本地 MFi，不破坏现调用 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/transport/Iap2WirelessControlClient.kt` | 简版 (48 行差异) | 补充 wifi credential 编排 + start-session + 0x4E0D/0x4E0E 转 | 完整 handshake→wifi→carplay start | 需 GocSpp + LocalMfi 都在 | 是 | 否 |
| `shared/src/main/java/com/shilapi/xcertplay/network/CarPlayBonjour.kt` | 旧版 (185 行差异) | 更新 | Bonjour 广播/发现更贴合真实无线（TXT keys）| 影响服务发现，未来 wired 也吃 | 是 | 否 |
| `shared/src/test/**/{ManualHotspotConfig,ManualHotspotValidation,MfiSelfCheck,WirelessHotspotManager,HotspotInterfaceBssid}Test.kt` | 不存在 | 新增 | 单测覆盖 | JVM 单测新增 | 是 | 否 |

### 不拿的东西（防止误伤）
- 一律跳过：`hud/Byd*`、`assets/byd-hud-icons/*`、`transport/Ch341*`、`transport/I2cTransport.kt`、`transport/LinuxI2cTransport.kt`、`transport/BluetoothRfcommDuplexStream.kt`、`network/{LocalOnlyHotspotManager,LegacyHotspotRadio,LocalOnlyHotspotInterfacePolicy,WifiP2pGroupManager,LocalOnlyHotspotRadioInfo,P2p*,TcpLiveness}.kt`、`jni/*`、`automotive/`、`AndroidManifest.xml` 全部替换（改为最小合并）、`mfi/MfiAuthenticationClient.kt`（I2C 硬件版本，会顶掉本地软件版）、`mfi/RemoteMfiAuthenticationClient.kt`（暂不需要远程 MFi）。
- 不拉 `orchestration/CarPlayController.kt`、`orchestration/MfiRuntime.kt` 变更（BYD 生态改造，与 E01 gocsdk 路径不兼容）。
- `settings.gradle.kts` 不 cherry-pick（origin/main 加了 automotive；本分支不加）。
- 单测里，`GocSppTransportTest.kt` 保留不删；origin/main 删除的其它测试（如 `Iap2WirelessSessionTest.kt`）暂不动。

### 操作单（人工可核对）
1. **前置检查**（只读）：`git status` 干净；`git branch --show-current` = `feat/e01-wireless-prep`；`git rev-parse HEAD` = `b8b6f8d`；`.private/auth-assets/offline-mfi/{identity.pk8,certificate.p7b}` 存在。
2. **Commit 1 – 拉 origin/main 的 hotspot config 数据类**：
   `git checkout origin/main -- shared/src/main/java/com/shilapi/xcertplay/orchestration/ManualHotspotConfig.kt shared/src/main/java/com/shilapi/xcertplay/orchestration/ManualHotspotValidation.kt shared/src/test/java/com/shilapi/xcertplay/orchestration/ManualHotspotConfigTest.kt shared/src/test/java/com/shilapi/xcertplay/orchestration/ManualHotspotValidationTest.kt`
3. **Commit 2 – 拉 WirelessHotspotManager 接口与 HotspotInterfaceBssid / CarHotspotStatus**：
   `git checkout origin/main -- shared/src/main/java/com/shilapi/xcertplay/network/WirelessHotspotManager.kt shared/src/main/java/com/shilapi/xcertplay/network/HotspotInterfaceBssid.kt shared/src/main/java/com/shilapi/xcertplay/network/CarHotspotStatus.kt shared/src/test/java/com/shilapi/xcertplay/network/HotspotInterfaceBssidTest.kt`
4. **Commit 3 – 拉 ManualHotspotManager 实现**：
   `git checkout origin/main -- shared/src/main/java/com/shilapi/xcertplay/network/ManualHotspotManager.kt`（无对应测试）。同一 commit 修改 `shared/src/main/AndroidManifest.xml`，最小加权限：`ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`、`NEARBY_WIFI_DEVICES`（neverForLocation）、`BLUETOOTH_CONNECT`、`BLUETOOTH`（maxSdk 30）、`BLUETOOTH_ADMIN`（maxSdk 30）。
5. **Commit 4 – 拉 MfiSelfCheck**：
   `git checkout origin/main -- shared/src/main/java/com/shilapi/xcertplay/mfi/MfiSelfCheck.kt shared/src/test/java/com/shilapi/xcertplay/mfi/MfiSelfCheckTest.kt`
6. **Commit 5 – 更新 Iap2MfiAuthenticationClient 支持 BAA 分支**：
   `git checkout origin/main -- shared/src/main/java/com/shilapi/xcertplay/mfi/Iap2MfiAuthenticationClient.kt`
   ⚠️ 需要同时补丁本分支的 `MfiAuthenticator.kt`，加 `certificateType` 属性和 `baaCertificates()` 默认方法（保留本地软件路径继续工作）。
7. **Commit 6 – 更新 Iap2WirelessControlClient**：
   `git checkout origin/main -- shared/src/main/java/com/shilapi/xcertplay/transport/Iap2WirelessControlClient.kt`
   ⚠️ 可能引入对新符号 (`Iap2WiredControlClient.subscriptions()` / `Iap2WirelessSecurity` / `Iap2WirelessCarPlayEndpoint`) 的依赖，需要按编译错误逐个引入或 stub。
8. **Commit 7 – 更新 CarPlayBonjour**：
   `git checkout origin/main -- shared/src/main/java/com/shilapi/xcertplay/network/CarPlayBonjour.kt shared/src/test/java/com/shilapi/xcertplay/network/CarPlayBonjourTest.kt`
9. **Commit 8 – 打包 offline-mfi 到 wirelessprobe**：
   修改 `wirelessprobe/build.gradle.kts`：`android { sourceSets.getByName("main") { assets.srcDirs("../.private/auth-assets/offline-mfi") } }`（放到子目录避免 assets/{identity.pk8,certificate.p7b} 与其他 assets 冲突，且检查存在性再引入）。首次运行时 wirelessprobe 把 `assets/offline-mfi/*` 拷到 `filesDir/offline-mfi/`，`LocalMfiAuthenticationClient.load` 直接用。
10. **Commit 9 – wirelessprobe 新增"完整无线 CarPlay"按钮**：连 GocSppTransport → Iap2Session → Iap2WirelessControlClient(LocalMfi + ManualHotspotConfig)；老"AA00 探针"按钮保留。
11. **验收（编译层）**：`./gradlew :shared:testDebugUnitTest :wirelessprobe:assembleDebug lint` 全绿。
12. **验收（车机层）**：iPhone 蓝牙在线 → v2 gocsdk 在跑 → 点新按钮 → 采 native-events + probe report，看是否到 CarPlay start-session (0x5701)。失败即停，产出 typed failure 与最新报告，人工判断再继续。

### 回滚
- 每个 commit 独立 `git revert`，先 revert 8/9（wirelessprobe 变更）再回滚 shared/。
- APK 回滚：卸载 wirelessprobe，装回上一版 (SHA `58669437…9e09`)。
- gocsdk：reboot 恢复原版。
- `.private/` 一直不入 git，无需回滚。

### 待你确认（继续前必答）
- Q1：MfiAuthenticator 接口是否可以扩展 `certificateType` / `baaCertificates()` 默认方法（不动 LocalMfiAuthenticationClient 行为，只加接口默认实现）？
- Q2：Manifest 加权限清单是否 OK（`ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `NEARBY_WIFI_DEVICES`, `BLUETOOTH_CONNECT`, `BLUETOOTH`, `BLUETOOTH_ADMIN`）？如车机 Android 5.1，`NEARBY_WIFI_DEVICES` 会自动 no-op，但仍加入以便未来兼容。
- Q3：wirelessprobe 的 offline-mfi assets 打包 subdir 名固定 `offline-mfi/`，首次运行拷贝到 `filesDir/offline-mfi/`，你可以接受吗？（LocalMfiAuthenticationClient.load 的 DIRECTORY 常量也是 `offline-mfi`）
- Q4：CarPlayBonjour 更新有 185 行差异，可能影响未来的 wired 路径，是否允许现在就同步？还是先跳过，等真的需要 Bonjour 广播时再拉？
