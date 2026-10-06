# 有线 ICCOA Carlink 静态对照审查

## 1. 基线

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 当前实现：`bc21c09d2f3a1c1c9e364cac623b5e6138c62901`
- 参考 APK：`/Users/bytedance/Downloads/ICCOA+Carlink_v2.0.6.apk`
- 参考 APK SHA-256：
  `5d42202d5ec60a305cc75b5d1c9c7b8d3f13e511749dad40c74d103e4417ba53`
- 参考包名：`com.ucarhu.demo`
- 参考版本：`2.0.6-v1.2.12-202301290958-5a25c0f`

本轮为只读静态分析。参考 APK 的 Java、smali 与 native 实现分别交叉核对，
没有把 JADX 局部反编译失败解释为参考功能缺失。

## 2. 已确认问题

| 优先级 | 问题 | 当前实现 | 参考实现 | 影响 |
| --- | --- | --- | --- | --- |
| P1 | H.264 PES 被直接当作 access unit | `WiredIccoaMedia.kt:382-409` | `ATSParser` 跨 PES 组装 NAL/access unit | SPS/PPS 与 IDR 分属不同 PES 时可永久黑屏 |
| P1 | 麦克风与语音能力声明不实 | `AndroidLinkProtocolChannels.kt:39-47,182-218` | `ControlManager` + `UCarAudioManager` + `CarAudioRecorder` | 通话、语音助手、TTS 及车机麦克风场景静音 |
| P1 | 长期配对私钥可导出 | `AndroidLinkAuthenticator.kt:99-123` | AndroidKeyStore 不可导出 EC 私钥 | 应用私有数据泄漏后可冒充车机快速认证 |
| P1 | 缺少手机心跳 watchdog | `AndroidLinkProtocolChannels.kt:131-179` | 收到心跳后重置 7 秒超时，超时主动断链 | 手机进程假死但 socket 未断时会话永久卡住 |
| P1 | OVM control 虚假宣告 | `WiredIccoaRtsp.kt:316-325` | 解析 `ovm_control` 端口并支持 `wfd_idr_request` | 丢包、decoder 或 Surface 重建后无法主动请求 IDR |

### 2.1 H.264 access unit 组装

当前 `PesAssembler` 只在 PES 边界回调，`onVideoPes()` 随即把整个 PES payload
交给解码器。PMT 首次发现视频 PID 后会等待 IDR；如果手机先在独立 PES 中发送
SPS/PPS，再在下一 PES 中发送 IDR，SPS/PPS 会因“不含 IDR”被丢弃，IDR 又因
不含 SPS 无法解析尺寸，视频无法完成配置。

现有测试固定构造“SPS + IDR 位于同一 PES”，未覆盖：

- SPS/PPS 独立 PES、IDR 位于下一 PES；
- 一个 access unit 跨多个 PES；
- 一个 PES 包含多个 access unit；
- Surface/decoder 重建后从 P 帧开始接收。

### 2.2 UCar 音频与麦克风

当前在获得 `RECORD_AUDIO` 权限后向手机声明 `isSupportMic=true`，并默认声明
`isSupportVoiceWaken=true`，但：

- MEDIA/AUDIO 端口只解密并丢弃消息；
- CONTROL method 6 麦克风状态未处理；
- 没有 AudioRecord、AEC 或 PCM 上行；
- IP call、modem call、AI、ring、notification、TTS、system 等分类音频未播放。

完整实现前应先把未实现能力声明为 `false`，避免手机选择不可用路径。

### 2.3 配对私钥

当前将 `localKeyPair.private.encoded` 仅做 Base64 后写入 SharedPreferences。
参考 APK 通过 AndroidKeyStore alias 生成并使用不可导出的 `secp256r1` 私钥。

修复时需单独处理 Android 5.1/API 21-22 的 KeyStore 能力边界，不应直接牺牲
当前 E01 兼容性。

### 2.4 心跳与运行态失活

当前每 2 秒向手机发送心跳，但收到手机 CONTROL method 1 后不更新任何状态。
参考实现每次收到手机心跳都重置 7 秒 watchdog，超时后主动断开底层链路。

相关风险：`AndroidAccessorySession.recv()` 把 Bulk IN 的 0 和负返回都当作
暂时无数据；如果未收到 USB DETACHED 广播，运行态 USB 错误也可能永久轮询。

