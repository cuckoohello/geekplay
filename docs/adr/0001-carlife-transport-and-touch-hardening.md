# ADR-0001：CarLife 无线传输与触控加固

- 状态：已接受
- 日期：2026-12-11
- 范围：`protocol-carlife` 的无线传输、帧边界和触控编码；不改变产品编排和 CarPlay。

> 代码引用中的 `Xxx.kt:line` 均位于
> `protocol-carlife/src/main/java/com/geekplay/protocol/carlife/`，行号按 2026-12-11 工作树；
> 除非另注完整路径。

## 背景

无线 CarLife 使用七路独立 TCP：command 7240、video 8240、media 9240、tts 9241、
voice 9242、touch 9340、data 9440（`protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeFrameTransport.kt:386-394`）。
旧实现按通道串行重试，每通道最多 6 次、每次 5 s，另加 500 ms 间隔；整组可能等待数分钟。
任一路失败会关闭全部 socket，连接建立后任一 reader 失败也会终止整个投屏。手机不提供 TTS、
语音或 data 端口时，本来可用的画面和控制会一起失败。

旧帧上限是 64 MiB，reader 按 outer length 直接分配 payload，非法长度可能造成大块内存分配。
触控只发送第一个 contact，并丢弃 `POINTER_DOWN`/`POINTER_UP`，CarLife 下的双指缩放不可用。

## 决策

### 1. 七通道初始连接：总 deadline + 整组重试

- `CarLifeWifiFrameTransport.connect` 用一次 20 s 总 deadline 覆盖整组七通道
  （`CarLifeFrameTransport.kt:396-470, 475`）。每次尝试重新打开全部七路；任一路失败，
  关闭本次已打开的 socket，等待 500 ms 后重试，最多 6 次，且不得越过总 deadline。
- 单次 socket connect 最多 5 s，并受剩余总 deadline 限制。
- 初始连接仍要求七路全部成功，不把“可选通道缺失”当作连接成功。这是启动契约，和连接后的
  故障隔离是两件事。
- 连接建立后，`COMMAND` 和 `VIDEO` 是关键通道；`MEDIA`、`TTS`、`VOICE`、`TOUCH`、`DATA`
  是可选通道（`CarLifeFrameTransport.kt:366-367`）。
- 关键通道读失败：清空入站队列并向消费者抛错；写失败按终止失败处理，结束会话
  （`CarLifeFrameTransport.kt:302-314`、`CarLifeFrameWriter.kt:99-107`）。
- 可选通道读/写失败：关闭该通道 socket、标记为 failed、写
  `[CL] [LINK] optional <channel> channel failed; projection continues` 诊断日志，投屏继续；
  后续对该通道的写入直接丢弃（`CarLifeFrameTransport.kt:350-364`、`CarLifeFrameWriter.kt:99-107`）。
- `TOUCH` 也属于可选通道。触摸通道丢失不会终止视频，但输入会退化；这是有意取舍：先保证
  command/video 主链路不被非关键通道拖死。

### 2. 每通道帧长上限

上限作用于 body，即 inner header + payload；outer 8 字节头不计入。

| 通道 | body 上限 | 说明 |
| --- | ---: | --- |
| command、touch、data | 65,543 B（`0xffff + 8`） | 短头使用 16 位 payload 长度，64 KiB 级 |
| video | 4 MiB | 决策区间 2–4 MiB，取上限给 4K 关键帧留余量 |
| media、tts、voice | 1 MiB | PCM/音频包上限 |

- `CarLifeFrameCodec.maxBodyBytes(channel)` 是唯一入口；`encode`、`decode`、`decodeBody` 和
  `decodeBodyParts` 都校验（`protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeFrame.kt:34-55`）。
- `CarLifeChannelStreamReader` 在分配 payload 前用 `maxPayloadBytes(channel)` 校验；
  `CarLifeFrameReader` 在分配前用 `maxBodyBytes(channel)` 扣除 inner header 后校验
  （`CarLifeFrame.kt:213-300, 303-370`）。
- 入站超限抛 `CarLifeProtocolException`，会话按协议错误断开并上报失败（错误消息进入诊断日志）；
  不截断、不跳过、不继续读取后续字节，避免流错位。出站超限在编码时拒绝，不产生半包。

### 3. 双指触控

