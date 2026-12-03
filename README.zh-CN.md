<div align="center">
  <img src="asset/geekplay.png" width="180" height="180" alt="GeekPlay 图标" />
<h1><strong><font size="6">GeekPlay</font></strong></h1>
  <a href="README.md">English</a> | <a href="README.zh-CN.md">中文</a>
  <p>GeekPlay 是面向 Android 车机的 CarPlay/CarLife 投屏接收端。</p>
</div>

## Features

- 面向 Android 车机的 CarPlay 与通用 CarLife 主机；CarLife 支持 USB、Wi-Fi Direct
  以及被动热点连接。
- GeekPlay 提供亮色、暗色和跟随系统外观。
- 支持英文和简体中文界面。
- 使用构建时内置的离线证书/私钥进行纯软件 MFi 认证。
- 支持 CarPlay 有线或无线连接。
- 支持语音、导航、音乐多通道音频输出并 mapping 至 Android 的对应通道。
- 横竖屏切换和其他 Activity 尺寸变化执行一次有界的 CarPlay/AirPlay
  重连，以重新协商准确的矩形分辨率；不再使用方形画布。界面会展示重连进度，并在新会话建立后恢复画面、声音和触摸。
- 支持车机位置回传。
- CarPlay 与 CarLife 共用车机位置回传开关；手机请求时才启动 CarLife GPS 采集并上报。
- CarLife 会话建立及有效昼夜状态变化时同步日/夜主题。
- 支持学习 Android 方控按键，并将按键映射到上一曲、下一曲、播放/暂停和语音助手。
- E01/GKUI 在可信 Profile、ExtraUtils root 通道和固定哈希 GOC 载荷三重门禁下提供
  一键修复与原厂恢复。
- 活跃投屏使用前台服务保活，并在系统通知中提供返回和断开操作。
- 支持 Android 5.0+（API 21，覆盖 Android 5.1/API 22）。

## 使用方法

1. 在首屏选择 CarPlay 或 CarLife。
2. 在首屏选择连接方式：
   - 无线 CarPlay：先通过蓝牙配对 iPhone，在设备列表中选中它，再点击“连接所选设备”。
   - CarLife Wi-Fi Direct：在已发现的已配对或已记忆 Android 手机中选择设备，再点击
     “连接所选设备”。
   - CarLife 热点：点击“启动热点并等待”，让 Android 手机接入该网络后从手机端启动
     CarLife。该模式由手机主动连接，不使用所选设备目标。
   - USB：连接已解锁手机，由 USB 插入事件触发路由。
3. 投屏视频流尚未启动时，可通过设置按钮进入设置页；也可以用三指向下滑动打开设置页面。
4. 确认所有设置均已按需配置。
   仅 CarPlay 支持另一种入口手势：打开“更多设置手势”，单指从屏幕左侧
   1/8 区域的上 1/4 开始，沿左侧下滑，并在下 1/4 区域抬起。
5. 连接时按提示授予必要权限。可选的麦克风和通知栏控制可在系统设置分组中单独开启。

## 桌面小组件

在桌面的小组件选择器中添加 **GeekPlay 投屏**。初版沿用 E01 原厂 1x2 卡片风格，
显示当前连接摘要，并在可用时提供打开／返回投屏、取消／断开操作。
手机选择、权限申请和连接设置仍在应用内完成；断开投屏不会直接切换原车热点或蓝牙开关。

小组件使用标准 Android AppWidget API，不替换或修改原车桌面。
原车桌面的选择器是否接纳第三方小组件，需要在实际车机上确认。

## 当前进度

已在车机和手机平台测试。如果遇到车机不适配，请提交 issue，并附上对应日志：
`/sdcard/Android/data/com.geekplay/files/logs/carplay.log` 或
`/sdcard/Android/data/com.geekplay/files/logs/carlife.log`。

## 构建时内置离线 MFI

部署构建需提供 DER PKCS#7 证书及与之匹配的未加密 DER PKCS#8 私钥，APK 内固定路径为
`assets/offline-mfi/certificate.p7b` 和 `assets/offline-mfi/identity.pk8`。
应用运行时不提供证书选择入口。

将文件放置或链接到
`app/src/main/assets/offline-mfi/certificate.p7b` 和
`app/src/main/assets/offline-mfi/identity.pk8`。该目录由 Git 忽略，证书、私钥及部署环境的
本地打包工具不得进入版本控制。

每次 APK 构建都会运行 `:app:verifyBundledMfiAssets`。任一资产缺失、不可读或为空时，
构建会在打包前失败。可用以下命令验证本地配置：

```bash
./gradlew :app:verifyBundledMfiAssets
git status --short --ignored app/src/main/assets/offline-mfi
```

第二条命令必须将该目录标记为已忽略（`!!`）。

## 工程结构

多协议、车型、UI 的已实现扩展边界、连接语义和验收标准见
[投屏架构设计](docs/architecture.md)。新增车型或平台见[车机适配指南](docs/head-unit-integration.md)。
未来协议和车型只有在完成独立集成与验收后才会对用户开放。
上游 xcertplay 与 DiPlay 更新按能力和运行证据选择性采用，不把网页投屏、HUD、副屏或整套 UI
改写复制进产品。

