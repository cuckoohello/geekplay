# CarLife 原生协议、媒体与平台兼容验收手册

## 1. 基线与边界

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 启动基线：`20343d33`（历史设备自动连接完成）
- 功能提交：
  - `259aa068`：H.264 渲染、触控/硬键反控、Wi-Fi 媒体帧拆包。
  - `0e4a923e`：Media/TTS/VR 三路 PCM 播放。
  - `edd2a733`：16 kHz 单声道 PCM 麦克风上行。
  - `35c0a3ad`：GKUI 与标准 Android 双 SPP 后端。
- 官方参考：
  `674809/carlife@f9522db31a5244b89a2f3f555b2e0ad882b48674`
  （与 `ApolloAuto/CarLife` 同提交，Apache-2.0）
- 行为交叉验证：
  `aa112901/CarProjection@b1ae81117e4baaf809d594fd11af25a0534051fa`
  （无许可证，只核对报文，不复制代码）

当前实现覆盖：

1. AOA 模式切换与附件重枚举。
2. USB bulk 双向字节流。
3. CarLife v4.0 握手、H.264 解码与 Surface 渲染。
4. Media/TTS/VR PCM 播放与 Android 音频流路由。
5. 触摸坐标映射、方向盘硬键及 16 kHz 麦克风上行。
6. 热点和 Wi-Fi Direct 七路 TCP 会话。
7. GKUI GOC selector 2 与普通 Android RFCOMM SPP 双后端。

## 2. 数据流

```text
USB_DEVICE_ATTACHED
  -> UsbProjectionRouterActivity
  -> CarLifeHostActivity
  -> USB permission
  -> 普通 Android USB 设备
       -> AOA GET_PROTOCOL(51)
       -> SEND_IDENT(52), index 0..5
       -> START_ACCESSORY(53)
       -> 等待 detach/attach 重枚举
  -> 18d1:2d00..2d05 附件设备
       -> 按 type=BULK + direction 查找 endpoint
       -> claim interface
       -> CarLife 外层帧 + 内层消息帧
       -> v4.0 握手
       -> 每秒视频通道心跳
       -> H.264 0x00020001 -> SPS/PPS -> MediaCodec -> TextureView
       -> Media/TTS/VR -> 12-byte frame -> PCM -> AudioTrack
       -> touch/key -> protobuf -> channel 6
       -> mic request -> AudioRecord 16 kHz mono PCM -> VR 0x00058001
       -> 状态 Running
```

无线热点和 Wi-Fi Direct 共用相同业务路由。区别仅在传输层：

- 热点：UDP 7999 发现手机，再连接 7240/8240/9240/9241/9242/9340/9440。
- Wi-Fi Direct：先通过蓝牙 SPP 获取手机 IP，再建立上述七路 TCP。
- GKUI SPP：`GocSppTransport` selector 2。
- 普通 Android SPP：系统 RFCOMM，UUID
  `00001101-0000-1000-8000-00805F9B34FB`。

## 3. 协议约束

### 3.1 AOA 人工核对值

| 字段 | 目标值 |
|---|---|
| `GET_PROTOCOL` | request `51`, vendor IN |
| `SEND_IDENT` | request `52`, vendor OUT |
| `START_ACCESSORY` | request `53`, vendor OUT |
| identity 0 | `Baidu` |
| identity 1 | `CarLife` |
| identity 2 | `Baidu CarLife` |
| identity 3 | `1.0.0` |
| identity 4 | `http://carlife.baidu.com/` |
| identity 5 | `0720SerialNo.` |
| accessory VID | `0x18d1` |
| accessory PID | `0x2d00..0x2d05` |

### 3.2 帧格式

- 外层头：8 字节大端，`channel:u32 + bodyLength:u32`。
- 命令/触控通道（1/6）：8 字节内层头，
  `payloadLength:u16 + reserved:u16 + service:u32`。
- 其他通道：12 字节内层头，
  `payloadLength:u32 + timestamp:u32 + service:u32`。
- 支持通道 `1..7`，单帧 body 上限 `64 MiB`。
- USB 读取允许任意分片或合包，不能假设一次 bulk read 等于一帧。

### 3.3 最小握手

| 顺序 | 方向 | service | 内容/结果 |
|---|---|---:|---|
| 1 | HU -> MD | `98305` | protocol `4.0` |
| 2 | MD -> HU | `65538` | `matchStatus=1` |
| 3 | HU -> MD | `98343` | statistics，`channel=20352101`、`cuid=12345678` |
| 4 | MD -> HU | `65540` | phone device info |
| 5 | HU -> MD | `98307` | head-unit device info |
| 6 | MD -> HU | `65611` | authentication result `true` |
| 7 | HU -> MD | `98380` | authentication result acknowledgement |
| 8 | HU -> MD | `98311` | `1920x720@30` 上限内的视频初始化 |
| 9 | MD -> HU | `65544` | video init done |
| 10 | HU -> MD | `98313` | video start |
| 11 | MD -> HU | `131073` | 首视频包，状态进入 `Running` |

