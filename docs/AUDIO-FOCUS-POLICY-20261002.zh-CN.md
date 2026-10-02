# GeekPlay 0.2.27 分类别焦点与 GKUI 导航混音

## 边界

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 修改前提交：`5448601174d0a5d6734597cb86dde010c770914f`
- 不修改 CarPlay 解码、传输、声道选择和车机系统音量。
- 删除用户可配置的全局音频焦点策略，按音频类别和车机平台采用固定行为。

## 固定策略

| 音频类别 | 焦点行为 | 默认 stream |
| --- | --- | ---: |
| 媒体 | 不申请焦点 | 3 |
| 电话 | 始终申请 `AUDIOFOCUS_GAIN_TRANSIENT` | 6 |
| Siri | 始终申请 `AUDIOFOCUS_GAIN_TRANSIENT` | 9 |
| 普通车机导航，不压低音乐 | 不申请焦点 | 10 |
| 普通车机导航，压低音乐 | 申请 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` | 10 |
| GKUI 导航 | 始终申请 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` | 10 |

所有 stream 均继续允许用户选择；表中仅为默认值。电话与 Siri 共用一个焦点协调器，
电话优先级高于 Siri。导航焦点由 Type 101 生命周期独立管理。GKUI 的压低开关只读写
系统 `NAVI_MIX_SWITCH`，不参与导航焦点分支。

## 变更矩阵

| 项目 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 全局焦点设置 | 一个开关同时控制媒体、电话和普通 Android Siri | 删除 UI、持久化和运行时参数 | 不同类别不应共用一个含义模糊的策略 | 行为固定且跨平台一致 |
| 媒体焦点 | 开关开启时申请 gain 1 | 永不申请 | 保持既有默认行为 | 不与车机其他媒体争抢焦点 |
| 电话焦点 | 受全局开关控制 | 始终 gain 2 | 电话属于短时前台音频 | 不再因设置关闭而与背景音叠加 |
| Siri 焦点 | GKUI 强制 gain 2，普通 Android 受开关控制 | 全平台始终 gain 2 | 删除 OEM 分支 | GKUI 与普通 Android 一致 |
| 导航焦点 | 所有平台均由压低开关决定是否申请 | GKUI 始终 gain 3；普通车机保持开关控制 | GKUI framework 需要导航焦点事件驱动 DSP | 关闭 GKUI 压低时仍有焦点生命周期，但 DSP 不压低 |
| 导航压低开关 | 所有平台均读写应用 SharedPreferences | GKUI 读写 `NAVI_MIX_SWITCH=0/1`；普通车机保持 SharedPreferences | 两个平台的压低执行层不同 | UI 表达相同，底层控制点按平台分离 |
| 外部 duck | 收到 `LOSS_TRANSIENT_CAN_DUCK` 后将所有受管理音轨设为 20% | 不处理本地增益 | 删除额外音量策略 | 音量由系统和音源决定 |
| 试听音量 | `AudioTrack.setVolume(0.5f)` | 不设置 | 简化试听路径 | 使用音轨和系统当前音量 |
| 实体音量键目标 | Activity 在导航开始/结束和试听时指定 stream | 不调用 `setVolumeControlStream` | stream 目标属于车机焦点系统职责 | 避免覆盖电话、Siri 或 OEM 选流 |

## 注意事项

- GeekPlay 不设置实体音量键目标；Android/GKUI 根据活动音频与焦点决定 stream。
- 焦点回调使用无操作 listener，以便 legacy API 21 的申请与释放使用同一实例。
- 已保存的 `audio_focus_enabled` SharedPreferences 值不再读取，不需要迁移或删除。
- GKUI 播报热路径不读取或写入 `NAVI_MIX_SWITCH`；该键只在设置页加载和用户切换时访问。
- GE13 将 `WRITE_SETTINGS` 定义为普通权限；普通 Android 上写入路径不会执行。
- 电话与 Siri 收到焦点丢失后不主动停止或调整音量；生命周期继续由 CarPlay 控制。

## 回滚

1. 回退本次提交，或安装
   `geekplay-0.2.26-system-volume-routing.apk`。
2. 如需恢复 GKUI 开关值，执行
   `adb shell settings put system NAVI_MIX_SWITCH 0|1`。
3. 旧 `audio_focus_enabled` 值仍可由旧版本读取。

## 自动化验收

- [x] 媒体和导航不会进入非导航焦点协调器。
- [x] 电话与 Siri 在所有平台均请求 stream 对应的 gain 2。
- [x] 电话抢占 Siri 后，电话结束会恢复 Siri 的 transient 焦点。
- [x] APK DEX 中不存在 `audio_focus_enabled` 和平台专用 Siri 焦点字段；生产
  源码与目标类字节码中不存在 `AudioTrack.setVolume`。
- [x] 生产源码与 APK 中不存在 `setVolumeControlStream`。
- [x] 普通车机导航关闭时无焦点、开启时请求 gain 3。
- [x] GKUI 导航无论开关状态均请求 gain 3。
- [x] GKUI 开关只映射 `NAVI_MIX_SWITCH=0/1`，普通车机继续使用应用偏好。
- [x] 全量 400 项单元测试通过：shared 255、common 145，0 失败。
- [x] shared/common/mobile 三个模块 Lint 均为 0 error；既有 warning 分别为
  11、112、3，新增文件无 warning。
- [x] APK 为 `versionCode=37` / `versionName=0.2.27` /
  `minSdk=21` / `targetSdk=37`，v1/v2 签名通过。
- [x] APK 内 MFi 文件与本地认证资产逐字节一致；GOC payload SHA-256 为
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
- [x] 1920×720 GKUI 音频设置截图非空，新描述与开关无重叠或截断。

产物：`geekplay-0.2.27-gkui-navigation-mix.apk`

大小：`8,862,834` bytes

SHA-256：
`c988c5163ca984158412c290a8c38c998f26649d5e37fc82f45f70eb1a52a82e`

## 真车验收

- [ ] GKUI 和普通 Android 分别播放 CarPlay 媒体，确认没有 GeekPlay 媒体焦点 owner。
- [ ] 两个平台分别触发电话和 Siri，确认均为所选 stream / gain 2。
- [ ] 电话与 Siri 重叠时电话优先；电话结束后仍在活动的 Siri 恢复焦点。
- [ ] 外部应用请求 duck 时，GeekPlay 不调用本地音轨增益调整。
- [ ] 媒体、电话、Siri 和导航试听均不附加本地 50% 音量限制。
- [ ] 普通车机导航关闭压低时无焦点，开启时为 gain 3。
- [ ] GKUI 在开关关闭和开启时都保持 stream 10 / gain 3。
- [ ] GKUI 开关关闭写入 `NAVI_MIX_SWITCH=0`，开启写入 `1`。