- service type 保持 `0x68001`（`CarLifeService.TOUCH_ACTION`）。protobuf 字段：
  1 = action、2 = x、3 = y、4 = pointerx、5 = pointery
  （`protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeProtoCodec.kt:83-89, 346-356`）。
- action 使用 `MotionEvent` 语义：0 DOWN、1 UP、2 MOVE、5 POINTER_DOWN、6 POINTER_UP；
  高 8 位是 pointer index。第二指按下为 261，第二指抬起为 262，第一指抬起为 6
  （`CarLifeWireModels.kt:9-15`、`CarLifeMultiTouchEncoder.kt:20-135`）。
- x/y 是第一指，pointerx/pointery 是第二指；第二指抬起后，剩余手指放到 x/y。
- 最多两指。第三指的 `POINTER_DOWN` 直接忽略，不产生 wire 帧
  （`protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeMultiTouchEncoder.kt:31-40`）。
- `CANCEL` 映射为 UP，使用最后已知主触点坐标；该模式没有独立 cancel service
  （`CarLifeMultiTouchEncoder.kt:111-137`）。双指同时取消时先发 262 抬起第二指，再发 UP。
- `CarLifeProjectionProtocol.sendTouch` 把两个点都从内容区坐标缩放到视频像素坐标；旧单指重载
  以空 pointer 字段委托（`CarLifeProjection.kt:95-155`）。`CarLifeHostPresentation` 使用状态机，
  不再丢弃 `POINTER_DOWN`/`POINTER_UP`（`CarLifeHostPresentation.kt:35-46`）。

### 4. 非目标

- 不做 CarLife 4.1 鉴权/内容加密。GeekPlay 仍只声明 4.0
  （`protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeHandshake.kt:353-354`）；
  4.1 的 challenge/RSA/AES 链不在本次范围。
- 不做 HEVC。CarLife 视频仍按 H.264 处理，不增加 HEVC 协商、解码或编码路径。
- 不做可选通道自动重连。可选通道失败后只记录并降级，不在会话内后台重连；恢复需要重新建立
  会话。
- 本次也不实现 VW Tharu XR 的 inner 拆帧/粘帧、Honda Vezel 的整包声明长度、Mobis CCNC 的
  整包写。这些只在兼容矩阵中记录，见 [CarLife 兼容矩阵](carlife-compatibility.md)。

## 后果

- 初始连接时间有界，避免按通道串行重试导致的最坏数分钟等待。
- 可选通道断开不再连带终止视频；代价是本次会话内该能力持续缺失，直到重新连接。
- 每通道分配有明确上限，畸形长度在分配前失败。
- 双指手势可用；第三指被确定性忽略，不会破坏两指状态。
- 初始连接仍要求七路齐全。手机不监听某个可选端口时，连接仍会失败；这是当前已知的兼容性
  边界，不在本次放宽。
- 4 MiB video 上限可能拒绝异常大的关键帧；如真实设备证据表明需要调整，只在 2–4 MiB 区间内
  调整，不恢复到 64 MiB。
- 4.1、HEVC、可选通道自动重连和上述车型 quirk 仍未支持。

## 回滚方式

本次没有设置 schema 或持久化数据变化，回滚是纯代码回滚，已建立的会话需要断开重连。

- 七通道：恢复 `connect` 的逐通道重试和“任一路失败即整组失败”；移除
  `isCriticalChannel`/`markChannelFailed` 以及 `CarLifePendingWrite` 的非终止写入分支。
- 帧上限：恢复旧的单一 64 MiB 常量。仅当真实设备出现误拒时考虑；更推荐在 2–4 MiB 内提高
  video 上限，保留有界分配。
- 触控：恢复只取第一个 contact 的 `sendPointerFrame`，保留 `0x68001` 单指编码。字段 4/5 是
  可选的，单指 wire 格式不受影响。
- 回滚后运行 `./gradlew :protocol-carlife:testDebugUnitTest`，并用一台已实测手机完成热点连接、
  首帧、双指手势和音频回归。

## 参考

- 设备与 quirk 证据：[CarLife 兼容矩阵](carlife-compatibility.md)。
- 外部公开资料：`YegorkaPomidorka/headswap`（GPL-3.0，commit `5681f80`）、
  `wangxso/mcarplay`（MIT，commit `a9faadf9`）、`ghhccghk/YuRong`（无 LICENSE，commit
  `cea72a76`）。仅用于协议事实核对，未复制代码。