视频通道 `131074` 为空 payload 心跳，每秒发送一次。
认证失败仍为终止条件；兼容逻辑不跳过或伪造 `65611(true)`。

## 4. 变更矩阵

| 对象 | 变更前 | 变更后 | 原因 | 影响 |
|---|---|---|---|---|
| 运行时 | DEX + `DexClassLoader` | 纯 Kotlin 原生会话 | 移除旧 SDK | 不再执行外部 DEX |
| AOA | SDK 内部切换 | 控制器显式 51/52/53 | 生命周期可测 | 重枚举边界可追踪 |
| USB endpoint | SDK 私有实现 | 按 bulk 类型和方向发现 | 避免硬编码下标 | 兼容 endpoint 顺序变化 |
| 帧读取 | SDK 私有实现 | 分片/合包安全 reader | USB read 无消息边界 | 防止短读错帧 |
| protobuf | SDK 生成类 | 结构化 wire codec | 不引入旧运行时 | 覆盖握手、音频、触控、硬键 |
| 认证握手 | SDK 2.1.8 顺序 | 原生实现保持同一顺序及身份 | 兼容 Vivo 等旧版手机端 | 认证仍为硬门槛 |
| 画面 | 黑色占位 View | H.264 Annex-B + MediaCodec + TextureView | 补齐实际投屏 | USB/Wi-Fi 共用 |
| Wi-Fi 媒体读取 | 任意 TCP chunk 当一帧 | 按通道读取 8/12 字节头和完整 payload | TCP 无消息边界 | 修复拆包、粘包 |
| 音频 | 数据丢弃 | Media/TTS/VR 独立 PCM AudioTrack | 补齐声音链路 | 支持暂停、恢复、停止 |
| 反控 | 未发送 | 触摸坐标缩放 + CarLife 硬键 | 补齐车机反控 | 普通 Android/GKUI 共用 |
| 麦克风 | 未采集 | 16 kHz mono PCM16 AudioRecord，经 VR 上行 | 匹配 4.0 车机实现 | 按手机命令启停 |
| 无线 SPP | 仅 GOC selector 2 | GKUI GOC + Android RFCOMM SPP 0x1101 | 支持普通 Android 车机 | 一键修复仍仅 GKUI |
| APK 资产 | DEX + PCM | 全部删除 | 无使用且授权不明 | APK 不含旧二进制 |

## 5. 注意事项

- AOA 切换成功后旧 USB 设备 detach 是正常事件，不能立即报物理拔线。
- 只有重枚举后的附件设备才能创建 `NativeCarLifeSession`。
- endpoint 必须同时满足 `USB_ENDPOINT_XFER_BULK` 和正确方向。
- `bulkTransfer` 可能短写；发送端必须循环直到整帧写完。
- 首视频包不等于画面已渲染；实车验收必须实际观察画面并检查 MediaCodec 日志。
- Wi-Fi 的命令/触控通道使用 8 字节头，视频/音频/VR/数据通道使用 12 字节头。
- 麦克风只在 `0x10022`/`0x10024` 后采集，`0x10023` 后必须停止并释放。
- 日志不得记录 USB 序列号、bus path、手机名或完整设备标识。
- 实车测试窗口结束后必须拔线并确认会话线程与 USB interface 已释放。

## 6. 回滚方案

按依赖逆序回滚：

```bash
git revert 35c0a3ad  # 普通 Android RFCOMM
git revert edd2a733  # 麦克风上行
git revert 0e4a923e  # PCM 音频
git revert 259aa068  # 视频与反控
```

若只需停用实车测试，可在设置中改为“仅 CarPlay”；不需要恢复 DEX。回滚前保留
本轮 USB 日志和 APK SHA-256，避免混淆协议版本。

## 7. 自动化验收

- [x] v4.0 protocol frame 与黄金字节一致。
- [x] 命令/视频两类内层头编码一致。
- [x] 分片和合包读取均能恢复完整帧。
- [x] `64 MiB` 超限在分配 body 前拒绝。
- [x] protobuf 必填字段、未知字段和截断输入有测试。
- [x] 三个手机能力应答可乱序到达，视频不会提前启动。
- [x] 首视频事件只报告一次。
- [x] Annex-B SPS/PPS 可初始化 H.264 MediaCodec。
- [x] Wi-Fi 长头通道可处理分片与合包。
- [x] 触摸坐标缩放、动作编码及硬键映射有测试。
- [x] Media/TTS/VR 的 init/data/pause/resume/stop 分路有测试。
- [x] 麦克风 prepare/start/end 状态与 VR 上行帧有测试。
- [x] GKUI 和普通 Android SPP 后端选择、设备地址选择有测试。
- [x] USB endpoint 不依赖下标。
- [x] 普通手机只执行 AOA 切换，不提前创建协议会话。
- [x] 旧 DEX、PCM、`DexClassLoader` 和校验任务已删除。
- [x] 全量 `test`、`lint`、debug APK 构建通过。
- [x] APK 内容扫描确认无旧 DEX/PCM。

### 7.1 验证记录

- 日期：2026-10-07。
- `./gradlew test lint :mobile:assembleDebug`：633 项测试，0 skipped，0 failure，
  0 error；lint 与 debug APK 构建通过。
