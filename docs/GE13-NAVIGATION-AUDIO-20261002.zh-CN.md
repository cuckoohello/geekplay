# GE13 导航声道与音乐压低机制

## 基线与样本

- GeekPlay 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 修改前 HEAD：`29d1fe7d0dae9570017c81f9fca0d162ac42f2b8`
- 功能提交：`05c3ed4`
- 已核对远端：`origin/main=45fefe43f385833bce0ae892175382333ee080b0`
- XCNaviService：
  `priv-app/XCNaviService/XCNaviService.apk`
  - package：`ecarx.naviservice`
  - version：`3.2 (118F)`，versionCode `4495`
  - SHA-256：
    `f949a1b4c0e433f255c620ced6e21be328cc5a024564f8a42ac2dce70b469844`
- 实际地图播放端：
  `app/Navi/Navi.apk` + `app/Navi/arm/Navi.odex`
  - package：`com.autonavi.amapauto`
  - version：`4.3.7.603767`，versionCode `400005`
  - APK SHA-256：
    `680cc4d2fe4bcc7e8d011080121107d3be6e19685db7f35483d0619c576b1d90`

`XCNaviService.apk` 的完整 JADX 结果只有 7 个无关方法失败；音频相关类均完整。
`Navi.apk` 不含 DEX，Java 代码位于 `Navi.odex`，已使用固件目录中的
`analysis/tools/oat2dex.jar` 和同固件 `framework/arm/boot.oat` 还原后分析。

## 固件真实数据流

1. 高德 GE13 适配类
   `DongRuan_GE13_InteractionImpl -> DongRuan_Default_InteractionImpl ->
   JILI_Gkui_Default_InteractionImpl`。
2. `JILI_Gkui_Default_InteractionImpl.getIntValue(30007)` 调用
   `PolicyAPI.getAudioPolicy().getAudioStreamTypeForFunction("NAVIGATION_GUIDE")`。
3. GE13 `AudioPolicy` 返回 stream 10。播放端的 `AudioTrack` 与焦点请求使用同一
   `AudioConfigData.getStreamType()`。
4. 播报开始时，高德调用
   `AudioManager.requestAudioFocus(listener, stream, audioMode)`；Android 5.1
   使用该 legacy API。混音播报的 `audioMode` 是
   `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`，即数值 3。
5. Framework 将 stream 10 转换为
   `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`（usage 12）。
6. `MediaFocusControl.calcMix()` 只把 gain 3 识别为 mix 焦点。其焦点优先级表允许
   media usage 1 与 navigation usage 12 共存。
7. usage 12 的 mix 焦点获批后，`MediaFocusControl` 调用
   `AudioService.onNaviTtsState(1)`。
8. `AudioService` 仅在 `NAVI_MIX_SWITCH=1` 时下发
   `AudioSystem.setParameters("SetHintMessage=1")`。
9. `dspcontrol.mt6735.so` 的 `setHintMessage(int)` 将该状态送入 DSP
   `setHintState`/`RpcCodec`，实际压低发生在车机 DSP，不是应用自行修改媒体音量。
10. 播报结束后高德调用 `abandonAudioFocus()`；framework 调用
    `onNaviTtsState(0)` 并下发 `SetHintMessage=0`，恢复背景声音。

## XCNaviService 的职责边界

`ecarx.naviservice.b.l` 只管理导航音量与静音：

- Android 8 以下查询 `NAVIGATION_GUIDE` 对应 stream，再使用
  `getStreamVolume` / `setStreamVolume`。
- Android 9 及以上改用 `CarAudioManager` 的 `navi_usage`。
- 监听 `VOLUME_CHANGED_ACTION` 或 `ICarVolumeChangeCallback`，把静音状态发布给
  导航卡片、仪表和 OpenAPI 客户端。

该 APK 不申请音频焦点，也不实现音乐压低。焦点请求在 `Navi.odex`，压低判定在
framework，最终执行在 DSP。

## 声道结论

| OEM 功能 | Android stream | 本次用途 |
| --- | ---: | --- |
| `NAVIGATION_GUIDE` | 10 | 导航语音主播报，GeekPlay 默认值 |
| `NAVIGATION_TURN_HINT` | 4 | 转向提示映射，不是高德主 TTS 查询结果 |
| `STREAM_NAVI_ALERT` | 16 | Framework 独立自定义流，不等于 turn hint |
| `STREAM_MUSIC` | 3 | CarPlay 主媒体 |

因此不能把 stream 4 或 stream 16 当成 GE13 导航主播报流，也不能把导航和媒体都
路由到 stream 3。

## 变更矩阵

| 项目 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 开启压低时的焦点 | gain 2 (`TRANSIENT`) | gain 3 (`MAY_DUCK`) | 固件只把 gain 3 识别为 mix；media 活跃时 gain 2 走非混音优先级，可能被拒绝或暂停媒体 | 正确触发 usage 12 的 DSP 压低链 |
| 关闭压低时的 E01 焦点 | 验证 mix-off 后 gain 3 | 保持 gain 3 | Alfus 需要 mix owner 才能稳定报告 stream 10 | 音量键仍调导航；`NAVI_MIX_SWITCH=0` 阻止 DSP 压低 |
| 非 GKUI 压低 | gain 2 | gain 3 | Android 标准“可压低”语义就是 `MAY_DUCK` | 其他播放器收到 `LOSS_TRANSIENT_CAN_DUCK` |
| E01 设置准入 | 额外检查 `AlfusAudioManager` 类是否可见 | 由已确认的 GKUI capability 决定，策略直接读写系统键 | 原车 `AudioImpl` 直接读写该键，类加载探测不是固件链路的一部分 | 避免错误判为不支持 |
| E01 音量键 | 额外反射 `forceVolumeControlStream` | 只依赖 stream 10 的焦点 owner；保留 Activity 级标准回退 | 原车硬键每次从 Alfus 查询 active stream | 避免全局强制选流和残留状态 |
| turn hint 标识 | 仅有通用 stream 4 名称 | 明确记录 `NAVIGATION_TURN_HINT=4`，并保留 `NAVI_ALERT=16` | 两者在固件中是不同概念 | 后续测试不会误标声道 |
| Siri | stream 9 / gain 2 | 不变 | 与 GE13 原车语音助手链路一致 | 与导航 mix 焦点保持独立 |

