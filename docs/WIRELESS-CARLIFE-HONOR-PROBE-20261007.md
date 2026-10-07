# Honor + Baidu CarLife 热点无线投屏 PoC 记录

- 日期：2026-10-07
- 分支：`feat/e01-wireless-on-7b3667c`
- 相关提交：`refactor(carlife): drive AOA bulk through UsbRequest async API`
- 工具：[`tools/carlife-wireless-probe/`](../tools/carlife-wireless-probe/)

## 1. 背景

有线 CarLife 回归 (`CarLifeHostActivity` + USB bulk) 在 Android 模拟器
`emulator 37.2.12` 上被 QEMU USB passthrough 阻塞：第一个 8 字节 bulk-OUT
在 Framework `UsbRequest.queue + requestWait` 下恒定超时，但同一 endpoint
在主机 `libusb` 侧立即成功。因此转向**无线热点模式**。

Honor NTH-AN00 作为手机，Mac 作为"车机"，两者接入同一家庭 Wi-Fi
（`192.168.50.0/24`）即可测试，不需要真实车机硬件。

## 2. Honor 侧实际入口

| 包 | 版本 | 身份 | 关键 Activity |
| --- | --- | --- | --- |
| `com.hihonor.auto` | 8.0.0.335 | 系统签名权限 | `.carlifeplus.connect.hotspot.HotspotGuideActivity` |
| `com.baidu.carlife.honor` | 预装车机侧 | 普通应用 | 提供协议栈（供反编译参考） |

用户在 Honor 上点"开始连接"（HotspotGuide 第三步）后，
`com.hihonor.auto` 内部走 `k.D().y(null, ConnectType.CARLIFE_WIFI_HOTSPOT,
false, true)` 启动热点流程，此时在 Wi-Fi 层出现 UDP 广播。

## 3. 发现：协议链路

### 3.1 UDP 发现广播

- 手机 → `255.255.255.255:7999` 每 2 s 一次
- payload 固定 ASCII `CarlifeHost`（11 字节）
- 源端口随机临时端口（如 `40236`、`47177`、`37652`、`41820`）

对应代码：`com.baidu.carlife.core.connect.ConnectManager.sendHotspotUdp()`，
`isMix4Honor()` / `isMix4Vivo()` / `isMix4OPPO()` 分支下无条件广播。

### 3.2 TCP 端口清单

车机侧收到任意 `CarlifeHost` 广播后，用源 IP 向以下端口发起 TCP 连接：

| 端口 | 常量 | 作用 | 是否计入 TOTAL_SOCKET=6 |
| --- | --- | --- | --- |
| 7240 | `SERVER_SOCKET_PORT` | COMMAND，协议帧 | 是 |
| 8240 | `SERVER_VIDEO_SOCKET_PORT` | H.264 视频 | 是 |
| 9240 | `SERVER_AUDIO_SOCKET_PORT` | 音频 | 是 |
| 9241 | `SERVER_AUDIO_TTS_SOCKET_PORT` | TTS 音频 | 是 |
| 9242 | `SERVER_AUDIO_VR_SOCKET_PORT` | 语音识别音频 | 是 |
| 9340 | `SERVER_TOUCH_SOCKET_PORT` | 触控/按键 | 是 |
| 9440 | `SERVER_DATA_SOCKET_PORT` | 数据扩展 | 否 |

`ConnectManager.addConnectSocket` 只在 `numOfSocket >= TOTAL_SOCKET`
（即前 6 个全部连上）时 `ConnectClient.getInstance().setIsConnected(true)`，
UI 从"正在连接"切到"已连接车载系统"。

### 3.3 CarLife v4.0 帧格式（channel 1 / COMMAND）

和有线 USB bulk **不同**：热点模式不包含外层 8 字节 header，只有单层：

```
bytes 0..1  = payload length    (u16 big-endian)
bytes 2..3  = reserved
bytes 4..7  = service type      (u32 big-endian)
bytes 8..   = protobuf payload
```

Service identifier 与 `common/src/main/java/com/shilapi/xcertplay/carlife/
CarLifeHandshake.kt` 中 `CarLifeService` 完全一致，无需协议升级。

### 3.4 握手序列（实测 Honor NTH-AN00）

```
HU -> phone  HU_PROTOCOL_VERSION          0x00018001  payload CarLifeProtocolVersion{major=4,minor=0}
phone -> HU  PROTOCOL_VERSION_MATCH_STATUS 0x00010002  08 01   (matchStatus=1)
HU -> phone  HU_STATISTICS                0x00018027  CarLifeStatisticsInfo
HU -> phone  HU_DEVICE_INFO               0x00018003  CarLifeDeviceInfo
HU -> phone  VIDEO_ENCODER_INIT           0x00018007  CarLifeVideoEncoderInfo
phone -> HU  SRV_0x1b                     0x0001001b  (empty, lifecycle)
phone -> HU  SCREEN_ON                    0x00010018  (empty)
phone -> HU  MOBILE_DEVICE_INFO           0x00010004  346 B
phone -> HU  MOBILE_AUTHENTICATION_RESULT 0x0001004b  08 01   (authenticated=1)
phone -> HU  0x00010051                   capability
phone -> HU  0x00010031                   capability
phone -> HU  VIDEO_ENCODER_INIT_DONE      0x00010008  08 80 0a 10 d0 05 18 1e  (1280x720@30fps)
HU -> phone  VIDEO_ENCODER_START          0x00018009  (empty)
```

此后 Honor 开始在 TCP :8240 推 H.264 Annex-B 流（NAL start code
`00 00 00 01` + `nal_unit_type` 1/5/7/8），帧率约 30 fps。

### 3.5 Honor 不走 UDP 应答

