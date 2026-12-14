# 吉利 E01 · GE13 / GKUI

0.9.15 的档案为 `geely.e01.ge13.gkui`。匹配要求 Android 品牌为 `NEUSOFT`、型号为 `E01`、固件指纹以 `NEUSOFT/` 开头。设备代号不参与这一档案的匹配。替换品牌或指纹前缀后应退出该档案。相邻 GE13 车型只能继承平台已声明的能力。[发布目录](../../vehicle-profiles/head-unit-profiles.json) · [正反例](../../vehicle-profiles/src/test/java/com/geekplay/vehicle/profiles/ShippedHeadUnitProfilesTest.kt)

| 场景 | 本车型的默认值与验收条件 |
| --- | --- |
| 显示与画质 | 参考尺寸 1920 × 720，固定横屏，默认深色。CarPlay 初始选「清晰」并开启 HEVC，CarLife 初始选「均衡」。用户保存的画质优先。在 1920 × 720 px 横屏分别用 160、240 dpi 验收首页和设置，共两组。[车型显示验收](../ui-design.md#已登记车型的补充验收) |
| 原车音响 | 媒体、导航、电话、助手的初始声道分别为 3、10、6、9。三种语音角色默认允许音频焦点，默认单声道下混。用左右声道内容不同的素材试听，两边的内容都应可听。音频路由可由用户覆盖。[音频档案测试](../../vehicle-profiles/src/test/java/com/geekplay/vehicle/profiles/ShippedHeadUnitProfilesTest.kt) |
| 导航混音 | 默认「硬件压低」，`NAVI_MIX_SWITCH` 应回读为 `1`。「不压低」和「软件压低」均须回读为 `0`，两档的区别在于应用是否降低主媒体增益。原车依靠焦点识别导航声道，因此「不压低」和「硬件压低」在公共导航焦点开关允许时请求 `MAY_DUCK`，播报结束后释放。「软件压低」不请求该焦点。回读不匹配时报告失败。关闭导航焦点可能影响原车压低效果。[三档通用行为](../settings-media.md#导航时音乐) · [混音与回读测试](../../platform-gkui/src/test/java/com/geekplay/platform/gkui/GkuiNavigationAudioAdapterTest.kt) |
| 方控、蓝牙与热点 | 声明原车媒体键、语音输入、外部无线蓝牙及原车热点支持。语音接管可用且活动会话接受按键时，只向该会话投递一次。拒绝接管时原车仍可处理。热点能力须由当前固件接口确认，验证取得网络和断开后的恢复。[按键路由回归](../../platform-gkui/src/test/java/com/geekplay/platform/gkui/input/GeelyVoiceInputSourceTest.kt) · [平台能力验证](../../platform-gkui/src/main/java/com/geekplay/platform/gkui/GkuiRuntimeVerifier.kt) |
| 车辆状态与控制 | 档案还声明 HUD 导航、电动车辆状态、日行灯及投屏控制器维护。各项按实际服务、用户开关和操作前提分别验收。例如电源状态未确认时日行灯应禁止写入，维护须在投屏停止后进行。[日行灯回归](../../platform-gkui/src/test/java/com/geekplay/platform/gkui/E01DaytimeRunningLightControllerTest.kt) · [维护规格](../operations.md) |

**证据范围。** 0.9.10 在 E01 与 vivo V2046A（CarLife 8.8.4）之间完成了 CarLife 车机热点会话。0.9.15 的档案匹配和默认值可由回归测试验证。本版本的有线 CarPlay 在 360 影像返回后的声音、画面和触摸仍待目标实车验证。[既有设备记录](../../docs/carlife-compatibility.md#矩阵) · [CP-04 实车验收](../carplay.md#实车验收)