### 2.5 OVM control

当前 RTSP M3 响应宣告：

```text
ovm_control_capability: supported
```

但 M4 处理不解析手机返回的 OVM control 端口，也不建立控制 socket。参考
`libovmsink.so` 会解析该端口，并包含 `wfd_idr_request` 路径。

未实现前应移除能力宣告；若实现，需要补充端口协商、IDR 请求、关闭和错误传播。

## 3. 次级差异

| 项目 | 当前实现 | 参考 APK | 风险 |
| --- | --- | --- | --- |
| AAC capability | `AAC 00000001 00` | `AAC 0000000F 00` | 部分手机可能选择不到期望 AAC 模式 |
| 时间戳 | 丢弃 RTP timestamp 与 PES PTS/DTS | 使用 RTP/PTS 输出 `timeUs` | 抖动或长时播放可能音画漂移 |
| Surface 生命周期 | Surface 销毁即释放 codec | dummy Surface 保持 decoder | 返回页面时可能从 P 帧重启失败 |
| 前后台 | 仅发送一次 foreground | method 4/5 + pause/resume | 后台仍持续解码和播放 |
| UIBC key | 仅触摸 JSON | 触摸与按键 JSON | 无投屏按键事件 |
| 电话/元数据 | 忽略 CONTROL 9/10/11 | 电话、音乐、导航状态 | 不影响基础画面，但功能不完整 |
| 传感器 | SENSOR 端口只 drain | GPS、灯光、陀螺仪、车速等 | 无车况上报 |

## 4. 已对齐项目

- AOA 51/52/53 请求、六个 identity 字段与动态 serial；
- AOA 8 字节 mux header、10 字节 create-socket body；
- channel 1-9 与端口 `4321/7236/15550/57209-57249`；
- UCar 20 字节 header、flags、sequence、CRC16；
- 普通认证、快速认证、P-256、HMAC、ECDSA、ECDH、HKDF、AES-GCM；
- AuthConfirm 解密与手机地址提取；
- `ccd.data` 证书格式与发送方式；
- RTSP M1-M7 主握手、TCP RTP 两字节长度头；
- PAT/PMT/PES 与 ADTS AAC 基础解析；
- UIBC touch JSON、坐标缩放和可选 AES-GCM。

## 5. 当前自动化测试边界

52 项 ICCOA/USB 定向测试通过，覆盖：

- AOA identity、重枚举标记、mux 与 header/body 分离；
- UCar header、CRC、protobuf、AES-GCM、普通/快速认证；
- 证书与基础控制配置；
- RTSP 主握手、TCP RTP、PAT/PMT/PES、AAC；
- UIBC touch、USB 路由及连接页面状态。

以下关键样例未覆盖：

- SPS/PPS 与 IDR 分属不同 PES；
- 手机心跳停止但 socket 保持连接；
- UCar 分类音频与麦克风上下行；
- OVM control 端口与 IDR 请求；
- Surface 重建与前后台切换；
- Bulk IN 负错误；
- PTS/DTS 与音画同步。

## 6. 修复顺序

1. 先修正能力声明：未实现麦克风、voice wake、OVM 时不得宣告支持。
2. 实现 H.264 elementary-stream/access-unit assembler，并保留 SPS/PPS/CSD。
3. 增加手机心跳 watchdog 与运行态 USB 失活检测。
4. 补齐 MEDIA 分类音频、麦克风上行和前后台/IDR 恢复。
5. 将配对私钥迁移到 AndroidKeyStore，并保留 API 21-22 的明确兼容方案。

## 7. 后续实车验收

- [ ] 首帧：覆盖 SPS/PPS 独立 PES 与 IDR 延迟到达。
- [ ] Surface：Home/返回、系统栏、旋转、窗口重建后画面恢复。
- [ ] 长稳：连续 30 分钟无黑屏、积压或音画漂移。
- [ ] 心跳：冻结/杀死手机 Carlink 进程后 7-10 秒内车机进入可重试失败态。
- [ ] USB：endpoint stall、短写、拔线、重枚举和无 DETACHED 广播路径。
- [ ] 音频：投屏音乐、电话、语音助手、TTS 分别验证。
- [ ] 麦克风：单声道/双声道、AEC、占用冲突和权限拒绝。
- [ ] 触控：单击、拖动、多指、边界坐标和 Surface 重建后触控。
- [ ] 快速认证：普通配对、同设备快速连接、非最近设备确认和配对损坏恢复。

