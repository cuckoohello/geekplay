# CarLife

GeekPlay 作为车机端声明 CarLife 协议 4.0。USB AOA、Wi-Fi 直连和车机热点是三个独立的连接入口。热点模式允许用户先在车机等待，再从手机接入。直连需要选择候选手机。各手机、车机、CarLife 版本组合的实测范围见兼容矩阵。[连接方式](../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeConnectionDiscovery.kt) · [兼容矩阵](../docs/carlife-compatibility.md)

| 编号 | 前提与操作 | 可观察结果与验收入口 |
| --- | --- | --- |
| CL-01 | 手机通过 USB 接入，车机申请访问权并协商 AOA 模式 | 等待授权和等待手机重新枚举属于连接阶段。识别到重新接入的配件后使用它建立数据通道。用户拒绝授权时能看到失败原因，可手动重试。[USB 模式转换](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeUsbTransitionTest.kt) · [宿主恢复测试](../app/src/test/java/com/geekplay/ConnectionRetryRegressionTest.kt) |
| CL-02 | 无线网络已准备好，手机进入 CarLife，车机尝试连接七路 TCP 通道 | 默认整组建连预算为 20 秒，各次尝试共同使用这段时间。一条通道未建成时，释放本次已打开的连接再重试。超出预算应报告建连失败，不提前显示已连接。[整组建连和超时测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeFrameTransportTest.kt) |
| CL-03 | 数据通道已建立，手机依次回应版本匹配、认证和视频编码初始化 | 认证成功后显示「正在准备 CarLife 画面」。收到首个视频数据包才进入 `STREAMING`。版本不匹配、认证拒绝或等不到首个视频包，应分别报告所处阶段。可见首帧还须从渲染端验证。[握手状态测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeHandshakeTest.kt) · [会话超时测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeSessionTest.kt) |
| CL-04 | 无线投屏已建立，此时单一路通道出错 | 命令或视频通道失败会终止该传输。媒体、导航语音、语音识别、触摸或数据通道失败时，标记并关闭对应通道，其余可用功能继续。例如触摸失败后画面可继续，点击会失效。[读通道测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeFrameTransportTest.kt) · [写通道测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeFrameWriterTest.kt) |
| CL-05 | 手机短时间发送大量视频，命令和视频同时排队 | 入站队列有上限。视频积压时优先丢弃旧视频帧，优先处理控制消息，并为画面恢复请求关键帧。[积压测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeFrameTransportTest.kt) · [会话恢复](../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeSession.kt) |
| CL-06 | 在地图上放下第二根手指，移动两指，然后依次抬起 | 手机收到两个触点及各自的按下、移动、抬起事件。触点身份随手指保持，坐标映射到协商的视频区域，缩放结束后下一次单指点击应正常。[双指编码测试](../protocol-carlife/src/test/java/com/geekplay/protocol/carlife/CarLifeMultiTouchEncoderTest.kt) |

实机验收时分别记录连接方式、手机上的 CarLife 版本、车机 API、认证结果、首个视频包和屏幕实际出画。热点成功与 Wi-Fi 直连成功应分别记录。出画后，点按和双指缩放应引起手机端响应，导航语音应从配置的输出路由播放。[无线传输与触控决策](../docs/adr/0001-carlife-transport-and-touch-hardening.md)
