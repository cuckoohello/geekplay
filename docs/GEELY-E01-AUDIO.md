# 几何 E01 CarPlay 音频路由

状态：2026-09-28

`GE13-NAVIGATION-AUDIO-20261002.zh-CN.md` 中的固件级导航焦点和 DSP 结论已取代本文
关于历史实现及构建状态的内容。

## 范围

本文记录搭载 Android 5.1 / API 22 的几何 E01 车机有线 CarPlay 音频路由调查，
涵盖主音频、备用导航音频、Android 音频流选择，以及仍然存在的应用特定限制。

本文不包含 MFi 证书或私钥材料。

## 数据流

1. `AirPlayInfoPlist` 声明支持的 CarPlay 音频流格式。
2. iPhone 为主音频选择 stream type 100，为备用音频选择 stream type 101。
3. `CarPlayMediaEngine` 解析 RTSP `SETUP` 元数据。
4. `AndroidMediaSink` 在 API 22 上创建旧版 `AudioTrack`。
5. `navigation_audio_stream_type` 用于在任意车机上选择旧版导航音频流。默认值为
   10；设置页面还提供 16、4 和 3，用于特定设备测试。
6. AudioFlinger 和车机音频策略将 stream 3 作为媒体音频路由，并独立路由所选的
   导航音频流。
