# GeekPlay 技术栈

本页记录 0.9.15 的实现选型，供修改对应模块时定位。产品行为与验收要求从[规格索引](../specs/README.md)进入。

| 范围 | 当前技术及边界 | 依据 |
| --- | --- | --- |
| 客户端与构建 | Kotlin、Android Gradle Plugin、Gradle Kotlin DSL。使用仓库 Wrapper（Gradle 9.5.0），Gradle 守护进程使用 Java 25，应用的 Java 源与目标兼容级别为 11。编译及目标 SDK 为 37，最低 API 21，使用 core-library desugaring | [Wrapper](../gradle/wrapper/gradle-wrapper.properties) · [守护进程](../gradle/gradle-daemon-jvm.properties) · [应用构建](../app/build.gradle.kts) |
| 界面、输入与会话 | Android 原生 View 与 AndroidX Activity。`host-ui-model` 定义状态和命令，`ui-host` 和 `ui-geekplay` 渲染。`projection-presentation-android` 承接画面与触摸，`projection-application` 和 `projection-runtime` 管理会话所有权 | [模块目录](../settings.gradle.kts) · [架构及生命周期](architecture.md) |
| 协议与网络 | `protocol-carplay` 拥有 iAP2、AirPlay、USBMUX/NCM 和无线引导。`protocol-carlife` 拥有 AOA、无线通道及协议状态机。公共 Android 蓝牙、Wi-Fi 和热点由 `platform-android` 提供 | [CarPlay](../specs/carplay.md) · [CarLife](../specs/carlife.md) · [协议与平台边界](architecture.md#protocol-and-vehicle-boundaries) |
| 媒体 | `media-runtime` 使用 MediaCodec、AudioTrack 和 AudioRecord 完成解码、播放和采集，使用 AndroidX Media3 对接系统媒体会话。协议将手机的媒体信息、命令、音频和视频角色映射到共同接口 | [媒体模块依赖](../media-runtime/build.gradle.kts) · [系统媒体会话](../media-runtime/src/main/java/com/geekplay/media/ProjectionMediaSessionService.kt) |
| 配置与车型 | 产品与协议的类型化设置合并保存到应用私有 JSON，Android 端使用 `AtomicFile`。车型 JSON 在构建期校验并生成 Kotlin 目录，`platform-host` 和各 `platform-*` 模块提供实际能力 | [设置存储](../app/src/main/java/com/geekplay/AndroidSettingsStore.kt) · [车型目录生成](../vehicle-profiles/build.gradle.kts) |
| 验证与交付 | JUnit 与 Robolectric 验证协议和 Android 行为，Lint 与 `verifyArchitectureBoundaries` 检查构建与依赖边界。模拟器验证应用，手机与车机验证硬件路径。GitHub Actions 构建并校验签名 APK，各下载渠道分发同一份文件 | [依赖版本目录](../gradle/libs.versions.toml) · [CI](../.github/workflows/android.yml) · [发布流程](releasing.md) |

新增协议时，从已有的协议运行时和宿主集成查找描述、发现、设置、展示与会话工厂的装配位置。修改设置格式、USB 接收或释放顺序时，下列入口分别给出实际编码和传输细节。[协议装配说明](architecture.md#protocol-integrations) · [设置文档编解码](../product-settings/src/main/java/com/geekplay/configuration/SettingsDocument.kt) · [有线 USB 接收](../protocol-carplay/src/main/java/com/geekplay/transport/IphoneUsbHost.kt) · [USBMUX 接收回归](../protocol-carplay/src/test/java/com/geekplay/transport/UsbMuxTcpReceiveQueueTest.kt) · [桥接关闭回归](../protocol-carplay/src/test/java/com/geekplay/network/Ipv6NcmBridgeTest.kt)

## 按变更运行验证

协议接入涉及注册目录、会话所有权与模块依赖。在仓库根目录运行对应的契约测试。[协议接入验收](../specs/protocol-integration.md)

```sh
./gradlew :app:testDebugUnitTest --tests '*HostProtocolCatalogTest' \
  :projection-application:testDebugUnitTest --tests '*ProjectionRuntimeTest' verifyArchitectureBoundaries
```

界面变更按窗口矩阵和状态执行布局、触控及返回交互回归。实车复测记录可用窗口、实际 DPI、截图和关键控件位置。[UI 验收矩阵](../specs/ui-design.md#分辨率与-dpi-验收矩阵)

```sh
./gradlew :ui-host:testDebugUnitTest --tests '*HostAdaptiveViewportMatrixTest' \
  --tests '*HostSettingsViewContractTest' --tests '*HostSettingsThreePaneTest' \
  --tests '*HostLayoutSpecTest' --tests '*HostConnectingStageTest' --tests '*HostProjectionReturnTest'
```

车型生成和路由测试见[车型接入指南](head-unit-integration.md#verify-before-claiming-support)。完整工程检查与设备验收流程见[协作约定](../AGENTS.md#验证与交付)。
