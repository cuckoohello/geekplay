# GE13 导航声道与音乐压低机制

## 基线与样本

- GeekPlay 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 本次修改前 HEAD：`f021b4c6357b1f10d55e6ac5ffc4e311d96d6b0d`
- 已核对远端：`origin/main=18429e737228e8d75d9b6c850af89dcca2f591b6`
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
4. 高德的 `CGSettingMixingStyleBizView` 保存 `MixingStyle=1/2/3`。三个
   radio 从上到下分别下发 `3/2/1`，应用启动时读取该固定选择并再次调用
   `GAI_SetSoundMixTypeReq`；它不会按转弯、测速或其他播报类型自动切换。
5. GE13 的 `AutoAudioManager` 对三个值采用不同策略：
   - `1`：直接返回成功，不调用 Android `requestAudioFocus`；
   - `2`：申请 `AUDIOFOCUS_GAIN_TRANSIENT`，背景音暂时失去焦点；
   - `3`：申请 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`，允许导航与媒体混音。
6. GeekPlay 只暴露“不压低”和“压低音乐”两个业务选项。普通车机分别采用
   无焦点和 gain 3；GKUI 两种状态始终申请 gain 3，UI 只控制系统
   `NAVI_MIX_SWITCH=0/1`。
7. Framework 将 stream 10 转换为
   `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`（usage 12）。
8. `MediaFocusControl.calcMix()` 只把 gain 3 识别为 mix 焦点。其焦点优先级表允许
   media usage 1 与 navigation usage 12 共存。
9. usage 12 的 mix 焦点获批后，`MediaFocusControl` 调用
   `AudioService.onNaviTtsState(1)`。
10. `AudioService` 仅在车机自身的 `NAVI_MIX_SWITCH=1` 时下发
   `AudioSystem.setParameters("SetHintMessage=1")`。
11. `dspcontrol.mt6735.so` 的 `setHintMessage(int)` 将该状态送入 DSP
   `setHintState`/`RpcCodec`，实际压低发生在车机 DSP，不是应用自行修改媒体音量。
12. 播报结束后高德调用 `abandonAudioFocus()`；framework 调用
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
| GKUI 关闭压低 | 关闭时不申请焦点 | 始终申请 gain 3，UI 写 `NAVI_MIX_SWITCH=0` | framework 仍需导航焦点生命周期；是否压低由系统键决定 | 导航正常进入 stream 10，DSP 不压低娱乐音 |
| GKUI 开启压低 | 开启时申请 gain 3，但不修改系统键 | 始终申请 gain 3，UI 写 `NAVI_MIX_SWITCH=1` | 让 framework/DSP 完整接管混音 | 导航开始/结束驱动 `SetHintMessage=1/0` |
| 普通车机 | 开关关闭无焦点，开启为 gain 3 | 不变 | 普通 Android 没有 GKUI 系统混音实现 | 应用开关继续直接控制焦点申请 |
| 暂停背景音 | 代码中未独立建模 | 不提供模式 2 | 产品只需要“直接播放/压低音乐”两态 | 不会误用 gain 2 暂停媒体 |
| OEM 系统设置 | GeekPlay 不读写 `NAVI_MIX_SWITCH` | 仅 GKUI 设置页读取；用户切换时写一次 `0/1` | UI 必须控制车机真实策略，而非应用私有副本 | 重新声明 `WRITE_SETTINGS`；播报热路径不访问该键 |
| 导航诊断 | 反射 Alfus 并上报 OEM 设置值 | 仅记录 stream、原厂模式值和焦点结果 | 导航策略不再依赖 GKUI 私有接口 | 同一实现覆盖 GKUI 与普通 Android |
| turn hint 标识 | 仅有通用 stream 4 名称 | 明确记录 `NAVIGATION_TURN_HINT=4`，并保留 `NAVI_ALERT=16` | 两者在固件中是不同概念 | 后续测试不会误标声道 |
| Siri | stream 9 / gain 2 | 不变 | 与 GE13 原车语音助手链路一致 | 与导航 mix 焦点保持独立 |

## 注意事项

- Android 5.1 必须继续使用
  `requestAudioFocus(listener, stream, gain)`；这是目标固件真实 API，不是待保留的
  旧业务逻辑。
- GKUI 始终传 Android gain 3；`NAVI_MIX_SWITCH` 的 `0/1` 不能当作焦点 gain 使用。
- `NAVI_MIX_SWITCH` 仅由设置 UI 读写。导航开始、结束和播放线程不读取或修改该键。
- GE13 `framework-res.apk` 中 `WRITE_SETTINGS` 的 protectionLevel 为 `0x0`，普通安装
  APK 声明权限即可写；写入失败时 UI 回退原状态并提示。
- 只有 CarPlay type 101 是独立导航音频。若 iPhone 应用把提示混入 type 100
  主媒体 PCM，接收端无法再拆分声道或单独控制压低。
- 用户手选非 10 声道属于诊断能力；该声道不保证进入 usage 12 和 E01 DSP 导航链。
- 不调用隐藏的 `AudioManager.forceVolumeControlStream`，避免改变全局音量键目标。

## 回滚

1. 回退本次导航音频提交。
2. 普通车机无需迁移或删除 SharedPreferences。
3. 如需立即恢复运行版本，重新安装本次发布前的 APK。
4. GKUI 系统值可通过 `adb shell settings put system NAVI_MIX_SWITCH 0|1` 恢复。

## 自动化验收

- [x] 普通车机关闭压低不申请焦点，开启压低只请求 gain 3。
- [x] GKUI 在开关关闭和开启时都只请求 gain 3。
- [x] GKUI UI 读取系统键，关闭写 `0`、开启写 `1`，写失败回退显示。
- [x] 导航策略枚举不存在模式 2。
- [x] Manifest 仅声明公开的 `android.permission.WRITE_SETTINGS`。
- [x] `NAVI_MIX_SWITCH` 仅出现在 GKUI 设置适配器，不进入导航播报热路径。
- [x] 重复开始同一导航流不重复申请焦点。
- [x] 导航结束只释放一次焦点。
- [x] stream 10 保持主导航默认值，turn hint 明确为 4，NAVI_ALERT 保持 16。
- [x] 全量 400 项单元测试通过，三个模块 Lint 均为 0 error。
- [x] APK 为 `versionCode=37` / `versionName=0.2.27` /
  `minSdk=21` / `targetSdk=37`，v1/v2 签名通过。
- [x] APK 内 MFi 文件与本地认证资产逐字节一致；GOC payload SHA-256 为
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
- [x] APK 目标 DEX 中 `NAVI_MIX_SWITCH` 只由设置适配器访问，且不存在
  `forceVolumeControlStream`、API 23 Switch tint 或 `AudioFocusRequest` 调用。

产物：`geekplay-0.2.27-gkui-navigation-mix.apk`

大小：`8,862,834` bytes

SHA-256：
`c988c5163ca984158412c290a8c38c998f26649d5e37fc82f45f70eb1a52a82e`

## 真车验收

```bash
adb logcat -c
adb logcat -v threadtime \
  GeekPlayAudioFocus:I AudioManager:D MediaFocusControl:D AudioService:D \
  AlfusAudioService:D PopViewControl:D KeyVolumeView:D '*:S'
```

- [ ] 先播放 CarPlay 音乐，确认 stream 3 活跃。
- [ ] 开启“导航播报时压低音乐”，触发 Apple Maps 播报。
- [ ] GeekPlay 日志显示 `stream=10`、`mixingMode=3`、
  `mixControl=GKUI_SYSTEM`、`focusGain=MAY_DUCK`、`focus=granted`。
- [ ] Framework 日志显示 usage 12 / gain 3，随后出现
  `SetHintMessage=1`；当车机全局混音策略允许时，音乐被压低但不中断。
- [ ] 播报结束出现 `SetHintMessage=0`，音乐恢复原音量。
- [ ] 关闭“导航播报时压低音乐”后确认系统键为 `0`，再次播报。
- [ ] 日志仍显示 `stream=10`、`mixingMode=3`、`focusGain=MAY_DUCK`、
  `focus=granted`，且不出现 `SetHintMessage=1`，音乐保持原音量。
- [ ] 开启压低时，播报期间按实体音量键修改 stream 10。
- [ ] 关闭压低时，记录实体音量键由车机当前焦点策略选择的目标 stream。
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