- APK：
  `geekplay-0.2.81-carlife-media-platform.apk`。
- APK SHA-256：
  `630ac2d8194edfa4baed3b172eae9a8e073deb7a32055ec9c24468ba2844dded`。
- 包元数据：
  `versionCode=91`、`versionName=0.2.81`、`minSdk=21`、`targetSdk=37`。
- APK 资产：
  `e01-goc/gocsdk-spp-unified-v3` 与本地 `offline-mfi`，无 CarLife DEX/PCM。
- 全部 `classes*.dex` 扫描：
  无 `CarLifeSdk`、`ReflectiveCarLife`、`DexClassLoader` 或旧资产名；
  `NativeCarLifeSession` 与 `CarLifeFrameCodec` 位于 `classes2.dex`。
- `1920x720` Robolectric 截图：
  `common/build/reports/carlife-native-protocol-failure.png`，无截断或重叠。
- 正式 release APK：未构建；当前环境未提供 release keystore。体积核对使用
  Android debug key 临时签名的 release variant，不可作为正式交付包。

## 8. E01 实车人工单

### 8.1 前置条件

- [ ] 安装本轮 APK，记录文件名和 SHA-256。
- [ ] 有线模式选择“仅 CarLife”。
- [ ] 手机解锁并打开 CarLife。
- [ ] 准备可传数据的 USB 线。
- [ ] 清空旧日志，记录测试手机型号、Android/CarLife 版本。

抓取协议日志：

```bash
adb logcat -c
adb logcat -v threadtime NativeCarLife:I '*:S'
```

日志只包含 AOA 版本、interface/endpoint、channel/service、payload 长度和首视频事件。
不得在日志中补充 USB 序列号或手机标识。

### 8.2 AOA 与握手

- [ ] 首次枚举 VID/PID 为手机原始 USB 身份。
- [ ] 日志出现 AOA 切换开始，无 `CL-102`。
- [ ] 30 秒内重枚举为 `18d1:2d00..2d05`。
- [ ] 附件 interface 成功 claim，bulk IN/OUT 地址已记录。
- [ ] 收到 `65538(matchStatus=1)`。
- [ ] 发出 `98343`，payload 中 `channel=20352101`、`cuid=12345678`。
- [ ] 收到 `65540` 后发出 `98307`。
- [ ] 收到 `65611(true)` 后依次发出 `98380`、`98311`。
- [ ] 收到 `65544`。
- [ ] 发出 `98313`。
- [ ] 每秒持续发送 `131074` 心跳。
- [ ] 收到首个 `131073`，MediaCodec 输出首帧，UI 进入 Running。

### 8.3 媒体与反控

- [ ] 主媒体声音从 Media 通道播放，暂停/恢复/停止无残音。
- [ ] 导航播报从 TTS 通道播放并使用导航音频路由。
- [ ] 语音提示从 VR 通道播放并使用助手音频路由。
- [ ] 单击、拖动和抬手坐标与手机画面一致，无横竖屏偏移。
- [ ] 上一曲、下一曲、播放/暂停和语音键行为正确。
- [ ] 手机发起语音后收到 `0x18072`，随后持续收到 `0x58001` PCM。
- [ ] 手机结束录音后 1 秒内 AudioRecord 停止。

### 8.4 无线与平台

- [ ] GKUI：GOC selector 2 建立 SPP，引导 Wi-Fi Direct 后七路 TCP 全部连通。
- [ ] 普通 Android：系统 RFCOMM 使用 UUID
  `00001101-0000-1000-8000-00805F9B34FB`，不调用 GOC socket。
- [ ] 两个平台均能从历史成功设备通过 HFP/A2DP/ACL 事件自动连接。
- [ ] 普通 Android SPP 失败显示 `CL-210`，不出现 GOC 固件修复入口。
- [ ] GKUI selector 2 失败显示 `CL-208`，可进入一键修复。

### 8.5 负向与资源释放

- [ ] 拒绝 USB 权限显示 `CL-101`。
- [ ] 手机不支持 AOA 显示 `CL-102`。
- [ ] 不重枚举显示 `CL-103`。
- [ ] 不返回版本匹配显示 `CL-201`。
- [ ] `matchStatus!=1` 显示 `CL-202`。
- [ ] 鉴权 false 显示 `CL-203`。
- [ ] 麦克风权限拒绝显示 `CL-209`。
- [ ] 已建立但无首视频显示 `CL-401`。
- [ ] 拔线显示 `CL-301`，USB interface 和线程均释放。
- [ ] 连续连接 10 次，无卡死、残留会话或错误路由。

## 9. 尚需实体设备确认

自动化已覆盖协议与生命周期，但以下项目不能由 JVM/AVD 证明：

1. 目标车机硬解码器对手机实际 H.264 profile/level 的兼容性。
2. GKUI DSP 上 Media/TTS/VR 三类 Android stream 的最终物理声道。
3. 车机麦克风增益、回声消除和连续识别质量。
4. 普通 Android 车机是否同时提供 HFP Client、A2DP Sink 与可用 Wi-Fi Direct。