## 8. 实车故障：重试误报手机已断开

### 8.1 现象

有线 ICCOA 实测页面显示：

```text
Recognized Android phone is no longer attached
```

该文案只由 `AndroidLinkController.start()` 的 `device == null` 分支产生。

### 8.2 根因

Activity 首次启动前已要求存在受支持 USB 设备，并将该 `UsbDevice` 传给
controller；正常首启不会进入此分支。失败页点击重试时，旧逻辑会：

1. 丢弃首次启动传入的 `UsbDevice`；
2. 清除 AOA 重枚举期望标记；
3. 无参数重新扫描 USB；
4. 手机仍处于通用 `18D1:2D0x` AOA 模式时，未授权前可能读不到 ICCOA
   manufacturer/product 描述符；
5. 分类器将实际仍连接的手机过滤为未知设备，立即误报已断开。

### 8.3 修复

- 显式重试重新建立 30 秒 AOA 信任窗口；
- 扫描瞬时为空时维持 `IDLE`，继续等待 attach 广播 10 秒；
- 10 秒后仍无设备才报告原 `DEVICE_DETACHED`；
- 冷启动 Router 对未知通用 AOA 的描述符过滤保持不变，不扩大接管范围。

### 8.4 验收

- [x] 重试会重新建立 AOA 信任窗口的单元测试。
- [x] USB transition、设备分类、AOA mux、协议通道定向测试。
- [x] AndroidLink Host 与 USB Router 页面/路由测试。
- [ ] 实车：失败页点击重试时，仍处于 AOA 模式的手机继续连接。
- [ ] 实车：USB reset/重枚举空窗内不立即误报断开。
- [ ] 实车：物理拔线超过 10 秒仍显示 `DEVICE_DETACHED`。
- [ ] 实车：未知通用 AOA 配件冷启动保持静默。

## 9. 发布与回滚手册

本次不修改 TCC、Viking、Monad、系统属性或 SharedPreferences schema，不需要
配置迁移。发布产物：

```text
geekplay-0.2.59-iccoa-retry-recovery.apk
```

升级后按 8.4 节逐项验收。若出现重试接管未知 AOA 配件、已拔线长期不报错或
其他 USB 路由回归，使用相同发布证书签名的上一版本回滚：

```bash
adb install -r -d geekplay-0.2.58-compatibility-cleanup.apk
adb shell dumpsys package com.shihab.geekplay |
  grep -E 'versionCode|versionName'
```

预期回滚结果为 `versionCode=68`、`versionName=0.2.58`。本次没有配置 schema
变化，回滚不需要清除应用数据。源码回滚范围仅包括：

- `AndroidLinkController.start()` 的 10 秒 attach 等待；
- `AndroidLinkController.retry()` 的 AOA 信任窗口重建；
- 对应 USB transition 单元测试；
- `0.2.59/69` 发布元数据和 changelog。

## 10. 联通优先修复轮次

### 10.1 边界

本轮只处理 `USB -> AOA mux -> AUTH -> CONTROL/CERT -> RTSP M1-M7 ->
首个 RTP/TS/视频单元` 主链。MEDIA 分类音频、麦克风、电话、传感器、OVM
control、前后台恢复和 H.264 跨 PES/access-unit 组装不在本轮实现范围。

目标不是用更多 fallback 掩盖失败，而是让一次实车测试能确定停在哪一个协议
节点，并修复已由当前代码与参考实现共同证明的联通差异。

### 10.2 变更矩阵

