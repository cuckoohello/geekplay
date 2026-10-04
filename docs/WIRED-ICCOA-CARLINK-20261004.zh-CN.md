# GeekPlay 有线 ICCOA Carlink 实施与验收手册

## 1. 基线与输入

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 初始有线 ICCOA 基线：`ed658172bd63b2562064bb75f18d0139b956778a`
- 参考 APK：`/Users/bytedance/Downloads/ICCOA+Carlink_v2.0.6.apk`
- APK SHA-256：
  `5d42202d5ec60a305cc75b5d1c9c7b8d3f13e511749dad40c74d103e4417ba53`
- 样本 `ccd.data` SHA-256：
  `90b0a1b0d4c7e471a86bf7c7098832071750673967efc650dbe6d5a381584665`
- 仅用于行为分析的原始 `libovmsink.so` SHA-256：
  `d9315ceec6ff370531886250af2689e3b40074ee3ca94ea1c6b3378c6af8897e`
- 交付版本：`versionCode=56` / `versionName=0.2.46`
- 交付文件：`geekplay-0.2.46-wired-iccoa-kotlin.apk`

远端已执行 `git fetch --prune origin`。当前功能分支与 `origin/main` 已长期分叉，
本次不做 rebase，只在上述目标提交上增量实现。

## 2. 范围与数据流

本次只实现有线 ICCOA，不增加无线 ICCOA，也不增加协议选择项。

1. USB 路由器按设备身份自动分流。
2. Apple VID 继续进入原 `CarPlayHostActivity`。
3. 已知 Android 厂商进入独立 `AndroidLinkHostActivity`。
4. 普通 Android 模式通过 AOA 51/52/53 请求切换为配件模式。
5. AOA 使用 8 字节大端头复用本地 RTSP、RTP、UIBC、认证、控制、媒体、
   传感器和证书端口。
6. 认证使用 P-256 ECDH/ECDSA、HMAC-SHA256、HKDF-SHA256 和 AES-GCM。
7. 样本 `ccd.data` 自动发送，不展示证书说明或确认框。
8. 纯 Kotlin 有线 WFD 层解析 RTSP、TCP 长度帧、RTP 和 MPEG-TS，并把
   H.264/AAC 数据交给 Android `MediaCodec`/`AudioTrack`。
9. 第一帧实际渲染后才隐藏连接状态并进入全屏。

明确不实现无线 ICCOA、UDP/RTCP、RTSP interleaved、HDCP、H.265 或
MPEG-2 Video；这些都不是当前 AOA 有线链路的依赖。

## 3. 变更矩阵

| 项目 | 变更前 | 变更后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| USB Manifest 入口 | CarPlay Activity 直接接收 Apple | 无界面 Router 接收受支持设备 | 统一自动识别 | Apple 行为保持，Android 独立分流 |
| USB 过滤 | 仅 Apple `05AC` | 增加 Google/OPPO/Xiaomi/OnePlus/vivo | 覆盖 ICCOA 手机 | 其他 VID 不会唤起 App |
| 通用 AOA `18D1:2D0x` | 未处理 | 仅 ICCOA 描述符或预期重枚举窗口接管 | AOA PID 不具协议唯一性 | 无关 AOA 设备保持静默 |
| 首页有线入口 | 有线 CarPlay | 有线 CarPlay / ICCOA Carlink | 不增加协议选择 | 自动判断 Apple/Android |
| Android 页面 | 无 | 独立连接状态和全屏投屏页 | 不污染 CarPlay 控制器 | 两套状态机相互隔离 |
| AOA 重枚举 | 无 | 30 秒短期标记，切换期拔插不报错 | USB 模式切换会正常断开 | 页面不闪回首页 |
| 认证 | 无 | ICCOA 1.2 认证和快速重连配对存储 | 建立加密通道 | 不记录 PIN、密钥和手机 ID |
| 车机证书 | 无 | 自动使用本地样本 `ccd.data` | 按最终交互取消人工确认 | 样本身份仅供实验 |
| WFD 媒体层 | arm64 `libovmsink.so` | 纯 Kotlin RTSP/RTP/TS/H.264/AAC | 移除闭源运行时依赖 | 所有 CPU ABI 共用同一实现 |
| 传输模式 | 原库含 UDP、TCP 和 interleaved 分支 | 仅 `RTP/AVP/TCP;unicast`，固定端口 15550 | 有线 AOA 实际只使用此路径 | 不承诺无线 Miracast |
| 触控通道 | JNI 将 byte[] 写入 UIBC socket | Kotlin 直连 4321 并发送原始 JSON/AES-GCM 数据 | 保持手机端线格式 | 不增加额外长度头 |
| Android 5.1 兼容 | 原库需修补 `__register_atfork` | 无 native ABI 和 native 导入 | 消除系统符号兼容风险 | APK 不再包含 `libovmsink.so` |
| 未知设备 | 无统一策略 | 不打开页面、不弹窗、不 Toast | 避免协议猜测 | 视为未识别设备 |
| 已识别后失败 | 泛化失败 | 权限/AOA/确认/认证/证书/RTSP/拔线分别显示 | 支持现场定位 | 错误只在 ICCOA 页面出现 |

