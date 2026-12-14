# 设置与媒体

两个协议共用产品设置及车辆能力接口，各自保存协议设置并在启动时生成运行配置。Android 的画面、音频输出归 `media-runtime`。车型档案提供首次使用的默认值，用户保存的选择优先。[配置模型](../product-settings/src/main/java/com/geekplay/configuration/SettingsDocument.kt) · [车型默认值](../app/src/main/java/com/geekplay/HeadUnitProductSettingsDefaults.kt)

## 设置和画面

| 编号 | 前提与操作 | 可观察结果与验收入口 |
| --- | --- | --- |
| CFG-01 | 新安装后打开设置，编辑多个字段，保存或取消，再重启应用 | 首次读取使用默认值。普通编辑先修改草稿，保存时一起生效。取消撤销尚未保存的编辑。明确标为立即保存的操作（如确认试听后的声道）在重启后保留。[设置事务测试](../app/src/test/java/com/geekplay/HostSettingsControllerTest.kt) · [试听保存测试](../app/src/test/java/com/geekplay/HeadUnitSetupTest.kt) |
| CFG-02 | 已有设置包含无法识别的字段、内容损坏，或保存中途失败 | 兼容的用户选择应保留，可修复的部分按当前默认值修复。遇到无法解析或超限的文档，先保全原文件再恢复默认值。写入中断后仍能读取上一份有效设置。[持久化与恢复](../app/src/main/java/com/geekplay/AndroidSettingsStore.kt) · [回归用例](../app/src/test/java/com/geekplay/AndroidSettingsStoreTest.kt) |
| CFG-03 | 修改音频输出、焦点或某个协议的专属设置 | 输出声道或单声道格式变更需要重建会话。只改焦点开关可在活动流中释放或恢复焦点。更改另一个协议的专属配置不应导致当前协议重建。[变更生效规则](../product-settings/src/main/java/com/geekplay/configuration/SettingsChangeImpact.kt) · [生效范围测试](../product-settings/src/test/java/com/geekplay/configuration/SettingsChangeImpactTest.kt) |
| VID-01 | 分别设置 CarPlay 和 CarLife 的画质，再重连 | 每个协议独立保存分辨率和目标帧率。原生、清晰、均衡、流畅、极速对应原生画布的 1、4/5、2/3、1/2、1/3。帧率为 15–60 FPS，步长 5。首次安装采用匹配档案的默认档位。[画质档位](../product-settings/src/main/java/com/geekplay/configuration/VideoResolutionScale.kt) · [帧率范围](../product-settings/src/main/java/com/geekplay/configuration/VideoFrameRate.kt) · [车型目录](../vehicle-profiles/head-unit-profiles.json) |
| VID-02 | 停车后发起流畅度测试，手机画面静止或变化很少 | 用户可停止测试或保留当前值。发送端帧率受内容限制、观测不到卡顿时，保留当前设置。只有观测支持调整时才给出相应推荐，由用户确认应用。[CarPlay 测试](../app/src/test/java/com/geekplay/CarPlaySmoothnessSearchTest.kt) · [CarLife 测试](../app/src/test/java/com/geekplay/CarLifeSmoothnessSearchTest.kt) |
| VID-03 | 投屏画面已协商，主画面有可用的 Surface | 视频优先经 MediaCodec 硬件解码，直接渲染到 Surface。记录实际解码器名称、配置、首帧和持续输出。在 Surface 尚未就绪时关闭会话也必须归还持有的视频数据。[媒体输出](../media-runtime/src/main/java/com/geekplay/media/AndroidMediaSink.kt) · [视频资源回收测试](../media-runtime/src/test/java/com/geekplay/media/VideoPayloadSinkLifecycleTest.kt) |

设置页的分类、分栏、滚动恢复、锁定反馈及控件可达性见 [UI 设计与交互](ui-design.md)。

## 声音输出与导航混音