| 对象 | 前 | 后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| RTSP M5/M6 | 先发 M6 `SETUP`，再回 M5 `200 OK` | 先完成 M5 响应，再发 M6 | 当前顺序违反 WFD 会话建立顺序 | 避免手机 RTSP 状态机等待 M5 响应时拒绝 M6 |
| AAC capability | `AAC 00000001 00` | `AAC 0000000F 00` | 与参考 APK 固定 capability 对齐 | 扩大手机可选择的 AAC 模式 |
| OVM/standby capability | 宣告支持但没有实现 | 不再宣告 | 防止手机选择车端无法兑现的控制路径 | 不影响基础投屏 |
| 麦克风/voice wake | 可能宣告支持 | 固定宣告不支持 | 本轮不实现语音链路 | 避免启动非关键音频能力 |
| MEDIA/SENSOR 失败 | 以 `INTERNAL` 终止整个会话 | 记录警告但不终止主链 | 两者不参与基础画面联通 | 语音/传感缺失不再掩盖投屏结果 |
| 错误信息 | 主要为 `INTERNAL`/`RTSP_TIMEOUT` | 稳定错误码 + phase + 协议阶段计数 | 降低实车测试往返成本 | 失败页面可直接定位节点 |

### 10.3 错误码

错误码按 `ICCOA-模块-序号` 固定，不使用异常文案作为机器判断依据：

| 范围 | 示例 | 含义 |
| --- | --- | --- |
| USB | `ICCOA-USB-001` | 设备消失、权限、open/claim、bulk I/O |
| AOA | `ICCOA-AOA-001` | protocol、identity、重枚举、mux/bootstrap |
| AUTH | `ICCOA-AUTH-001` | request、密码学、confirm、超时 |
| CERT | `ICCOA-CERT-001` | 本地证书加载或证书通道失败 |
| CTRL | `ICCOA-CTRL-001` | CONTROL 通道连接、解码或写入失败 |
| RTSP | `ICCOA-RTSP-001` | 连接、协商、SETUP、PLAY 或会话中止 |
| RTP | `ICCOA-RTP-001` | listener、连接、长度头或 RTP 包失败 |
| MEDIA | `ICCOA-MEDIA-001` | 已进入媒体链路但首帧/decoder 失败 |

失败详情至少包含：

- controller phase；
- RTSP 当前阶段；
- RTP 是否连接及已收包数；
- MPEG-TS payload 数；
- 是否完成视频配置及已输出视频单元数。

### 10.4 操作步骤

1. 修正 RTSP M5/M6 顺序与 capability。
2. 收敛非关键能力声明，并隔离 MEDIA/SENSOR 失败。
3. 为 USB、AOA、AUTH、CERT、CONTROL、RTSP、RTP、MEDIA 增加稳定错误码。
4. 保留 RTSP/RTP 原始异常，首帧超时附加媒体诊断快照。
5. 运行定向测试、全量 `test lintRelease`，再生成正式签名 APK。

### 10.5 验收

- [x] M5 `200 OK` 在线路上先于 M6 `SETUP`。
- [x] AAC capability 为 `0000000F`，不再宣告 OVM/standby。
- [x] 麦克风与 voice wake 均为 `false`。
- [x] MEDIA/SENSOR 连接失败不终止 CONTROL/RTSP 主链。
- [x] AUTH、CONTROL、CERT、RTSP、RTP 的致命失败均有稳定错误码。
- [x] 首帧超时详情可区分无 RTSP、无 RTP、有 RTP 无 TS、有 TS 无视频配置。
- [x] 冷启动未知通用 AOA 配件仍保持静默。
- [x] 全量单元测试与 `lintRelease` 通过。

### 10.6 回滚

本轮不修改配置 schema。实车回滚：

```bash
adb install -r -d geekplay-0.2.59-iccoa-retry-recovery.apk
```

回滚后应显示 `versionCode=69`、`versionName=0.2.59`，无需清除应用数据。

### 10.7 自动化与发布证据

- ICCOA/USB 定向测试：62 项，0 failure，0 error。
- 全量单元测试：552 项，0 failure，0 error，0 skipped。
- `test lintRelease`：150 个任务重新执行，构建成功。
- 正式产物：`geekplay-0.2.60-iccoa-link-diagnostics.apk`。
- APK SHA-256：
  `5de0be4b3c0428bd0ca070b2b5dd6f9cd1674acbff5adc5391b0c3f1a4e6b82d`。
- 包版本：`com.shihab.geekplay`，`versionCode=70`，`versionName=0.2.60`。
- 签名：v1/v2 均通过，证书 SHA-256 与 `0.2.59` 相同。

实车仍需按 8.4 节验证重试、重枚举、物理拔线和未知 AOA 冷启动，并记录
失败页面展示的稳定错误码与诊断详情。