## 4. Clean-room 依据

- JNI 注册表虚拟地址：`0x11ec80`。
- 五个原入口：`start@0x80240`、`pause@0x806fc`、`resume@0x80800`、
  `stop@0x80904`、`onUibcEvent@0x80b78`。
- `WifiDisplaySink` 能力构造位于 `0x73f00` 附近；反汇编确认
  `mUsingTCPTransport=true`、`mUsingTCPInterleaving=false`。
- `RTPReceiver` 在 `0x78c98`、`0x78e00`、`0x78e5c` 使用固定端口
  `15550`，配对 RTCP 端口为 `15551`，但有线运行路径不建立 RTCP 通道。
- TCP datagram 使用 2 字节大端长度头；MPEG-TS 使用 RTP payload type 33；
  视频为 stream type `0x1B`，音频为 ADTS AAC `0x0F`。
- 可审计基线为 Apache-2.0 AOSP：
  `frameworks/av@f05e50e/media/libstagefright/wifi-display` 及
  `media/libstagefright/mpeg2ts`。自研代码未复制参考 APK 的闭源实现。

## 5. 本地资源准备

```bash
scripts/prepare-iccoa-certificate.sh \
  '/Users/bytedance/Downloads/ICCOA+Carlink_v2.0.6.apk'
```

脚本会：

1. 校验输入 APK；
2. 提取并校验 `ccd.data`；
3. 输出到被 Git 忽略的 `.private/auth-assets`；
4. 不提取、不修补、不打包 `libovmsink.so`。

不得提交 `.private` 内容，也不得在日志或报告中输出证书正文、PIN、会话密钥或手机 ID。

## 6. 错误与现场判断

| 页面错误 | 触发证据 | 现场动作 |
| --- | --- | --- |
| USB 权限被拒绝 | 权限广播拒绝或 20 秒未授权 | 重新插线并允许 USB |
| 不支持 AOA | 请求 51 未返回协议 1/2 | 确认手机 Carlink/USB 模式支持 |
| AOA 切换失败 | 52/53 失败或 10 秒未重枚举 | 解锁手机、换数据线后重试 |
| 手机确认超时 | 15 秒内未建立 RTSP/UIBC 代理 | 查看手机端确认提示 |
| 认证失败 | AuthRequest 无效、签名/HMAC 错误或 20 秒超时 | 清除手机配对后重试 |
| 证书无效/拒绝 | 本地资源缺失或加密证书通道失败 | 核对 `ccd.data` hash |
| 媒体通道启动失败 | 本地 15550 端口无法监听或会话密钥长度错误 | 检查端口占用和认证日志 |
| 投屏超时 | 20 秒无第一帧 | 检查 RTSP/RTP 和解码日志 |
| 手机已断开 | 已进入连接流程后收到真实 detach | 检查数据线和 USB 口 |

