# CarLife 兼容矩阵

设备会话记录日期为 2026-12-11。

本页记录已观察到的手机、车机和 CarLife 版本组合，以及 GeekPlay 当前的实际处理方式。
GeekPlay 车机端声明 CarLife 4.0。[协议握手](../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeHandshake.kt) · [传输与触控决策](adr/0001-carlife-transport-and-touch-hardening.md) · [CarLife 验收要求](../specs/carlife.md)

**已实测**标记 GeekPlay 在表中组合上实际完成的会话。**外部参考**标记来源项目观察到的行为，这些组合仍待 GeekPlay 实机验证。

## 矩阵

| 设备/手机 | 系统 | CarLife 版本 | 传输 | 协议版本 | 观察到的 quirk | GeekPlay 处理 | 证据状态 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| vivo V2046A | Android 10（sdk=29） | 8.8.4 | 车机热点 | 4.0 | 认证/等待视频阶段收到 `0x1001b`、`0x10018` 空命令；热点会话稳定。 | 按 `MOBILE_FOREGROUND`/`MOBILE_SCREEN_ON` 忽略；热点路径正常。 | 已实测 |
| E01（GKUI 车机） | Android 5.1 / API 22 | 车机端不适用；对端手机 8.8.4 | 车机热点 | 4.0 | 同一会话完成认证、首帧和持续媒体；另一次 Wi-Fi 直连尝试在等候手机时由用户结束。 | 标准 4.0 热点路径；Profile 提供音频/网络默认值。 | 已实测 |
| VW Tharu XR 2026（CNS3） | 未记录 | 2.1（headswap） | USB AOA | 2.1 | inner header 与 body 可能分开发送；同通道可能含多个 inner/尾包。 | 每个外帧按一个完整 inner 帧解析，需要对端保持此边界。 | 外部参考 |
| Honda Vezel 2024（headswap 实测车） | 未记录 | 2.0（headswap） | USB AOA | 2.0 | 整包：消息完整在一个外帧内，即使 inner 声明长度不正确也按整包处理；不发 `HU_AUTHEN_REQUEST`。 | 逐帧校验 inner 声明长度与实际长度。 | 外部参考 |
| Mobis CCNC（Hyundai Tucson 等） | 未记录 | 未记录（headswap 基线 2.0） | USB AOA | 未记录（2.0 基线） | 整包写：8B 外头与整个 inner body 各一次 write，不是 16 KiB 分片。 | 8 B header 单独写，body 按最多 16 KiB 分片。 | 外部参考 |
| Xiaomi CarWith 4.1 | HyperOS / Android（未统一记录） | CarWith 4.1（内置 CarLife 组件随系统） | 手机本地 loopback（非 GeekPlay 路径） | 4.1 | 4.1 鉴权 + `CONTENT_ENCRYPTION=1`（RSA/AES）；`MEDIA_DATA` 可能明文 PCM，TTS/INIT 加密。 | 车机协商 4.0 并使用该版本的认证流程。 | 外部参考 |

### vivo V2046A 与 E01 的会话

2026-12-11 的 GeekPlay 0.9.10 会话日志（E01，API 22）显示：

- Wi-Fi Direct 尝试于 08:51:17 开始，08:51:22 网络就绪；等待手机加入约 10 s 后于 08:51:32
  由用户结束。本次记录到网络就绪，Wi-Fi 直连投屏仍待完整会话验证。
- 热点尝试于 08:51:49 开始，08:51:50 开始连接数据通道，08:51:51 识别到
  `brand=vivo model=V2046A sdk=29 carlife=8.8.4`，随后完成认证、视频初始化并进入
  `STREAMING`，会话持续到日志结束。
- E01 是车机端。8.8.4 是手机上的 CarLife 应用版本，4.0 是 GeekPlay 声明的协议版本。E01 的音频声道、焦点和热点默认值见[车型规格](../specs/vehicles/geely-e01.md)。

### 解释对端差异

headswap 的角色是手机端（MD），mcarplay 是无线 CarPlay 发送端，YuRong 观察手机本地镜像。表中的外部结果按各自角色记录。GeekPlay 作为车机端（HU），通过自己的 USB 传输和帧解析器校验这些对端行为。[USB 写入](../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeUsbTransport.kt) · [帧长度与边界校验](../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeFrame.kt)

## 怎样更新记录

按表头记录设备、系统、CarLife 应用版本、协议版本、传输方式、观察结果、GeekPlay 的处理和证据状态，缺失的值注明「未记录」。实现外部参考中的差异时，先用能区分该行为的测试或诊断计数验证，再用 GeekPlay 在目标设备上完成对应传输和协议版本的会话，以脱敏记录标记「已实测」。车型专属行为由精确档案和平台适配器提供。公开记录应移除设备序列号、MAC、Wi-Fi 密码、账号等个人信息。[车型接入指南](head-unit-integration.md)

## 参考来源

- `YegorkaPomidorka/headswap`，commit `5681f80`，GPL-3.0：`docs/carlife-v2-handshake.md`、
  `docs/adr/0009-usb-write-chunking-16k.md`、`Protocol.kt`。
- `wangxso/mcarplay`，commit `a9faadf9`，MIT：`CL/CarLifeProtocol.kt`、
  `CL/CarLifeStateMachine.kt`。
- `ghhccghk/YuRong`，commit `cea72a76`，无 LICENSE：`CarLifeProtocolHandshake.kt`、
  `CarLifeAudioReceiver.kt`。只核对协议事实，不复制代码。

以上外部资料仅用于协议事实核对，未复制代码。
