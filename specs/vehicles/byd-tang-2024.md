# 2024 款比亚迪唐 · DiLink 5 中控

0.9.15 的档案为 `byd.tang-2024.dilink-5`，适配范围是中控屏。厂商和品牌均需匹配 `BYD`，车型名称为 `Tang`、`Tang DM-i`、`Tang DM` 或 `Tang EV`，设备为 `IVI`，固件指纹以 `BYD-AUTO/IVI/IVI:` 开头，显示标识含 `DiLink 5`，系统为 API 29 或更高。验收应包含同品牌其他车型、DiLink 3.0 固件 和只有车型名称相符的反例。[车型目录](../../vehicle-profiles/head-unit-profiles.json) · [匹配用例](../../vehicle-profiles/src/test/java/com/geekplay/vehicle/profiles/ShippedHeadUnitProfilesTest.kt)

| 场景 | 本车型的默认值与验收条件 |
| --- | --- |
| 中控显示 | 参考尺寸 2560 × 1440，方向自适应。验收 2560 × 1440 和 1440 × 2560 px，各测 160、240 dpi，共四组。按实际窗口核对首页、设置返回入口和五个分类。投屏中转屏后核对新画面与触摸位置。[自适应车型窗口组合](../ui-design.md#已登记车型的补充验收) |
| 播放默认值 | 初始目标帧率为 30 FPS，主媒体缓冲默认值为 100 ms。音频通过标准 Android 路由。保存的用户设置优先。[车型默认值测试](../../vehicle-profiles/src/test/java/com/geekplay/vehicle/profiles/ShippedHeadUnitProfilesTest.kt) |
| 能力展示 | 识别这款中控后，通过标准 Android 接口显示可用能力。私有 HUD、原车灯光控制和厂商热点在该档案下均保持未启用。[平台装配](../../platform-byd/src/main/java/com/geekplay/platform/byd/BydHeadUnitPlatformRegistration.kt) · [应用路由测试](../../app/src/test/java/com/geekplay/ShippedHeadUnitRoutingTest.kt) |

**证据范围。** 目录及宿主回归覆盖固件匹配、默认值和参考窗口。CarPlay、CarLife 的真机互通及转屏效果需逐种连接方式记录目标固件、实际 DPI、对端手机和现场结果。[车型验收方法](../vehicle-integration.md) · [显示适配依据](../../docs/head-unit-integration.md#display-registration-and-ui-regression)