7. 标准 Android 使用 `navigation_audio_ducking_enabled`：关闭时不请求导航音频
   焦点，开启时请求 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`。GKUI 始终请求相同的
   可压低焦点，界面开关只负责读写 OEM `NAVI_MIX_SWITCH` 值。是否在焦点请求获准后
   降低娱乐音频音量，由 GKUI 框架和 DSP 决定。
8. 媒体音频从不请求音频焦点。在 GKUI 和标准 Android 上，电话和 Siri 始终在各自
   选择的音频流上请求 `AUDIOFOCUS_GAIN_TRANSIENT`。GeekPlay 不会响应外部 duck
   事件而修改 `AudioTrack` 增益。

## 已验证证据

| 观察项 | 证据 | 结论 |
| --- | --- | --- |
| E01 厂商音频流 | Framework `AudioPolicy` 将 `NAVIGATION_GUIDE` 映射到 10，将 `NAVIGATION_TURN_HINT` 映射到 4；`AudioManager` 另行将 `STREAM_NAVI_ALERT` 定义为 16 | Stream 10 是主要导航 TTS 声道；stream 4 和 stream 16 是不同声道 |
| 高德地图导航 | RTSP 重复协商得到 `type=100`、`audioType=media`；预备路由为 3 | 在已测试流程中，高德地图把导航音频混入主音频 |
| Apple 地图导航 | RTSP 协商得到 `type=101`、`audioType=default`；预备路由为 10 | Apple 地图使用 CarPlay `alternateAudio` |
| Android 路由 | AudioFlinger 同时显示 GeekPlay 的 Type 3 和 Type 10 音轨处于活动状态 | Stream 10 没有被重新映射到媒体声道 |
| 音量键选择 | Type 3 和 Type 10 同时播放时，媒体音量从 15 变为 16、18，而导航音量保持 18 | Activity 仍将硬件音量键指向媒体声道 |
| 稳定性 | 两次导航测试均未出现致命异常或音频渲染器故障 | 并发音频流运行稳定 |

辅助验证使用了以下临时抓取文件：

- `/tmp/e01-audio-route-postfix.txt`
- `/tmp/e01-audio-route-apple-maps.txt`
- `/tmp/e01-audioflinger-apple-maps.txt`

这些文件不属于仓库制品；可持久追溯的结论已记录在本文中。

## 变更矩阵

| 范围 | 变更前 | 变更后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| Type 101 能力 | 只有带 `compatibility` 和 `default` 标签的条目 | 增加一个不带标签的 type 101 条目，同时保留原有带标签条目 | 匹配实测有线接收端的能力结构 | Apple 地图可以协商 `alternateAudio` |
| API 22 `AudioTrack` | 非电话音频使用 stream 3 | 所有车型的导航均使用用户选择的音频流，默认使用厂商 stream 10；媒体仍使用 stream 3 | 保持媒体和导航使用独立混音声道，同时避免车型判断覆盖显式设置 | AudioFlinger 接收到相互独立的音轨 |
| 音量键 | Activity 显式选择导航音频流，随后强制切回 stream 3 | Activity 不再覆盖；Android/GKUI 根据活动音频和焦点进行选择 | 音频流选择应由车辆音频策略负责 | 不再调用 `setVolumeControlStream` 或隐藏的 `forceVolumeControlStream` |
| Activity 重建 | 没有音频流状态交接 | 将活动音频类型重新通知新挂接的 Activity 监听器 | Activity 重建后继续保持正确的音量控制目标 | 避免活动提示音期间回退到媒体声道 |
| 导航声道设置 | E01 导航固定使用 stream 10，其他车型回退到 stream 3 | `navigation_audio_stream_type` 持久化 10、16、4 或 3；不支持的值规整为 10，显式选择对所有车型生效 | 支持直接比较不同车机的路由选择 | 在下一次 CarPlay 连接时生效 |
| 音乐压低设置 | 所有平台均通过应用偏好控制焦点 | GKUI 控制 `NAVI_MIX_SWITCH`；标准 Android 保留应用偏好 | GKUI 和标准 Android 在不同层级实现音量压低 | 界面语义统一，底层存储随平台变化 |
| 设置测试 | 必须存在 CarPlay Type 101 音源 | 断开连接时，可按所选音频流和所选 mode 1/3 策略播放短提示音 | 将 Android 路由和焦点行为与 iPhone/应用行为隔离验证 | CarPlay 会话存在时拒绝测试，避免焦点干扰 |
| `AudioFocus` | 关闭压低时，所有平台均跳过焦点请求 | GKUI 始终使用 `MAY_DUCK`；标准 Android 仍按条件请求 | 即使 DSP 音量压低已关闭，GKUI 仍需要导航焦点事件 | GKUI 焦点生命周期不再依赖界面开关 |
| 非导航焦点 | 用户开关同时控制媒体、电话和标准 Android 上的 Siri | 媒体从不请求焦点；电话和 Siri 始终请求 gain 2 | 使用按类别划分的策略替代宽泛的兼容开关 | GKUI 和标准 Android 行为一致 |
| 本地增益 | 外部 duck 事件将活动音轨设为 20%；预览音量固定为 50% | 不再调用 `AudioTrack.setVolume` | 保持输出策略简单 | 可听音量由系统和音源控制 |

## 已知限制

在已测试会话中，高德地图将音乐和导航都放入 type 100/media。iOS 一旦将这些音源
混合为同一条 PCM 音频流，接收端就无法再将它们拆分到独立的 E01 声道。Apple 地图
可以提供独立的 type 101 `alternateAudio`，因此将其作为参考验证路径。

对高德地图车机版 9.1 配置的分析确认，其本地 TTS 引擎会将所选 Android stream type
同时传给旧版 `AudioTrack` 和 `requestAudioFocus`。这验证了设置页测试方法，但不会
改变上述 CarPlay 限制：只有 iOS 提供独立的 Type 101 音频流后，接收端选择声道才会
生效。

## 验收清单

- 断开 CarPlay，打开 GeekPlay 设置 -> 导航音频，然后选择 stream 10。
- 点击 `测试所选声道`；确认可以听到短提示音，且 `dumpsys audio` 将其归入
  `STREAM_NAVI_TTS`。
- 对 stream 16、4 和 3 重复本地测试。记录每个选项的可听性、混音行为和硬件音量
  类别。
- 重新选择首选音频流，关闭并重新打开 GeekPlay，确认选择结果得到保留。
- 在标准 Android 上保持 `导航时降低音乐音量` 关闭，确认声道测试不会请求音频焦点。
- 在 GKUI 上保持该开关关闭，确认系统值为 `0`，同时声道测试仍请求
  stream 10 / gain 3。
- 在 GKUI 上开启该开关，确认系统值变为 `1`，并验证相同的焦点请求会激活车机的
  音量压低策略。
- 启动有线 CarPlay 并保持音乐播放，确认主音频创建 AudioFlinger Type 3。
- 启动 Apple 地图导航，并至少触发一次语音播报。
- 确认 Type 101 与 Type 3 对应的 AudioFlinger 音轨同时存在。
- 在 GKUI 上关闭音量压低，确认下一次 Type 101 提示音记录
  `mixingMode=3 mixControl=GKUI_SYSTEM focusGain=MAY_DUCK focus=granted`，
  同时音乐保持完整音量。
- 开启音量压低后，确认焦点日志不变，且音乐遵循 E01 的音量压低策略。
- 在每种模式下按下硬件音量键并记录车辆选中的音频流；GeekPlay 不覆盖车辆的音量
  控制目标。
- Type 101 拆除后，确认导航焦点持有者已不存在，且车辆无需 Activity 覆盖即可选择
  剩余的活动音频流。
- 在一次 Activity 重建和一次 CarPlay 重连后重复测试，确认焦点在音频活动期间恢复，
  并且在拆除后不会残留。
- 确认 CarPlay 始终可见，且日志中没有 `AndroidRuntime`、`AudioTrack` 或音频焦点
  异常。

## 历史构建状态

原始实现已在对应版本中完成验证，但其焦点策略后来已经替换。当前构建证据和验收
标准请参阅 `GE13-NAVIGATION-AUDIO-20261002.zh-CN.md`。

## 回滚

重新安装上一版本 APK 即可恢复此前行为。源码回滚时，撤销导航音频实现提交即可。
无需迁移偏好设置或回滚数据库。
