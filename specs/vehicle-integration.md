# 新车型、固件与车机平台适配规格

为一款车写适配规格，先写清哪些固件会命中、车主会得到哪些功能，以及某项原车服务不可用时还能使用哪些功能。已交付的车型和固件各自记录匹配条件、默认值及设备证据。[逐车型规格](vehicles/README.md) · [车型接入指南](../docs/head-unit-integration.md)

## 先确定接入范围

| 需求 | 规格中应写清 | 落点 |
| --- | --- | --- |
| 已有平台增加车型 | 目标车机与邻近车型的 Android Build 差异、参考屏幕、屏幕方向、首次安装默认值，以及每项能力的适用范围 | 在目录中复用厂商和平台，增加车型与精确固件规则。对应能力已有适配器时，可由数据完成接入 |
| 同一车型增加固件变体 | 哪些事实继承、哪些不同，哪些 Build 字段能区分目标与相邻固件，用户原先保存的选择如何继续生效 | 为可区分的固件登记独立 `profileId` 和匹配条件，仅在有证据的层级覆盖事实 |
| 引入新平台或新增原车能力 | 用户动作、输入输出、平台接口可用条件、拒绝或断开时的结果，以及已取得资源由谁恢复 | 通过 `vehicle-domain` 的窄接口表达车辆语义，由独立 `platform-*` 实现并在 `app` 显式装配。网络、按键、导航等能力分别判断 |

车型事实按厂商、平台、车型和固件变体逐级继承。Android Build 信息用于匹配实际固件。档案记录显示、声音、性能默认值和车辆能力。设备序列号、实时电量、Wi-Fi 凭据不属于档案。运行时先解析精确档案，再由注册的平台验证能力，最后将可用接口交给协议与宿主。[Build 匹配规则](../platform-host/src/main/java/com/geekplay/platform/host/HeadUnitBuildIdentity.kt) · [平台路由与能力计划](../platform-host/src/main/java/com/geekplay/platform/host/HeadUnitPlatform.kt) · [应用装配入口](../app/src/main/java/com/geekplay/ProjectionHostApplication.kt)

## 行为与验收

| 编号 | 前提与操作 | 通过条件与依据 |
| --- | --- | --- |
| VEH-01 | 用同一 APK 分别在目标固件、相邻机型和未知车机上启动 | 目标匹配唯一档案。未知车机使用标准 Android。档案已匹配但平台注册或验证不可用时，保留该车显示与默认值，使用可用的标准接口。[量产档案路由测试](../app/src/test/java/com/geekplay/ShippedHeadUnitRoutingTest.kt) · [平台路由](../platform-host/src/main/java/com/geekplay/platform/host/HeadUnitPlatform.kt) |
| VEH-02 | 支持的车机接收方控输入或向 HUD 发送导航 | 平台产生类型化按键，只有活动会话接收。学习新映射时由用户确认绑定。HUD 开关和可用导航输出端共同决定指引订阅，关闭 HUD 后仍可播导航语音。[车辆输入所有权测试](../app/src/test/java/com/geekplay/application/ProjectionApplicationTest.kt) · [按键学习](../app/src/test/java/com/geekplay/HeadUnitSetupTest.kt) · [订阅测试](../protocol-carplay/src/test/java/com/geekplay/transport/Iap2RouteGuidanceHandshakeTest.kt) |
| VEH-03 | 新增固件匹配规则 | 同一字段的允许值取其一，所有已填写字段和 API 范围同时满足才能命中。只填品牌、引用不存在的上级、使用未知字段或两条规则范围重叠时，构建阶段拒绝生成目录。至少给出一个应命中和一个不应命中的输入。[目录生成测试](../buildSrc/src/test/kotlin/com/geekplay/buildlogic/GenerateHeadUnitProfilesTaskTest.kt) |
| VEH-04 | 同一平台有多款车，只有其中一款验证了某项能力 | 在得到验证的最小范围声明能力。共享平台能力可继承，只在特定车型验证的输出由该车型独占。首次安装采用档案默认值，已保存的用户选择优先。增加一个只登记屏幕的同平台车型作为反例，确认它不会获得其他车型的私有音频或 HUD。[档案继承](../vehicle-domain/src/test/java/com/geekplay/vehicle/HeadUnitProfileCatalogTest.kt) · [车型接入指南](../docs/head-unit-integration.md) |
| VEH-05 | 档案声明了依赖实时证据的能力，服务却不可用，或调用成功后回读不一致 | 只在匹配的平台内验证。可用性取决于具体能力所需的证据。某项服务缺失时，该车其余已验证的能力仍可用。对需要回读的操作，值未证实时向调用方返回失败。接管硬件或网络后由原适配器完成清理，再允许其他会话取得资源。[平台能力与标准回退](../platform-host/src/main/java/com/geekplay/platform/host/HeadUnitPlatform.kt) · [平台装配测试](../platform-host/src/test/java/com/geekplay/platform/host/PlatformCompositionTest.kt) · [网络租约测试](../platform-android/src/test/java/com/geekplay/platform/android/network/RetainedHeadUnitNetworkOwnerTest.kt) |
| VEH-06 | 新车仅知道屏幕尺寸与方向 | 可以先登记显示适配。`facts.display.widthPixels` 与 `heightPixels` 成对提供，作为 UI 回归样例。实际窗口决定排版，方向策略单独生效。原车音响、HUD 和私有网络控制按各自的声明与验证结果启用。[车型生成测试](../buildSrc/src/test/kotlin/com/geekplay/buildlogic/GenerateHeadUnitProfilesTaskTest.kt) · [布局规格](ui-design.md) |
| VEH-07 | 开启车机位置共享，手机尚未请求，随后订阅并接收一次定位 | 定位开关、车机是否取得定位、是否已向手机成功发送是三个独立事实。无有效定位时不构造位置。新平台提供位置来源，协议负责订阅和发送，界面根据实际传递结果更新状态。[CarPlay 位置回调测试](../protocol-carplay/src/test/java/com/geekplay/location/AndroidCarPlayLocationProviderTest.kt) · [CarLife 定位发送测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeGpsPublisherTest.kt) |

## 交付与证据

每个已登记车型在[车型规格目录](vehicles/README.md)有入口。请在对应车型页记录可复现的目标与相邻固件、能力差异、实际输入输出以及仍待完成的实车场景。

交付新车型时按**能力**记录结果。匹配和继承可由构建及单元测试验证。实车记录注明车型、固件、Android API、APK 版本、所用手机与协议、动作和现场结果。有 HUD 的车型验证显示和清屏，有热点控制的车型验证取得与归还。某项只有档案或模拟器证据时，写明「已登记，待实车验证」。

车型目录生成、模块接线与测试命令见[车型接入指南](../docs/head-unit-integration.md#verify-before-claiming-support)。
