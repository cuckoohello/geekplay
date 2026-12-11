# CarLife 兼容矩阵

最后更新：2026-12-11

本页记录已观察到的手机、车机和 CarLife 版本组合，以及 GeekPlay 当前的实际处理方式。
GeekPlay 目前固定声明 CarLife 4.0（`protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeHandshake.kt:353-354`）。
传输、帧上限和触控决策见 [ADR-0001](adr/0001-carlife-transport-and-touch-hardening.md)。

> 代码引用中的 `Xxx.kt:line` 均位于
> `protocol-carlife/src/main/java/com/geekplay/protocol/carlife/`，行号按 2026-12-11 工作树；
> 除非另注完整路径。

## 证据口径

- **已实测**：GeekPlay 在对应设备、传输和协议版本上完成过实际会话，有本地会话日志或项目文档。
- **参考未复现**：只在外部公开项目或资料中出现，GeekPlay 没有在对应设备上复现。
- **参考未复现不等于 GeekPlay 已支持**。它只表示“知道这个 quirk，当前代码可能不兼容”，不能写成已验证。

## 矩阵

| 设备/手机 | 系统 | CarLife 版本 | 传输 | 协议版本 | 观察到的 quirk | GeekPlay 处理 | 证据状态 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| vivo V2046A | Android 10（sdk=29） | 8.8.4 | 车机热点 | 4.0 | 认证/等待视频阶段收到 `0x1001b`、`0x10018` 空命令；热点会话稳定。 | 按 `MOBILE_FOREGROUND`/`MOBILE_SCREEN_ON` 忽略；热点路径正常。 | 已实测 |
| E01（GKUI 车机） | Android 5.1 / API 22 | 车机端不适用；对端手机 8.8.4 | 车机热点 | 4.0 | 同一会话完成认证、首帧和持续媒体；Wi-Fi Direct 同会话未完成。 | 标准 4.0 热点路径；Profile 提供音频/网络默认值。 | 已实测 |
| VW Tharu XR 2026（CNS3） | 未记录 | 2.1（headswap） | USB AOA | 2.1 | inner header 与 body 可能分开发送；同通道可能含多个 inner/尾包。 | 未实现 `InnerAssembler`；当前一外帧一 inner，拆帧/粘帧会错位。 | 参考未复现 |
| Honda Vezel 2024（headswap 实测车） | 未记录 | 2.0（headswap） | USB AOA | 2.0 | 整包：消息完整在一个外帧内，即使 inner 声明长度不正确也按整包处理；不发 `HU_AUTHEN_REQUEST`。 | 严格校验 inner 声明长度；未放宽。 | 参考未复现 |
| Mobis CCNC（Hyundai Tucson 等） | 未记录 | 未记录（headswap 基线 2.0） | USB AOA | 未记录（2.0 基线） | 整包写：8B 外头与整个 inner body 各一次 write，不是 16 KiB 分片。 | 8B header 单独写、body 16 KiB 分片；未实现 whole-write。 | 参考未复现 |
| Xiaomi CarWith 4.1 | HyperOS / Android（未统一记录） | CarWith 4.1（内置 CarLife 组件随系统） | 手机本地 loopback（非 GeekPlay 路径） | 4.1 | 4.1 鉴权 + `CONTENT_ENCRYPTION=1`（RSA/AES）；`MEDIA_DATA` 可能明文 PCM，TTS/INIT 加密。 | 固定 4.0；未实现 4.1 鉴权/加密。 | 参考未复现 |

### 代码位置

- 关键通道与七通道端口：`CarLifeFrameTransport.kt:374-375, 394-402`
- 帧上限与分配前校验：`CarLifeFrame.kt:34-36, 303-370`
- inner 声明长度严格校验：`CarLifeFrame.kt:151, 166`
- USB 写入：`CarLifeUsbTransport.kt:231-247, 485`
- 4.0 版本：`CarLifeHandshake.kt:353-354`
- `0x1001b`/`0x10018`：`CarLifeHandshake.kt:143-144, 373-374`
- 触摸 service type：`CarLifeHandshake.kt:413`
- 双指编码：`CarLifeMultiTouchEncoder.kt:14-36`、`CarLifeProtoCodec.kt:83-89, 346-356`

## 说明

### vivo V2046A 与 E01 的会话

2026-12-11 的 GeekPlay 0.9.10 会话日志（E01，API 22）显示：

- Wi-Fi Direct 尝试于 08:51:17 开始，08:51:22 网络就绪；等待手机加入约 10 s 后于 08:51:32
  被手动断开，没有建立七路 TCP。该日志不能证明这台手机的 Wi-Fi Direct 不可用，只说明这次
  没有完成。
- 热点尝试于 08:51:49 开始，08:51:50 开始连接数据通道，08:51:51 识别到
  `brand=vivo model=V2046A sdk=29 carlife=8.8.4`，随后完成认证、视频初始化并进入
  `STREAMING`，会话持续到日志结束。
- E01 是车机端，CarLife 应用版本不适用；“4.0”是 GeekPlay 发出的协议版本。E01 的音频声道、
  焦点和热点默认值属于车型 Profile，不是 CarLife 协议 quirk。

### 参考 quirk 的当前状态

- VW Tharu XR 的拆帧/粘帧、Honda Vezel 的整包声明长度、Mobis CCNC 的整包写、Xiaomi CarWith
  4.1 的鉴权/加密，均没有 GeekPlay 实机证据。
- 外部项目的角色不同：headswap 是手机 MD，mcarplay 是无线 CarPlay 发送端，YuRong 是手机
  本地镜像；它们观察到的 quirk 不能直接等同于 GeekPlay 作为 HU 的行为，必须实机复现后才能
  升级证据状态。
- 当前代码仍按“一个外帧一个 inner”、严格 inner 长度、8B header + 16 KiB body 分片、固定
  4.0 处理；这些行为见 ADR-0001 和对应源码。
- 不要因为手机能连上另一台车机、或外部项目能工作，就把对应行改成“已实测”。

## 维护规则

- 新增一行至少要有：设备/手机、系统、CarLife 版本、传输、协议版本、quirk、GeekPlay 处理、
  证据状态。缺一项就标“未记录”，不要猜。
- “已实测”必须有 GeekPlay 自己的会话日志，并能对应到传输方式和协议版本；只看到手机型号或
  蓝牙配对不算。
- 实现一个参考 quirk 后，先补能区分修复前后行为的测试或诊断计数器；只有真实设备验证通过后，
  才把证据状态改为“已实测”。
- 不为单个车型在通用协议代码里加品牌分支。确需车型差异时，按仓库约定放进独立平台 Adapter
  或 Profile，并由精确车型选择。
- 日志和文档不要写入设备序列号、MAC、Wi-Fi 密码、账号或其他个人信息。

## 参考来源

- `YegorkaPomidorka/headswap`，commit `5681f80`，GPL-3.0：`docs/carlife-v2-handshake.md`、
  `docs/adr/0009-usb-write-chunking-16k.md`、`Protocol.kt`。
- `wangxso/mcarplay`，commit `a9faadf9`，MIT：`CL/CarLifeProtocol.kt`、
  `CL/CarLifeStateMachine.kt`。
- `ghhccghk/YuRong`，commit `cea72a76`，无 LICENSE：`CarLifeProtocolHandshake.kt`、
  `CarLifeAudioReceiver.kt`。只核对协议事实，不复制代码。
- 本地证据：`docs/architecture.md`、`docs/head-unit-integration.md`、`protocol-carlife` 源码、
  2026-12-11 的 E01 会话日志。

以上外部资料仅用于协议事实核对，未复制代码。