## 注意事项

- Android 5.1 必须继续使用
  `requestAudioFocus(listener, stream, gain)`；这是目标固件真实 API，不是待保留的
  旧业务逻辑。
- `NAVI_MIX_SWITCH` 是系统级设置。GeekPlay 只在确认 GKUI capability 后操作，并
  读回验证；写入失败时不会假定已经关闭压低。
- 只有 CarPlay type 101 是独立导航音频。若 iPhone 应用把提示混入 type 100
  主媒体 PCM，接收端无法再拆分声道或单独控制压低。
- 用户手选非 10 声道属于诊断能力；该声道不保证进入 usage 12 和 E01 DSP 导航链。
- 不调用隐藏的 `AudioManager.forceVolumeControlStream`，避免改变全局音量键目标。

## 回滚

1. 回退本次导航音频提交。
2. 无需迁移或删除 SharedPreferences。
3. 如需立即恢复运行版本，重新安装本次发布前的 APK。
4. 若人工修改过系统设置，执行
   `adb shell settings put system NAVI_MIX_SWITCH 1`
   恢复车机默认的导航压低开关。

## 自动化验收

- [x] `navigationAudioFocusGain(false, false)` 不申请焦点。
- [x] 标准 Android 开启压低时请求 gain 3。
- [x] E01 stream 10 且 `NAVI_MIX_SWITCH=0` 读回成功时仍请求 gain 3。
- [x] `NAVI_MIX_SWITCH` 写入值与读回值不一致时标记失败。
- [x] 重复开始同一导航流不重复申请焦点。
- [x] 导航结束只释放一次焦点。
- [x] stream 10 保持主导航默认值，turn hint 明确为 4，NAVI_ALERT 保持 16。
- [x] 全量 397 项单元测试通过，三个模块 Lint 均通过。
- [x] APK 为 `versionCode=33` / `versionName=0.2.23` /
  `minSdk=21` / `targetSdk=37`，v1/v2 签名通过。
- [x] APK 内 MFi 文件与本地认证资产逐字节一致；GOC payload SHA-256 为
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
- [x] APK 目标 DEX 中导航焦点枚举只保留 `MAY_DUCK(3)`，且不存在
  `forceVolumeControlStream`、API 23 Switch tint 或 `AudioFocusRequest` 调用。

产物：`geekplay-0.2.23-gkui-audio-policy.apk`

SHA-256：
`0936443e37459fc051b96514e5d7886dc33df772f39a53f2c4990d6b755f442b`

## 真车验收

```bash
adb logcat -c
adb logcat -v threadtime \
  GeekPlayAudioFocus:I AudioManager:D MediaFocusControl:D AudioService:D \
  AlfusAudioService:D PopViewControl:D KeyVolumeView:D '*:S'
```

- [ ] 先播放 CarPlay 音乐，确认 stream 3 活跃。
- [ ] 开启“导航播报时压低音乐”，触发 Apple Maps 播报。
- [ ] GeekPlay 日志显示 `navigationStream=10`、`focusGain=MAY_DUCK`、
  `focus=granted`、`naviMix=1`。
- [ ] Framework 日志显示 usage 12 / gain 3，随后出现
  `SetHintMessage=1`；音乐被压低但不中断。
- [ ] 播报结束出现 `SetHintMessage=0`，音乐恢复原音量。
- [ ] 关闭“导航播报时压低音乐”后再次播报。
- [ ] 日志显示 stream 10 / gain 3 / `naviMix=0`，音乐保持原音量。
- [ ] 两种模式下，播报期间按实体音量键都只修改 stream 10。
- [ ] 播报结束后，实体音量键回到当前媒体流。
- [ ] 连续执行 10 次开始/结束，无残留焦点 owner，无残留 DSP reduction。
- [ ] 有线和无线 CarPlay 分别完成一次上述流程。
- [ ] Siri 仍为 stream 9 / gain 2，电话仍为 stream 6，互不回归。

## 证据位置

- `XCNaviService.apk`：`ecarx.naviservice.b.l`
- `Navi.odex`：`hc` (`AutoAudioManager`)、`hb` (`AudioTrackFactory`)、
  `AudioConfigData`、`DongRuan_GE13_InteractionImpl`、
  `JILI_Gkui_Default_InteractionImpl`
- `analysis/ecarx-adapter/.../AudioPolicy.java`
- `analysis/ecarx-adapter/.../AudioImpl.java`
- `framework/arm/boot.oat`：`android.media.AudioAttributes`、
  `MediaFocusControl`、`AudioService`
- `priv-app/AlfusSystemServer/arm64/AlfusSystemServer/.../AlfusAudioService.smali`
- `lib/hw/dspcontrol.mt6735.so`：
  `setHintMessage(int)`、`setHintState(int,int)`、`RpcCodec::setMixState(int,bool)`