早期尝试过车机侧 UDP unicast 回 `CarlifeDevice` 字符串，Honor **不解析**
这个响应。实际触发点是**源 IP + TCP connect**：Honor 看到 TCP 请求到达
7240 就视为"车机找到我了"，开始跑握手。

## 4. PoC 结果

- 2026-10-07 10:08 跑通端到端
- 手机 UI 显示"已连接车载系统"
- `tools/carlife-wireless-probe/carlife-wireless-probe.py` 作为伪车机运行
- H.264 Annex-B 帧稳定推送到 Mac 侧 TCP :8240（1460~1804B/帧，30fps）
- 握手鉴权返回 `08 01`（authenticated=1）—— 无需额外 OEM 签名

## 5. 已知协议细节 (供仓库代码落地)

### 5.1 HU 发送包字段 (从 CarLifeProtoCodec 推出)

- `CarLifeStatisticsInfo`：
  - 1 cuid (string), 2 versionName (string), 3 versionCode (int32)
  - 4 channel (string, Geometry = `"20312173"`), 5 connectCount, 6 connectSuccessCount
  - 7 connectTimeMillis, 8 crashLog (optional)
- `CarLifeDeviceInfo`：23 个可选字段，和 Android `Build.*` 一一对应
- `CarLifeVideoEncoderInfo`：1 width, 2 height, 3 frameRate

### 5.2 phone 返回包字段

- `PROTOCOL_VERSION_MATCH_STATUS`：field 1 int32 matchStatus（1=OK）
- `MOBILE_DEVICE_INFO`：23 个可选字段，与 HU 对称
- `MOBILE_AUTHENTICATION_RESULT`：field 1 int32（≠0 为通过）
- `VIDEO_ENCODER_INIT_DONE`：1 width, 2 height, 3 frameRate（手机确认的）

## 6. 下一步 (P2 规划)

在仓库里让 GeekPlay 真的作为车机跑热点无线 CarLife：

1. 补 `NativeCarLifeSessionFactory` 的 `WIFI_HOTSPOT` 分支（当前直接
   throw `WIRELESS_PROTOCOL_UNSUPPORTED`）
2. 新建 `WifiHotspotCarLifeSession`：开 7 个 `ServerSocket`，监听
   7240/8240/9240/9241/9242/9340/9440，重用 `CarLifeHandshake` /
   `CarLifeFrameCodec` 的 wireless 分支（8 字节 header）
3. 补 UDP :7999 发现侧（监听手机 `CarlifeHost` 广播，根据源 IP 建连）
4. `WirelessCarLifeController.beginAttempt` 的 WIFI_HOTSPOT 路径接入新
   session
5. 单测 + Robolectric
6. 在 QEMU Android 5.1 (API 22) 或 API 30 AVD 内安装 GeekPlay，
   Mac 转发 Wi-Fi 到 AVD，复测 Honor 直连 GeekPlay（AVD 不走 USB passthrough，
   走纯 TCP + UDP，天然可用）

## 7. 本次固化范围 (P1)

- `tools/carlife-wireless-probe/`：Python 伪车机工具
  - `carlife-wireless-probe.py`：UDP 发现 + TCP 握手 + 多端口 socket
  - `README.md`：说明、协议常量、运行指令、已知成功 trace
- 本文档：发现 + 协议 + 下一步规划

P2 的 Kotlin 侧落地在后续独立 commit 中推进。

## 8. P2 完成记录

| 阶段 | commit | 产物 |
| --- | --- | --- |
| P2.1 | `c181d4ff feat(carlife): add hotspot TCP frame codec` | `CarLifeHotspotFrameCodec` 单层 8B header + stream reader + 9 单测 |
| P2.2 | `8dfac3b6 feat(carlife): wire WIFI_HOTSPOT to native hotspot session` | `WifiHotspotCarLifeSession` + 单测，覆盖完整 CarLife v4.0 握手 + VIDEO 首包回调 |
| P2.3 | 同上 | `NativeCarLifeSessionFactory` 的 WIFI_HOTSPOT 分支分流到新 session；`WirelessCarLifeControllerTest` 相应测试更新 |

Build：`geekplay-0.2.75-carlife-wireless-hotspot.apk`。

### P2.4 QEMU 冒烟测试记录

| 环境 | emulator-5554 (API 30, Android 11, ARM64) |
| --- | --- |
| 装包 | `adb install geekplay-0.2.75-carlife-wireless-hotspot.apk` |
| 入口 | GeekPlay 主页 → 无线连接开关 ON → CarLife → 车机固定热点 → 启动热点监听 |
| 当前状态 | UI 进入"正在等待无线 CarLife 手机…"；AVD 内 `*:7999` 已 UDP bind；GeekPlay 日志显示 `Manual hotspot userConfigured=true` |

Honor ↔ AVD 的 UDP 广播无法穿越 QEMU user-mode NAT。两条前进路径：

- **A. host-side 中继** —— `tools/carlife-wireless-bridge/carlife-wireless-bridge.py`：Mac 侧监听 Honor 的 `CarlifeHost` 广播，拿到 phone IP 后通过 `adb shell toybox nc` 向 AVD 回环注入一次 `CarlifeHost`，让 session 继续走 TCP 握手；TCP 出站走 QEMU user-mode NAT。
- **B. QEMU vmnet-bridged** —— 跳过 Google `emulator` CLI，直接 `qemu-system-aarch64 ... -netdev vmnet-bridged,ifname=en0`，让 AVD 拿到 Wi-Fi 真实 IP。实施成本大，列为"长期回归"路径。

API 22 (Android 5.1) AVD kernel 缺 Wi-Fi 栈，无线热点模式天然跑不通，不列入 P2.4 回归；长期用真机或 vmnet-bridged 兜底。
