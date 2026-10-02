# GEELY E01 Siri stream 9 焦点与音量键链路

## 基线与边界

- GeekPlay 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 修改前 HEAD：`29d1fe7d0dae9570017c81f9fca0d162ac42f2b8`
- 已同步远端：`origin/main=45fefe43f385833bce0ae892175382333ee080b0`
- 固件样本：`/Users/bytedance/Projects/xcertplay/upgrade_unpack/GE13/firmware/system_extracted`
- 本次只重写 GKUI 上 CarPlay Siri 的音频焦点语义，不修改解码、USB、蓝牙、导航混音或系统音量。

## 固件真实通路

1. `AudioPolicy.getAudioStreamTypeForFunction("AUDIO_ASSISTANT")` 返回 `9`。
2. 小卡语音服务开始交互时调用
   `AudioManager.requestAudioFocus(listener, stream=9, gain=2)`。
3. TTS 的 IPC 参数继续携带 stream 9；UI 端把它传给
   `TextToSpeech` 的 `streamType` Bundle，音频 URL 则调用
   `MediaPlayer.setAudioStreamType(9)`。
4. GE13 `AudioManager.requestAudioFocus` 使用
   `AudioAttributes.Builder.setInternalLegacyStreamType(9)` 构造焦点属性。
5. `AlfusAudioService` 注册系统 `AudioPolicyFocusListener`。焦点获批后保存
   `AudioFocusInfo`；`getActiveStreamType()` 调用
   `AudioAttributes.toLegacyStreamType()`，因此返回 9。
6. 原车硬键服务在每次短按和长按期间读取 `getActiveStreamType()`。返回 9 时读取
   `getStreamVolume(9)`，增减后调用 `setStreamVolume(9, value, 0)`。
7. `KeyVolumeView` 监听 `VOLUME_CHANGED_ACTION`，stream 9 显示为 TTS。
8. 语音结束后原车服务调用 `abandonAudioFocus()`；Alfus 清除对应焦点，音量键回到
   其他活动流，没有活动焦点时默认返回媒体 stream 3。

## 关键证据

| 结论 | 文件与位置 |
| --- | --- |
| `AUDIO_ASSISTANT` 和 `TTS` 均映射 stream 9 | `analysis/ecarx-adapter/.../AudioPolicy.java:10-19,129-173` |
| 语音助手查询该策略而非自行猜测 | `/tmp/ge13-vr-service-jadx/sources/com/ecarx/a/c.java:30-35` |
| 语音会话申请 stream 9、gain 2，并在结束时释放 | `/tmp/ge13-vr-service-jadx/sources/com/ecarx/xiaoka/e/i.java:60-110` |
| TTS IPC 把 stream 9 传至播放端 | `/tmp/ge13-vr-service-jadx/sources/com/ecarx/xiaoka/e/n.java:206-223`、`XKTtsHandler.java:44-114` |
| TTS 与 URL 播放显式使用传入 stream | `/tmp/ge13-gkai-ui-jadx/sources/com/ecarx/xiaoka/action/XKTtsPlay.java:108-170` |
| legacy 焦点 API 将 stream 写入 AudioAttributes | `/tmp/ge13-audiomanager-jadx/sources/android/media/AudioManager.java:948-990` |
| Alfus 从焦点属性反解 active stream，空焦点默认 3 | `AlfusAudioService.smali:964-1026` |
| gain 3 被 Alfus 单独判定为 mix，原车语音的 gain 2 属于非 mix | `AlfusAudioService.smali:735-761` |
| 硬键按下先读取 active stream，再按 9 调整 | `filters/a.java:761-899,949-975` |
| 最终写入 `setStreamVolume(9, value, 0)` | `popview/b/v.java:261-291` |

`AlfusAudioService.smali` 来自
`priv-app/AlfusSystemServer/arm64/AlfusSystemServer.odex`，使用固件目录已有
`analysis/tools/oat2dex.jar` 还原。

## GeekPlay 缺陷与变更矩阵

| 项目 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| GKUI Siri 焦点准入 | 受共享焦点开关控制，默认关闭 | GKUI Siri 始终申请焦点 | 原车语音链路不受该可选开关控制 | Alfus 能看到 Siri 活动流 |
| Siri focus gain | `GAIN_TRANSIENT_MAY_DUCK` (`3`) | `GAIN_TRANSIENT` (`2`) | 与 GE13 小卡语音服务一致 | 不再误入 Alfus mix 槽 |
| 焦点 stream | 使用播放器配置值，默认 9 | 保持 | 播放流和焦点流必须一致 | 默认配置完整对应原车 stream 9 |
| Siri 试听 | 共享焦点关闭时不申请焦点 | GKUI 上强制申请 transient 焦点 | 试听必须覆盖真实音量键路径 | 可离线验证 stream 9 |
| 普通 Android | 受共享焦点开关控制 | 保持 | 隔离 GKUI 私有行为 | 无跨平台行为变化 |
| 音量写入 | GeekPlay 不直接处理原车音量键 | 保持 | 原车 PopView 已负责选流和写入 | 避免重复调音或争抢 |

