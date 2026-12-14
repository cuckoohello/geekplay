# Android 支持范围与验收

**AND-01　车机端从 Android 5.0（API 21）起支持安装 GeekPlay。** Android 5.1 对应 API 22。0.9.15 使用 `minSdk = 21`、`compileSdk = 37`、`targetSdk = 37`，发布 APK 的 SDK 安装范围从 API 21 起，上限开放。最低版本约束安装和升级，编译 SDK 决定构建可引用的 API，目标 SDK 决定系统对应用启用哪些兼容行为。新系统上的运行结论仍取决于对应的测试和设备证据。[应用构建配置](../app/build.gradle.kts) · [0.9.15 发布清单](https://github.com/cuckoohello/geekplay/releases/download/v0.9.15/geekplay-0.9.15.json)

## 安装、连接和车型的边界

| 要判断的能力 | 适用条件与预期结果 |
| --- | --- |
| 安装与升级 | 支持范围从 API 21 起。对于已安装的客户端，如果新版清单的 `minSdk` 高于本机 API，更新页应显示系统不兼容并停止下载。兼容版本仍须通过包名、版本号、哈希和签名校验。[更新判定测试](../app/src/test/java/com/geekplay/update/AppUpdateControllerTest.kt) |
| 核心界面 | 在支持的车机系统上，首次启动应能进入首页、打开设置、保存选择并在重启后读回。即使现场没有手机，也要能使用这些入口。请按系统能力展示连接方式和下一步操作。[首页行为](sessions.md) · [UI 设计与验收](ui-design.md) |
| 某一种投屏方式 | 有线方式还依赖车机 USB 主机能力、数据线、设备授权和兼容手机。无线方式依赖蓝牙、Wi-Fi 或热点能力及相应授权。手机系统和 CarLife 应用版本需随对端设备另行记录。[连接方式目录](sessions.md#连接入口) · [手机兼容矩阵](../docs/carlife-compatibility.md) |
| 某个车型的原车能力 | 匹配条件可以要求更高的系统版本或指定固件。检查该车的适配规格，按已验证的能力决定可用功能。[逐车型规格](vehicles/README.md) |

## 版本与功能边界

以下是车机系统版本对应的功能与权限基线。每行列出该版本的重点验收动作，共同的首页、设置及资源回收要求在后续版本继续适用。[平台实现约束](../AGENTS.md#工程边界)

| 编号 | 车机 Android 版本 | 行为与验收动作 |
| --- | --- | --- |
| AND-02 | 5.0 / API 21、5.1 / API 22 | 打开 CarPlay 无线设置，「仅本地热点」从 API 26 起可选。标准 Wi-Fi 直连通过系统建组并使用系统实际分配的凭据和频段。插入 iPhone 时按 USB 设备授权流程继续，授权范围限于本次有线连接。暂时失去画面 Surface 后重新绑定，实车核对会话、声音和触摸恢复。[热点策略](../app/src/main/java/com/geekplay/HostNetworkPolicy.kt) · [USB 与无线权限测试](../app/src/test/java/com/geekplay/HostWirelessPermissionsTest.kt) · [CarPlay 实车验收](carplay.md#实车验收) |
| AND-03 | 6.0 / API 23、7.0–7.1 / API 24–25 | Wi-Fi 直连按需请求定位权限。拒绝后提示授权，获准后可重新发起连接。应用内更新交给车机的系统安装器，由用户确认安装。[无线权限计算](../app/src/main/java/com/geekplay/HostWirelessPermissions.kt) · [系统安装器兼容测试](../app/src/test/java/com/geekplay/update/AppUpdateManagerTest.kt) |
| AND-04 | 8.0 / API 26、8.1 / API 27 | 条件满足时，CarPlay 可选择「仅本地热点」，CarLife 热点方式使用车机热点。应用内升级若缺少当前来源的安装权限，仅在用户点击安装时引导授权。有线数据完整性按 CP-02 验收。[热点策略](../app/src/test/java/com/geekplay/HostNetworkPolicyTest.kt) · [CarPlay 有线规格](carplay.md) · [安装确认流程](operations.md) |
| AND-05 | 9 / API 28 | 标准 Wi-Fi 直连仍采用系统分配的组凭据和频段。跨版本升级后应能继续通过 USB 传送完整数据，覆盖短写、超时边界与重传。[P2P 实现](../platform-android/src/main/java/com/geekplay/platform/android/network/WifiP2pGroupManager.kt) · [有线验收 CP-02](carplay.md) |
| AND-06 | 10 / API 29、11 / API 30 | 从 API 29 起，标准 P2P 可指定组凭据并请求 5 GHz。验收时读取实际组和接口，再判定能否复用。API 30 起以当前窗口度量计算投屏区域，打开和关闭设置后，投屏画面保持已协商的尺寸。[P2P 与复用规则](carplay.md) · [窗口度量测试](../app/src/test/java/com/geekplay/HostSystemBarsWindowTest.kt) |
| AND-07 | 12 / API 31、12L / API 32 | 主动无线选机需蓝牙扫描与连接权限。只发现手机时，授权范围限于蓝牙。接下来若使用 Wi-Fi 直连，还须获得该版本需要的定位权限。被动等待手机时按实际网络方式申请权限。[按动作计算权限](../app/src/main/java/com/geekplay/HostWirelessPermissions.kt) |
| AND-08 | 13 / API 33、14 / API 34 | Wi-Fi 直连及适用的仅本地热点请求 `NEARBY_WIFI_DEVICES`。被动等待且使用手动车机热点时，无线权限列表为空。通知控制单独请求 `POST_NOTIFICATIONS`，拒绝后仍应能从应用内断开。API 34 验收连接后退到后台，检查前台会话服务按连接设备类型启动，仅在已有录音权限时带上麦克风类型。[无线权限矩阵](../app/src/test/java/com/geekplay/HostWirelessPermissionsTest.kt) · [设置权限入口](../app/src/main/java/com/geekplay/HostProtocolCoordinator.kt) · [会话服务](../app/src/main/java/com/geekplay/ProjectionSessionService.kt) |
| AND-09 | 15 / API 35、16 / API 36 | 全面屏布局在窗口边界处理系统栏、刘海和键盘占用。反复开关设置与键盘，内边距应回到初始值，主操作仍可点击。API 36 起可读取仅本地热点的配置信道。系统未提供信道值时，按自动选择处理。[系统栏布局测试](../app/src/test/java/com/geekplay/HostSystemBarsWindowTest.kt) · [热点信道实现](../platform-android/src/main/java/com/geekplay/platform/android/network/LocalOnlyHotspotManager.kt) |
| AND-10 | 17 / API 37（当前目标版本） | 车机有可用局域网地址时，选择日志的同网下载，按需请求 `ACCESS_LOCAL_NETWORK`。拒绝后应提示原因，返回导出选项，仍可使用设备支持的保存或分享入口。授权后须从同网另一台设备下载成功才能判定该功能通过。投屏链路使用局域网的场景应分别验收。[导出权限及拒绝处理](../app/src/main/java/com/geekplay/HeadUnitCheckController.kt) · [导出规格](operations.md) |

## 如何验收支持声明

| 环境 | 要取得的证据 | 0.9.15 的证据边界 |
| --- | --- | --- |
| 发布 APK 和更新清单 | APK 的 `sdkVersion`、`targetSdkVersion` 与构建配置相符，清单的 `minSdk` 与 APK 一致 | 签名包和清单可核对最低 API 21，APK 目标为 API 37。[版本资产](https://github.com/cuckoohello/geekplay/releases/tag/v0.9.15) |
| API 21 下限、API 22 模拟器 | 安装同一发布 APK、冷启动、进入五个设置分类、保存后重启读回。检查 `VerifyError`、`NoClassDefFoundError`、`NoSuchMethodError`、`FATAL EXCEPTION`，记录已安装 APK 的 SHA-256 | 0.9.15 签名包已有 API 22 的安装、启动与设置回读记录，以及横竖屏截图。API 21 下限单列为待设备运行验证。[API 22 视觉基线](ui-design.md#视觉基线与复测) |
| 版本分支测试 | 对适用的 API 临界点检查功能在低版本的替代行为、高版本的授权与执行、取消或拒绝后的状态。Robolectric、传入 API 数字的策略测试分别标明 | 单测可验证权限计算、热点可用性、USB 读写、系统栏和安装判定。策略分支测试和对应版本的实机连接分别记录 |
| Android 8 车机与手机 | 记录实际后端、硬解码器与首帧，测冷连接、120 秒窗口内重连、转屏或切后台后的声音与触摸，核对导航并发和资源回收 | 按车型、固件、协议、方式填写。本基线尚缺目标车机 360 返回与真实 USB 回收的 0.9.15 实测。[实车验收](carplay.md#实车验收) · [车型能力验收](vehicle-integration.md) |
| 较新系统与后续 API | 在被改动的版本边界执行真实操作，重点核对附近设备授权、窗口边界和局域网访问。新 Android 发布后，用相同方法记录能运行的具体组合 | API 37 的构建目标可核对。API 37 端到端投屏及后续系统的实测状态需另行记录 |

每条设备结果至少带上客户端版本、车机 Android/API 与固件、连接方式、对端手机、授予或拒绝的权限、预期与实际结果。只有策略或布局测试时就注明其覆盖范围。变更最低安装版本时，同步更新本页、构建配置和安装说明，并在最低版本边界两侧验证更新页的兼容性提示。[清单生成](../tools/release/create_update_manifest.py) · [安装包验证](../tools/release/verify_release.py)