| 路径 | 用途 |
| --- | --- |
| `app/` | Android 组合根：宿主生命周期、显式目录、资源、Manifest 和打包配置。 |
| `product-settings/` | 当前 schema 的产品设置、默认值、校验和归一化。 |
| `host-ui-model/` | 无 Android 依赖的宿主状态、连接命令与 Save/Cancel 事务。 |
| `projection-presentation-android/` | 协议无关的 Surface、指针帧与单一呈现挂载所有权。 |
| `media-runtime/` | 协议无关的缓冲、编解码解析、指标和媒体调度基础能力。 |
| `platform-android/` | 基于公开 Android API 的音频、输入、Wi-Fi P2P 与热点 Adapter。 |
| `platform-byd/` | BYD 平台注册；2024 唐 DiLink 5 中控屏使用标准 Android Adapter。 |
| `platform-gkui/` | 以运行证据为门禁的 Geely/GKUI 网络、车辆输入、状态与诊断 Adapter。 |
| `platform-host/` | 协议无关的车机注册、有效计划与组合 Adapter 契约。 |
| `projection-application/` | 协议无关的单会话、输入、停止与恢复事务编排。 |
| `projection-model/` | 协议无关的连接能力、显式连接方式目录与启动校验。 |
| `projection-recovery/` | 协议无关的恢复状态、确认与呈现契约。 |
| `projection-runtime/` | 协议无关的单会话 Owner、运行时目录、生命周期契约与独占操作租约。 |
| `protocol-carlife/` | 通用 CarLife 传输、协议、会话和画面呈现实现。 |
| `protocol-carplay/` | 完整 CarPlay 纵向模块：强类型设置、iAP2、AirPlay、MFi、Apple 传输、运行时及恢复接口。 |
| `protocol-carplay-ui/` | 由任一宿主 UI 渲染的 CarPlay 自治设置贡献。 |
| `transport-runtime/` | 协议与平台 Adapter 共享的协议无关、有界阻塞字节流契约。 |
| `ui-host/` | 共享 Android 宿主/设置 renderer 与响应式组件。 |
| `ui-geekplay/` | GeekPlay 界面、配色和布局。 |
| `vehicle-domain/` | 已证实的协议无关显示几何及其他共享车辆语义。 |
| `vehicle-profiles/` | 随应用交付的车型能力、校准参数及精确 Android 构建匹配。 |
| `buildSrc/` | 经测试的构建期 MFi 证书/私钥完整性校验器，不会进入 APK。 |

## 环境要求

- 启动 Gradle 需要 JDK 17 或更高版本；daemon 通过 Gradle toolchain 解析 Java 25。
- Android SDK Platform 37。
- Android 5.0（API 21）或更高版本，覆盖 Android 5.1（API 22）。
  API 21-28 的 Wi-Fi P2P 使用系统生成的凭据和频段；API 29 或更高版本保留证书派生的
  自定义 5 GHz 凭据。LocalOnlyHotspot 仅在 API 26 或更高版本提供；手动热点模式在所有
  支持的 Android 版本可用，但需要先在系统设置中启用热点。

## 构建

在 Windows PowerShell 中：

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat test lint assembleDebug verifyArchitectureBoundaries
```

在 macOS 或 Linux 中：

```bash
./gradlew test lint assembleDebug verifyArchitectureBoundaries
```

APK 打包属于部署构建。运行 `assembleDebug` 或 `assembleRelease` 前，必须将部署凭据放在：

- `app/src/main/assets/offline-mfi/certificate.p7b`
- `app/src/main/assets/offline-mfi/identity.pk8`

打包任务会解析两份文件，并验证私钥只匹配证书包中的一个证书。这两个路径已被 Git 忽略，
但未加密私钥会被原样复制进 APK，任何 APK 接收者都可以将其提取。只能使用明确获准用于
分发或测试的凭据。若私钥必须保密，不得使用该本地内置方案构建可分发 APK；应改用硬件
保护或远程签名服务。

```bash
./gradlew :app:assembleDebug
```

Release 构建还需要签名密钥库以及以下四个环境变量：

- `ANDROID_KEYSTORE_PATH`：密钥库的绝对路径。
- `ANDROID_KEYSTORE_PASSWORD`：密钥库密码。
- `ANDROID_KEY_ALIAS`：签名密钥别名。
- `ANDROID_KEY_PASSWORD`：签名密钥密码。

在 macOS 或 Linux 中：

```bash
ANDROID_KEYSTORE_PATH=/absolute/path/to/release.jks \
ANDROID_KEYSTORE_PASSWORD='keystore-password' \
ANDROID_KEY_ALIAS='release-key' \
ANDROID_KEY_PASSWORD='key-password' \
./gradlew :app:assembleRelease
```

在 Windows PowerShell 中：

```powershell
$env:ANDROID_KEYSTORE_PATH = "C:\absolute\path\to\release.jks"
$env:ANDROID_KEYSTORE_PASSWORD = "keystore-password"
$env:ANDROID_KEY_ALIAS = "release-key"
$env:ANDROID_KEY_PASSWORD = "key-password"
.\gradlew.bat :app:assembleRelease
```

密钥库和所有密码都必须保留在版本控制之外。

## 许可证

本项目采用 [GNU General Public License v3.0](LICENSE) 许可。
第三方项目、协议参考与运行时依赖的鸣谢和许可证说明见
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
