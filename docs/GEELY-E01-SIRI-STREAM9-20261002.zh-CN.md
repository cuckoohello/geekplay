# GEELY E01 Siri stream 9 焦点与音量键链路

## 基线与边界

- GeekPlay 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 本次修改前 HEAD：`5448601174d0a5d6734597cb86dde010c770914f`
- 已同步远端：`origin/main=9dba92661a2dba3f1e823552f5b44e554c03e77d`
- 固件样本：`/Users/bytedance/Projects/xcertplay/upgrade_unpack/GE13/firmware/system_extracted`
- 本次以 GE13 原厂证据确定 Siri 的焦点语义，并将同一策略应用到 GKUI 与普通
  Android；不修改解码、USB、蓝牙、导航混音或系统音量。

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
| Siri 焦点准入 | GKUI 强制，普通 Android 受共享焦点开关控制 | 所有平台始终申请焦点 | 电话与语音是明确的短时前台音频 | 平台行为一致 |
| Siri focus gain | `GAIN_TRANSIENT_MAY_DUCK` (`3`) | `GAIN_TRANSIENT` (`2`) | 与 GE13 小卡语音服务一致 | 不再误入 Alfus mix 槽 |
| 焦点 stream | 使用播放器配置值，默认 9 | 保持 | 播放流和焦点流必须一致 | 默认配置完整对应原车 stream 9 |
| Siri/电话试听 | 是否申请焦点取决于全局开关和平台 | 始终申请 transient 焦点 | 试听与实际播放策略一致 | 可离线验证所选 stream |
| 普通 Android | Siri 焦点受共享开关控制 | 与 GKUI 相同，始终 transient | 标准 Android 同样需要短暂语音焦点 | 无平台分支 |
| 本地音量 | 收到外部 duck 时将受管理音轨设为 20%，试听设为 50% | 不调用 `AudioTrack.setVolume` | 删除额外增益策略 | 音量完全由音源与系统控制 |

## 实施位置

- `shared/.../AudioFocusCoordinator.kt`
  - 只管理电话与 Siri，二者都使用 `AUDIOFOCUS_GAIN_TRANSIENT`。
  - 媒体与导航不进入该协调器，也不处理外部 duck 回调。
  - 记录请求、释放、stream、gain 和结果。
- `shared/.../AndroidMediaSink.kt`
  - 保持电话/Siri 的 AudioTrack 与焦点使用同一 stream。
- `shared/.../system/GkuiPlatform.kt`
  - 删除 `gkuiAssistantAudioFocus`，音频焦点不再依赖平台识别。
- `common/.../CarPlayHostActivity.kt`
  - 不再传递全局或 GKUI 专用焦点开关。
- `common/.../GeekPlayActivity.kt`
  - 删除共享音频焦点设置；电话和 Siri 试听固定申请 transient 焦点。

## 注意事项

- 不直接调用 `AlfusAudioManager`，也不调用 `forceVolumeControlStream(9)`。Alfus 的
  active stream 来自系统焦点栈，主动强制会绕过原车优先级。
- Siri 默认 stream 必须保持 9。若人工改成其他 stream，焦点和播放会一起跟随该值，
  但 E01 PopView 仅明确支持 0、3、6、9、10，其他值可能回退到媒体音量 UI。
- 导航仍使用独立的 stream 10 与 mix 策略。Alfus 优先返回 gain 3 的 mix 焦点，
  所以导航和 Siri 同时发生时可能显示导航音量，这是固件既有规则。
- GeekPlay 不再响应 `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK` 调整本地音轨增益；
  系统或音源负责最终音量。
- 不复制原车“焦点丢失即终止语音”的业务动作。CarPlay Siri 生命周期由 iPhone
  控制，车机只负责输出、焦点与释放。

## 回滚

1. 回退本次独立功能提交。
2. 无需清理 SharedPreferences；旧 `audio_focus_enabled` 值已不再读取。
3. 或重新安装 `geekplay-0.2.24-navigation-focus-policy.apk`。

## 自动化验收结果

- `AudioFocusCoordinatorTest`：验证媒体/导航不进入共享协调器，电话/Siri 始终精确
  请求 gain 2，电话优先级高于 Siri。
- `AndroidMediaSinkAudioTest`：从 `speechrecognition` 输入走到 Robolectric
  `AudioManager`，验证请求参数和 sink 关闭后的焦点释放。
- `GeekPlayWideSettingsLayoutTest`：验证音频设置中不再出现全局焦点开关。
- 全量测试、Lint 与 APK 结果见本次 0.2.25 发布记录。
- APK 目标类反编译确认仍调用 API 21 可用的 legacy
  `AudioManager.requestAudioFocus(listener, stream, gain)`，未引入
  `AudioFocusRequest` 或 API 23 Switch tint 调用。

## 真车验收

前置条件：Siri 声道设为 9。

```bash
adb logcat -c
adb logcat -v threadtime \
  GeekPlayAudioFocus:I AudioManager:D AlfusAudioService:D \
  HardKeyAidl:D PopViewControl:D KeyVolumeView:D '*:S'
```

- [ ] 播放 CarPlay 音乐，按音量键只改变 stream 3。
- [ ] 唤起 Siri 并让 Siri 持续播报，日志出现
  `channel=ASSISTANT stream=9 gain=2 granted=true`。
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