## 7. 全面验收 Checklist

### 6.1 静默与自动路由

- [ ] U 盘、USB 摄像头、未知 VID/PID：无页面、无弹窗、无 Toast。
- [ ] 无关 AOA `18D1:2D0x` 且无 ICCOA 描述符：保持静默。
- [ ] iPhone：仍进入原有有线 CarPlay 页面并完成连接。
- [ ] 小米、OPPO、vivo 各至少一台：自动进入 ICCOA 页面。
- [ ] 首页无协议选择项和证书确认项。

### 6.2 AOA 与错误

- [ ] 首次 USB 权限允许后继续，不重复弹权限。
- [ ] 权限拒绝显示“USB 访问被拒绝”。
- [ ] AOA detach/attach 期间页面持续显示连接中，不返回首页。
- [ ] AOA 不支持与重枚举超时显示不同错误。
- [ ] 连接中、认证后、播放中分别拔线，均显示手机断开。

### 6.3 认证、证书与媒体

- [ ] 首次连接完成普通认证。
- [ ] 再次连接完成快速认证。
- [ ] 手机要求确认时仅显示“请在手机上确认连接”。
- [ ] 不出现证书说明或人工确认。
- [ ] 第一帧渲染后才进入全屏。
- [ ] 触摸单击、拖动和双指操作坐标正确。
- [ ] 视频连续播放 30 分钟，无持续积压或黑屏。
- [ ] 投屏音乐 AAC 解码和系统音量正常。
- [ ] RTSP 被阻断时显示投屏超时，不误报认证失败。
- [x] APK 内不存在 `libovmsink.so` 和其他 ICCOA native 运行库。

### 6.4 回归

- [x] 1920x720 中文首页无截断、重叠。
- [x] 800x480 紧凑页面仍可看到错误和返回按钮。
- [x] 520 项单元测试全部通过。
- [x] Lint 仅保留本次变更前已有的 3 个错误。
- [x] APK 包名、版本、minSdk、签名和 SHA-256 已核对。

## 8. 回滚

代码回滚：

```bash
git revert <本次提交>
```

本地证书回滚：

```bash
rm -f .private/auth-assets/ccd.data
```

设备回滚：卸载本版后重新安装
`geekplay-0.2.43-wired-iccoa-carlink.apk`。回滚不修改手机、车机系统分区或 MCU。

## 9. 当前验证边界

- 已完成 clean-room AOA、复用帧、认证、RTSP、RTP、MPEG-TS、SPS、ADTS
  和加密协议单测。
- 已完成 RTSP M1-M7 与 RTP-over-TCP 本地 socket 环回。
- 已完成 1920x720 和 800x480 Robolectric 视觉检查。
- 当前没有在线 E01 和 ICCOA 手机，尚不能宣称真机首帧、触控、AAC 或长稳通过。
- 样本证书不代表 ICCOA 量产授权，量产仍需正式车辆 ID 与官方证书。

## 10. 最终产物证据

- APK：`geekplay-0.2.46-wired-iccoa-kotlin.apk`
- 文件大小：`9,177,355` bytes
- APK SHA-256：
  `469887962d95ff4bb37b89daf3dfa6515198de354eeb9e966e79ade46312fbef`
- Manifest：`com.shihab.geekplay`，`versionCode=56`，`versionName=0.2.46`，
  `minSdk=21`，`targetSdk=37`
- 签名：Android Debug，v1/v2 验证通过
- APK 内 `assets/ccd.data` SHA-256：
  `90b0a1b0d4c7e471a86bf7c7098832071750673967efc650dbe6d5a381584665`
- APK native 内容：无 `lib/` 条目，无 `libovmsink.so`。