本节定义声音输出和导航焦点。麦克风上行、系统播放器以及「原车蓝牙」模式的控制权见 [语音、麦克风与媒体控制](voice-and-media-controls.md)。

| 编号 | 前提与操作 | 可观察结果与验收入口 |
| --- | --- | --- |
| AUD-01 | 在投屏音频模式下同时播放媒体与导航 | 媒体、导航、电话和助手按各自角色路由。导航、电话和助手可分别选择声道与是否允许申请焦点。指定声道范围为 0–19，未指定时用 Android 默认路由。车型提供首次安装默认值，用户可覆盖。[声道模型](../vehicle-domain/src/main/java/com/geekplay/vehicle/audio/AudioOutputSettings.kt) · [逐车型规格](vehicles/README.md) |
| AUD-02 | 用户在「设置 → 声音 → 导航时音乐」选择模式，并在音乐播放期间触发导航播报 | CarPlay 与 CarLife 共用一个三选一偏好。按下表核对播报开始、结束时的音乐音量，以及由谁执行压低。导航焦点与压低方式分别设置。选择原车蓝牙播放时，此项不可编辑。[设置页用例](../app/src/test/java/com/geekplay/GeekPlaySettingsDesignTest.kt) · [音频设置生效规则](../product-settings/src/main/java/com/geekplay/configuration/SettingsChangeImpact.kt) |

### 导航时音乐

| 选项 | 适用情形 | 播放音乐并触发一次导航播报时的预期 |
| --- | --- | --- |
| 不压低（`MIX`） | 希望音乐和导航以各自原有音量同时播放 | 播报期间音乐继续播放，主媒体增益保持原值。 |
| 软件压低（`SOFTWARE`） | 希望由 GeekPlay 调整自己输出的投屏音乐，包括没有原车混音能力的车机 | 应用平滑降低主媒体音量，导航语音保持正常。播报结束后音乐平滑恢复，用户设定的车机系统音量保持原值。 |
| 硬件压低（`HARDWARE`） | 希望由支持原车混音的车机音频系统或 DSP 调整音量 | 播报期间由原车系统压低音乐，结束后恢复。GeekPlay 的软件增益保持原值，避免两次压低。需要回读的平台须核实原车设置，写入失败、不可读或值不符时应向用户报告。 |

声音页始终列出「不压低」「软件压低」。当车型声明原车混音能力且适配器支持回读时，再列出「硬件压低」。标准 Android 默认不压低，用户保存的硬件偏好在标准路径按软件模式执行并展示。支持原车混音的车型可指定自己的首次安装默认值。[选项与显示规则](../ui-host/src/main/java/com/geekplay/ui/host/HostSettingsPages.kt) · [标准 Android 行为测试](../platform-android/src/test/java/com/geekplay/platform/android/audio/NavigationAudioAdapterTest.kt) · [车型规格](vehicles/README.md)

验收软件档时应验证主媒体实际增益，验收硬件档时应验证系统回读和实际听感。`0.9.15` 的 CarPlay 已有压低和恢复指令的增益回归。CarLife 的 PCM 输出已接入导航路由与焦点，其导航 TTS 与主媒体并发时的软件增益处理仍是实现缺口。[CarPlay 输出回归](../media-runtime/src/test/java/com/geekplay/media/AndroidMediaSinkDuckingTest.kt) · [CarLife 音频输出](../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeAudio.kt)

音频实车场景应包含 Podcast 独播、媒体与导航语音并发、主媒体短暂停止后恢复、导航结束。记录声道路由、焦点变化、实际音量，以及恢复后连续观察窗口内的欠载、重新缓冲、解码失败和丢包。验收预期为声音连续，恢复后这些计数没有新增。选择原车蓝牙播放时，另行验证所选协议和车机音源的组合。[车机音频适配说明](../docs/head-unit-integration.md#shared-audio-defaults-and-user-choices)
