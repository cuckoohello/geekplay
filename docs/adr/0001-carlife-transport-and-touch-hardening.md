# ADR-0001：CarLife 无线传输与触控加固

2026-12-11 接受。本决策适用于 CarLife 4.0 的无线传输、帧长度校验和触控编码。车机以 H.264 接收视频。用户可观察的连接、通道故障与触控行为见[CarLife 规格](../../specs/carlife.md)。

## 七路通道的连接与故障范围

一次无线启动需要七个 TCP 端口全部就绪。按通道分别计算重试时间会让用户连续等待多个超时窗口，因此七路共用 20 秒总预算，最多尝试 6 轮。每轮打开整组通道，单次连接最多 5 秒。某路失败时关闭本轮已打开的连接，间隔 500 毫秒再试。单次连接和间隔都受剩余预算约束。[通道与建连实现](../../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeFrameTransport.kt)

| 通道与端口 | 已建立会话中的故障处理 |
| --- | --- |
| command 7240、video 8240 | 两路承载控制和画面。读失败时清空入站队列并通知消费者，写失败时结束传输。 |
| media 9240、tts 9241、voice 9242、touch 9340、data 9440 | 读写失败时标记并关闭该通道，记录通道名，停止向该通道写入。其余通道继续工作。例如触摸失效时仍可显示画面，重新建立会话后再连接触摸通道。 |

故障隔离在整组建连成功后生效。手机启动时缺少任一监听端口，车机在总预算内重试，耗尽后报告建连失败。[写入与故障处理](../../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeFrameWriter.kt) · [连接与隔离测试](../../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeFrameTransportTest.kt)

## 按通道校验帧长度

接收端先校验声明长度再分配内存，发送端在写入前校验整帧。上限覆盖 inner header 与 payload，外层 8 字节头单独计算。[编解码与分配前校验](../../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeFrame.kt)

| 通道 | body 上限 | 依据 |
| --- | --- | --- |
| command、touch、data | 65,543 B（`0xffff + 8`） | 短头用 16 位表示 payload 长度 |
| video | 4 MiB | 在评估的 2–4 MiB 区间取上限，给大关键帧留空间 |
| media、tts、voice | 1 MiB | 限制单个音频帧的分配 |

入站超限触发 `CarLifeProtocolException`，停止解析该字节流，无线链路按上表处理失败。出站超限在编码时拒绝，写入字节数为零。若现场遇到超限关键帧，记录通道、声明长度和实际编码，再据设备证据评估上限。[帧边界测试](../../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeFrameCodecTest.kt)

## 双指手势

`TOUCH_ACTION`（`0x68001`）使用 protobuf 字段 1 传 action、2/3 传主触点 x/y、4/5 传第二触点 x/y。两个触点都从内容区映射到协商的视频像素。触点按手指 ID 保持位置，第三指按下时维持当前两指状态，只传这两个触点。[坐标映射](../../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeProjection.kt) · [字段编码](../../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeProtoCodec.kt)

动作采用 `MotionEvent` 编码。DOWN、UP、MOVE 分别为 0、1、2，POINTER_DOWN 与 POINTER_UP 分别为 5、6，触点索引左移 8 位。第二指按下发 261、抬起发 262。双指中主触点先抬起时发 6，余下的手指占用主触点槽。取消手势时使用最后可用坐标抬起触点，双指取消依次发 262 和 UP，下一次点击从单指开始。[手势状态与编码](../../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeMultiTouchEncoder.kt) · [双指与取消测试](../../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeMultiTouchEncoderTest.kt)

## 验证与恢复

协议模块回归执行 `./gradlew :protocol-carlife:testDebugUnitTest`。实车验证在兼容手机上完成热点建连、首帧、双指缩放、随后的单指点击及音频播放。这项决策只涉及协议代码。需要回退时，断开活动会话，恢复已验证的实现，再用同一手机和传输方式复测。

外部资料用于核对协议事实。`headswap`（GPL-3.0，`5681f80`）、`mcarplay`（MIT，`a9faadf9`）与 `YuRong`（无 LICENSE，`cea72a76`）的来源、角色及各自观察到的设备行为见[兼容矩阵](../carlife-compatibility.md)。GeekPlay 的实测记录按手机、固件及连接方式分别列出。