## 实施位置

- `shared/.../AudioFocusCoordinator.kt`
  - 将可选共享焦点与 GKUI 必需的 Siri 焦点分离。
  - Siri 使用 `AUDIOFOCUS_GAIN_TRANSIENT`。
  - 记录请求、释放、stream、gain 和结果。
- `shared/.../AndroidMediaSink.kt`
  - 接收 `assistantAudioFocusRequired`，保持 AudioTrack 与焦点使用同一 stream。
- `shared/.../system/GkuiPlatform.kt`
  - 用独立的 `gkuiAssistantAudioFocus` capability 隔离该 OEM 策略。
- `common/.../CarPlayHostActivity.kt`
  - 仅在 capability 开启时启用必需 Siri 焦点。
- `common/.../GeekPlayActivity.kt`
  - GKUI Siri 试听同样强制申请焦点，并展示准确说明。

## 注意事项

- 不直接调用 `AlfusAudioManager`，也不调用 `forceVolumeControlStream(9)`。Alfus 的
  active stream 来自系统焦点栈，主动强制会绕过原车优先级。
- Siri 默认 stream 必须保持 9。若人工改成其他 stream，焦点和播放会一起跟随该值，
  但 E01 PopView 仅明确支持 0、3、6、9、10，其他值可能回退到媒体音量 UI。
- 导航仍使用独立的 stream 10 与 mix 策略。Alfus 优先返回 gain 3 的 mix 焦点，
  所以导航和 Siri 同时发生时可能显示导航音量，这是固件既有规则。
- 不复制原车“焦点丢失即终止语音”的业务动作。CarPlay Siri 生命周期由 iPhone
  控制，车机只负责输出、焦点与释放。

## 回滚

1. 回退本次独立功能提交。
2. 无需清理 SharedPreferences；未新增配置键。
3. 回滚后恢复为：Siri 焦点受共享焦点开关控制，并使用 gain 3。

## 自动化验收结果

- `AudioFocusCoordinatorTest`：验证 GKUI 必需焦点绕过关闭的共享焦点开关，并精确请求
  `stream=9 / gain=2`。
- `AndroidMediaSinkAudioTest`：从 `speechrecognition` 输入走到 Robolectric
  `AudioManager`，验证请求参数和 sink 关闭后的焦点释放。
- `GeekPlayWideSettingsLayoutTest`：验证 GKUI 与普通 Android 显示各自准确的焦点说明。
- `./gradlew test lint`：397 项测试通过，0 失败；三个模块 Lint 均为 0 error。
- `:mobile:packageDebug`：构建成功；内部验证 APK 的 `minSdk=21`、`targetSdk=37`，
  v1/v2 签名有效。
- APK 目标类反编译确认仍调用 API 21 可用的 legacy
  `AudioManager.requestAudioFocus(listener, stream, gain)`，未引入
  `AudioFocusRequest` 或 API 23 Switch tint 调用。

## 真车验收

前置条件：Siri 声道设为 9，共享音频焦点关闭，以验证强制策略确实独立生效。

```bash
adb logcat -c
adb logcat -v threadtime \
  GeekPlayAudioFocus:I AudioManager:D AlfusAudioService:D \
  HardKeyAidl:D PopViewControl:D KeyVolumeView:D '*:S'
```

- [ ] 播放 CarPlay 音乐，按音量键只改变 stream 3。
- [ ] 唤起 Siri 并让 Siri 持续播报，日志出现
  `channel=ASSISTANT stream=9 gain=2 granted=true required=true`。
- [ ] 同期系统日志出现 `requestAudioFocus ... stream = 9, gain = 2`。
- [ ] Alfus 日志出现 `onAudioFocusGrant activeStreamType=9` 或
  `getActiveStreamType StreamType = 9`。
- [ ] 按音量键时硬键/浮层日志显示 `audioFocus=9`、`STREAM_TTS`，且只有 stream 9
  的音量值变化。
- [ ] Siri 结束后出现 GeekPlay focus abandoned；再次按音量键回到活动媒体流，
  无活动流时回到 stream 3。
- [ ] Siri 期间接听电话，电话 stream 6 优先；挂断后仍在播报时恢复 stream 9。
- [ ] Siri 与导航提示重叠时记录实际 active stream，确认符合 Alfus 的 mix 优先规则。
- [ ] 连续执行 10 次 Siri 开始/结束，不残留 stream 9 焦点。
- [ ] 有线和无线 CarPlay 各执行一次相同流程。
- [ ] `dumpsys audio` 中无退出后残留的 `com.shihab.geekplay` Siri 焦点 owner。

当前无 ADB 设备在线，因此以上真车项目仍待执行。
