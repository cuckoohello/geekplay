<p align="center"><img src="asset/geekplay.png" width="96" height="96" alt="GeekPlay 图标"></p>

# GeekPlay

简体中文 · [English](README.en.md)

**GeekPlay 是面向 Android 车机的开源多协议投屏框架。** 车主可以直接安装 APK，用 iPhone 连接 CarPlay，或用 Android 手机连接 CarLife。开发者可以为一款车接入原车音响、方向盘按键和 HUD，让各个投屏协议通过同一组接口使用这些能力。

[GitHub 下载](https://github.com/cuckoohello/geekplay/releases) · [Gitee 下载](https://gitee.com/cuckoohello/geekplay-releases/releases) · [安装与连接](#安装与连接) · [产品规格与验收](specs/README.md) · [工程与使用文档](docs/README.md) · [适配车型与接入协议](#适配车型与接入协议)

## 框架如何工作

手机决定使用哪种投屏协议，车机决定有哪些原车能力。GeekPlay 在建立会话时，把所选协议、当前车型可用的能力和用户设置组合成这次连接的运行配置。

| 组成 | 负责什么 |
| --- | --- |
| 投屏协议 | CarPlay 和 CarLife 分别实现设备发现、连接协商、会话恢复和协议设置。每种协议向宿主注册自己支持的连接方式。 |
| 车型档案（Profile） | 用 JSON 声明车型能力和默认值。档案按厂商、平台、车型、固件变体逐级继承，通过 Android Build 信息匹配到具体车机。 |
| 平台适配器 | 通用车机使用公开 Android API。原车蓝牙、导航混音、方控等厂商接口由对应的平台模块实现，按匹配结果和实际可用能力启用。 |
| 共享宿主 | 给两种协议提供同一套连接界面、设置、媒体输出和诊断。宿主协调启动、断开和协议切换，同一时刻由一个会话使用投屏资源。 |

**以吉利 E01 的导航混音为例。** E01 的车型档案声明支持原车混音，并将导航的默认输出设为声道 10、开启音频焦点。用户在「声音 → 导航时音乐」选择硬件压低后，GKUI 适配器写入原车的 `NAVI_MIX_SWITCH`，再读回确认是否生效。CarPlay 和 CarLife 各自处理来自手机的导航音频，共用车机的声道和焦点设置。[E01 车型规格](specs/vehicles/geely-e01.md) · [音频适配说明](docs/head-unit-integration.md#shared-audio-defaults-and-user-choices)

**2024 款比亚迪唐 DiLink 5 中控屏**展示了另一种适配范围。它在车型目录中登记参考分辨率、屏幕方向及帧率、缓冲默认值，运行时复用标准 Android 接口。界面按车机实际窗口排版，登记尺寸用于 UI 回归测试。未匹配车型也从标准 Android 能力开始。[唐 DiLink 5 中控规格](specs/vehicles/byd-tang-2024.md)

## 安装与连接

将发布页的 `geekplay-<版本>.apk` 安装到运行 **Android 5.0（API 21）或更高版本**的车机上。打开 GeekPlay，在首页选择协议，首次启动连接时按提示授予所需权限。[各 Android 版本的功能差异与验收范围](specs/android-compatibility.md)

以下是 0.9.15 在 Android 5.1 模拟器上的中文界面。首页同时显示无线和 USB 两种入口，此处模拟器的蓝牙不可用。[竖屏设置与其他窗口的验收条件](specs/ui-design.md#视觉基线与复测)

| 首页选择协议和连接方式 | 横屏设置中的分类、分组和选项 |
| --- | --- |
| <img src="specs/images/home-landscape-zh.png" width="420" alt="首页的无线状态与 USB 接入提示"> | <img src="specs/images/settings-landscape-zh.png" width="420" alt="三栏设置页中的 CarPlay 选项"> |

| 手机与协议 | USB 数据线 | 无线连接 |
| --- | --- | --- |
| iPhone · CarPlay | 用数据线接入已解锁的 iPhone，按手机提示允许连接。 | 先与车机蓝牙配对，在首页选择 iPhone，点「连接」。 |
| Android 手机 · CarLife | 用数据线接入已解锁的手机，按提示启动 CarLife。 | 使用 **Wi-Fi 直连**时，在车机选择已发现的手机并连接。使用**热点**时，在车机点「启动热点并等待」，让手机加入该热点，再从手机启动 CarLife。 |

使用手动热点时，先在车机系统设置中开启热点。CarPlay 无线在 Android 8.0（API 26）及以上还可使用「仅本地热点」，具体选项取决于车机支持的联网方式。

**日常使用。** 已成功连接的无线 CarPlay 或 CarLife Wi-Fi 直连设备可以自动重连。投屏时可按配置点返回箭头或三指下滑，回到 GeekPlay 查看连接状态，或点「断开连接」。回车机桌面可使用系统导航栏。[无线自动连接](docs/wireless-auto-connect.md)

**声音与驾驶。** 在「设置 → 声音」中试听输出声道、调节导航混音。在支持的车型上，可学习方向盘按键以切歌或唤起语音助手，也可把车机定位提供给手机，或将导航指引送到原车 HUD。

**遇到问题。** 连接失败时点「查看诊断」，查看失败阶段和下一步操作。平时也可通过「设置 → 系统 → 车机信息」打开检查页，导出脱敏会话日志。反馈车型适配问题时，请附车型、车机系统版本、所用协议和连接方式。[提交问题](https://github.com/cuckoohello/geekplay/issues) · [问题报告说明](docs/diagnostic-reports.md) · [使用统计与关闭方式](docs/usage-statistics.md)

## 适配车型与接入协议

开发新车型、投屏协议或车机界面时，可从相应规格核对输入、接入边界和验收场景。[车型与平台接入](specs/vehicle-integration.md) · [新协议接入](specs/protocol-integration.md) · [UI 设计与交互](specs/ui-design.md)

| 要做的事 | 从哪里开始 | 如何验证 |
| --- | --- | --- |
| 给已有平台增加车型或固件 | 如果平台已实现所需能力，在[车型目录](vehicle-profiles/head-unit-profiles.json)添加匹配条件、能力与默认值。 | 运行 `./gradlew :vehicle-profiles:testDebugUnitTest`，覆盖目标固件和不应命中的相邻车型。 |
| 接入新的车机平台 | 在独立的 `platform-*` 模块实现原车接口，在 `app` 注册平台，在车型目录声明使用这些能力的车型。 | 在实车验证声明的能力，例如方控事件、导航混音回读、热点启动和释放。[车机适配指南](docs/head-unit-integration.md) |
| 接入新的投屏协议 | 实现连接方式、运行配置和会话，在 `app` 注册协议，专属设置通过共享设置页展示。 | 验证从首页发起连接、收到首帧、断开后释放资源，以及切换至另一协议。[协议接入设计](docs/architecture.md#protocol-integrations) |

构建时会检查车型档案的 schema、继承关系和匹配冲突。`verifyArchitectureBoundaries` 检查模块依赖，防止厂商私有实现进入协议或共享 UI。各模块的职责和会话生命周期见[架构文档](docs/architecture.md)。

## 从源码构建

使用仓库附带的 Gradle Wrapper。启动需要 JDK 17 或更高版本，Gradle 守护进程使用 Java 25。Android SDK 版本与 CI 一致，使用 Platform 37.0 和 Build Tools 36.0.0。

```sh
./gradlew test lint verifyArchitectureBoundaries
```

**打包 APK 时还需要离线 MFi 凭据。** 将获准用于该构建和分发的 DER PKCS#7 证书与配对的、未加密的 DER PKCS#8 私钥分别放在 `app/src/main/assets/offline-mfi/certificate.p7b` 和 `app/src/main/assets/offline-mfi/identity.pk8`。该目录受 Git 忽略。打包前会校验证书和私钥是否匹配，二者会原样进入 APK，接收者可以提取其中的私钥。

```sh
./gradlew :app:assembleDebug
```

Windows PowerShell 使用 `.\gradlew.bat` 运行相同任务。调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。发布包还需配置签名密钥库和签名环境变量。[签名与发布](docs/releasing.md) · [软件更新](docs/software-updates.md) · [版本记录](CHANGELOG.md)

## 许可与鸣谢

GeekPlay 源自 xcertplay，采用 [GNU GPL v3.0](LICENSE)。项目来源、第三方贡献和依赖许可证见[第三方鸣谢](THIRD_PARTY_NOTICES.md)。
