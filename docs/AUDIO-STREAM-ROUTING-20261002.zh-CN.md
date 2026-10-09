# GeekPlay 0.2.22 分类音频声道发布记录

## 基线与边界

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 上一发布提交：`7accc3d`（GeekPlay 0.2.21）
- 功能提交：`69da77a`（按 CarPlay 音频类别配置 Android stream）
- 发布版本：`versionCode 32` / `versionName 0.2.22`
- 产物名：`geekplay-0.2.22-audio-stream-routing.apk`
- 本次不修改 USB、MFi、GOC、蓝牙、热点或 HUD 协议。

## 变更矩阵

| 项目 | 0.2.21 | 0.2.22 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 媒体声道 | 单独配置，旧“自动”模式 | Android stream 0..18，默认 3 | 与 GKUI 媒体流一致 | 音乐和视频音频 |
| 电话声道 | 固定按 usage 路由 | Android stream 0..18，默认 6 | 适配 GKUI 电话流 | 通话音频 |
| Siri/语音声道 | 固定按 usage 路由 | Android stream 0..18，默认 9 | 适配 GKUI 语音流 | Siri 与语音识别 |
| 导航声道 | Android stream 0..18，默认 10 | 保持 | 继续使用已验证导航流 | 导航播报 |
| 旧媒体配置 | 0 表示自动，1..10 为显式值 | 0 迁移为 3，1..10 保留 | 避免升级后路由漂移 | 首次读取时写入新键 |
| AudioTrack 创建 | 媒体与导航可显式选流 | 四类音频均按配置选流 | 各类别独立路由 | 创建失败时回退标准 usage |

## 映射关系

| CarPlay 音频类别 | 内部类别 | GKUI 默认 stream |
| --- | --- | --- |
| `media` | 媒体 | 3 |
| `telephony` | 电话 | 6 |
| `speechrecognition` | Siri/语音 | 9 |
| `default` / `alert` | 导航 | 10 |

## 发布步骤

1. 确认工作区 clean，分支和 HEAD 与本记录一致。
2. 将版本顺延为 `0.2.22`，发布标签设为 `audio-stream-routing`。
3. 运行音频路由、持久化、设置页定向测试。
4. 运行 `./gradlew test lint`。
5. 运行 `./gradlew :mobile:assembleDebug`，仅检查
   `mobile/build/outputs/apk/debug/` 中的本地测试 APK。
6. 核对 Manifest、本地测试签名、MFi 文件、GOC payload 和 Android 5.1 兼容调用；
   正式发布 APK 及其 SHA-256 由 GitHub Actions 构建后生成。
7. 审查仅包含版本与发布记录的 release diff 后提交。

## 注意事项

- stream `0..18` 包含 OEM 自定义值；除 GKUI 默认值外，不假定其他车机采用相同语义。
- 音频预览前必须断开 CarPlay，会话内修改在下次连接时生效。
- 旧媒体配置迁移只在新键不存在时执行，不覆盖已经保存的新配置。
- 本地认证资产来自被忽略的 `.private/auth-assets`，不得提交或输出其内容。

## 回滚

- 代码：回退本次 release commit，再回退功能提交 `69da77a`。
- APK：恢复 `geekplay-0.2.21-amap-hud-broadcast.apk`；设备侧降级可能需要允许
  downgrade 或卸载后重装。
- 配置：新版本写入的电话、Siri 和媒体 stream 键会被旧版本忽略，无需清理。

## 验收标准

- [x] 四类音频分别显示 0..18，默认值为 3、6、9、10。
- [x] 旧媒体 0 自动迁移为 3，旧 1..10 保持原值。
- [x] 四类 CarPlay 音频映射到各自保存的 stream。
- [x] 显式 stream 创建失败时回退标准 usage，不中断会话。
- [x] 定向测试、全量测试和 Lint 通过。
- [x] 1920x720 音频设置页无截断、重叠或嵌套卡片。
- [x] APK 为 0.2.22、`minSdk 21`，v1/v2 签名通过。
- [x] APK 内 MFi 文件与本地认证资产一致，GOC payload 校验通过。
- [x] APK DEX 不含 API 23 的 `Switch.setThumbTintList/setTrackTintList` 直接调用。
- [ ] 真车分别播放媒体、电话、Siri 和导航样例，确认路由与音量控制。

## 验收记录

- 定向测试：`AudioChannelPreviewTest`、`CarPlayFeaturePersistenceTest`、
  `GeekPlayWideSettingsLayoutTest`、`AndroidMediaSinkAudioTest` 和
  `NavigationAudioRouteTest` 全部通过。
- 全量测试：393 项通过，0 失败。
- Lint：`shared`、`common`、`mobile` 均为 0 error；保留 11、113、3 条既有 warning。
- 截图：`common/build/reports/audio-standard-android.png`，1920x720 人工检查通过；
  四类声道网格、默认值和预览按钮无重叠，页面可正常滚动。
- APK：`geekplay-0.2.22-audio-stream-routing.apk`，8,867,295 bytes。
- SHA-256：`c685a566e93636be1a84067c4da534309546e83c62db948cfc6e69986c8c9c14`。
- Manifest：`com.shihab.geekplay`，`versionCode 32`，`versionName 0.2.22`，
  `minSdk 21`，`targetSdk 37`。
- 签名：v1=true、v2=true，单一 Android Debug signer；证书 SHA-256 为
  `1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871`。
- MFi：APK 内 `identity.pk8` 和 `certificate.p7b` 与本地认证资产逐字节一致。
- GOC：APK payload SHA-256 为
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`，
  与源码资产一致。
- Android 5.1：DEX 中 API 23 Switch tint 直接调用计数为 0。
- 私有目录：`git ls-files .private` 无输出。
