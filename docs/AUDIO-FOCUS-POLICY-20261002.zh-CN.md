# GeekPlay 0.2.26 分类别焦点与系统音量路由

## 边界

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 修改前提交：`5448601174d0a5d6734597cb86dde010c770914f`
- 不修改 CarPlay 解码、传输、声道选择和车机系统音量。
- 删除用户可配置的全局音频焦点策略，按音频类别采用固定行为。

## 固定策略

| 音频类别 | 焦点行为 | 默认 stream |
| --- | --- | ---: |
| 媒体 | 不申请焦点 | 3 |
| 电话 | 始终申请 `AUDIOFOCUS_GAIN_TRANSIENT` | 6 |
| Siri | 始终申请 `AUDIOFOCUS_GAIN_TRANSIENT` | 9 |
| 导航，不压低音乐 | 原厂模式 1 语义，不申请焦点 | 10 |
| 导航，压低音乐 | 原厂模式 3，申请 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` | 10 |

所有 stream 均继续允许用户选择；表中仅为默认值。电话与 Siri 共用一个焦点协调器，
电话优先级高于 Siri。导航焦点由 Type 101 生命周期独立管理。

## 变更矩阵

| 项目 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 全局焦点设置 | 一个开关同时控制媒体、电话和普通 Android Siri | 删除 UI、持久化和运行时参数 | 不同类别不应共用一个含义模糊的策略 | 行为固定且跨平台一致 |
| 媒体焦点 | 开关开启时申请 gain 1 | 永不申请 | 保持既有默认行为 | 不与车机其他媒体争抢焦点 |
| 电话焦点 | 受全局开关控制 | 始终 gain 2 | 电话属于短时前台音频 | 不再因设置关闭而与背景音叠加 |
| Siri 焦点 | GKUI 强制 gain 2，普通 Android 受开关控制 | 全平台始终 gain 2 | 删除 OEM 分支 | GKUI 与普通 Android 一致 |
| 外部 duck | 收到 `LOSS_TRANSIENT_CAN_DUCK` 后将所有受管理音轨设为 20% | 不处理本地增益 | 删除额外音量策略 | 音量由系统和音源决定 |
| 试听音量 | `AudioTrack.setVolume(0.5f)` | 不设置 | 简化试听路径 | 使用音轨和系统当前音量 |
| 实体音量键目标 | Activity 在导航开始/结束和试听时指定 stream | 不调用 `setVolumeControlStream` | stream 目标属于车机焦点系统职责 | 避免覆盖电话、Siri 或 OEM 选流 |

## 注意事项

- GeekPlay 不设置实体音量键目标；Android/GKUI 根据活动音频与焦点决定 stream。
- 焦点回调使用无操作 listener，以便 legacy API 21 的申请与释放使用同一实例。
- 已保存的 `audio_focus_enabled` SharedPreferences 值不再读取，不需要迁移或删除。
- 电话与 Siri 收到焦点丢失后不主动停止或调整音量；生命周期继续由 CarPlay 控制。

## 回滚

1. 回退本次提交，或安装
   `geekplay-0.2.25-per-channel-audio-focus.apk`。
2. 无数据库和系统设置回滚项。
3. 旧 `audio_focus_enabled` 值仍可由旧版本读取。

## 自动化验收

- [x] 媒体和导航不会进入非导航焦点协调器。
- [x] 电话与 Siri 在所有平台均请求 stream 对应的 gain 2。
- [x] 电话抢占 Siri 后，电话结束会恢复 Siri 的 transient 焦点。
- [x] APK DEX 中不存在 `audio_focus_enabled` 和平台专用 Siri 焦点字段；生产
  源码与目标类字节码中不存在 `AudioTrack.setVolume`。
- [x] 生产源码与 APK 中不存在 `setVolumeControlStream`。
- [x] 导航 mode 1/3 测试保持通过。
- [x] 全量 393 项单元测试通过：shared 255、common 138，0 失败。
- [x] shared/common/mobile 三个模块 Lint 均为 0 issue。
- [x] APK 为 `versionCode=36` / `versionName=0.2.26` /
  `minSdk=21` / `targetSdk=37`，v1/v2 签名通过。
- [x] APK 内 MFi 文件与本地认证资产逐字节一致；GOC payload SHA-256 为
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
- [x] 1920×720 音频设置截图非空、无重叠，删除开关后布局连续。

产物：`geekplay-0.2.26-system-volume-routing.apk`

大小：`8,858,949` bytes

SHA-256：
`4d4d49177bc3e135a38aeab0500b59dba85eba15a2730b04f8cb781a2ae94931`

## 真车验收

- [ ] GKUI 和普通 Android 分别播放 CarPlay 媒体，确认没有 GeekPlay 媒体焦点 owner。
- [ ] 两个平台分别触发电话和 Siri，确认均为所选 stream / gain 2。
- [ ] 电话与 Siri 重叠时电话优先；电话结束后仍在活动的 Siri 恢复焦点。
- [ ] 外部应用请求 duck 时，GeekPlay 不调用本地音轨增益调整。
- [ ] 媒体、电话、Siri 和导航试听均不附加本地 50% 音量限制。
- [ ] 导航关闭压低为 mode 1/no focus，开启压低为 mode 3/gain 3。
